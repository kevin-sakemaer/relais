package fr.sakemaer.relais.desktop

import fr.sakemaer.relais.desktop.audio.DesktopAudioPipeline
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopDatabase
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.engine.DesktopInboundHandler
import fr.sakemaer.relais.desktop.engine.DesktopNodeEngine
import fr.sakemaer.relais.desktop.engine.DesktopOutboundDispatcher
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.desktop.platform.DesktopPlatformActions
import fr.sakemaer.relais.desktop.platform.DesktopSecretStore
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList

class DesktopUploadCancellationTest {

    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("relais-desktop-cancel").toFile()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun cancelUploadMarksSendingFailedClearsQueueAndPreservesDelivered() = runBlocking {
        val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = tempDir.path, osName = "Linux")
        val secrets = DesktopSecretStore(dirs, useOsBackend = false)
        val vault = DesktopVault(dirs, secrets)
        val db = DesktopDatabase(dirs)
        val idDao = DesktopIdentityNetworkDao(db, vault)
        val contactsDao = DesktopContactsGroupsDao(db, vault)
        val msgsDao = DesktopMessagesDao(db, vault, contactsDao)
        idDao.resolveOrCreateIdentity("DesktopSender", onboardingDone = true)
        val dispatcher = DesktopOutboundDispatcher(idDao, contactsDao, msgsDao, vault)

        val localId = RnsIdentity.generate()
        val peerId = RnsIdentity.generate()
        val peerDestHex = RnsDestination.destinationHash(peerId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
            .joinToString("") { "%02x".format(it) }
        val transport = RnsTransport(scope = this)
        val router = LxmfRouter(transport, localId, "DesktopSender")

        val progressObserved = CompletableDeferred<Unit>()
        val job = async {
            dispatcher.sendTextOrMedia(
                router = router,
                transport = transport,
                convId = peerDestHex,
                isGroup = false,
                body = "",
                kind = SharedMessageKind.FILE,
                plainBytes = ByteArray(120 * 1024) { it.toByte() },
                attName = "big.bin",
                attMime = "application/octet-stream",
                onStateUpdated = {
                    if (dispatcher.currentUploadProgress().isNotEmpty() && !progressObserved.isCompleted) {
                        progressObserved.complete(Unit)
                    }
                },
            )
        }

        progressObserved.await()
        val msgHash = dispatcher.currentUploadProgress().keys.single()
        msgsDao.enqueueOutbound("q-$msgHash", msgHash, peerDestHex)

        dispatcher.cancelUpload(msgHash)
        job.await()

        assertTrue(dispatcher.currentUploadProgress().isEmpty())
        assertEquals(SharedDeliveryState.FAILED, msgsDao.getMessage(msgHash)?.deliveryState)
        assertTrue(msgsDao.listDueQueueEntries(Long.MAX_VALUE).none { it.messageHash == msgHash })

        // Retrying the FAILED upload clears cancellation, reuses the exact same row (no duplicate), and runs cleanly
        val retryProgressObserved = CompletableDeferred<Unit>()
        val retryJob = async {
            dispatcher.retryFailedMessage(
                router = router,
                transport = transport,
                messageHash = msgHash,
                onStateUpdated = {
                    if (dispatcher.currentUploadProgress().containsKey(msgHash) && !retryProgressObserved.isCompleted) {
                        retryProgressObserved.complete(Unit)
                    }
                },
            )
        }
        retryProgressObserved.await()
        dispatcher.cancelUpload(msgHash)
        retryJob.await()
        assertEquals(1, msgsDao.listMessages(peerDestHex).count { it.messageHash == msgHash })
        assertEquals(SharedDeliveryState.FAILED, msgsDao.getMessage(msgHash)?.deliveryState)

        // Already delivered messages must never be downgraded to FAILED or retried
        val deliveredHash = "delivered-msg-1"
        msgsDao.upsertMessage(
            SharedMessage(
                messageHash = deliveredHash,
                conversationId = peerDestHex,
                isGroup = false,
                senderDestHash = router.deliveryDestHex,
                outgoing = true,
                body = "",
                kind = SharedMessageKind.FILE,
                deliveryState = SharedDeliveryState.DELIVERED,
                attachmentPath = "/tmp/f",
                attachmentMime = "application/octet-stream",
                attachmentName = "f.bin",
                attachmentSizeBytes = 1024L,
                timestampMs = 1_000L,
            ),
        )
        dispatcher.cancelUpload(deliveredHash)
        dispatcher.retryFailedMessage(router, transport, deliveredHash)
        assertEquals(SharedDeliveryState.DELIVERED, msgsDao.getMessage(deliveredHash)?.deliveryState)

        // Verify engine wiring compiles & delegates cleanly
        val audio = DesktopAudioPipeline()
        val inbound = DesktopInboundHandler(idDao, contactsDao, msgsDao, vault, DesktopPlatformActions(dirs))
        val engine = DesktopNodeEngine(idDao, contactsDao, msgsDao, vault, audio, inbound, enableNetworkSockets = false)
        assertTrue(engine.uploadProgressByMessage.isEmpty())
        engine.cancelUpload(deliveredHash)

        router.stop()
        transport.shutdown()
        engine.shutdown()
        db.close()
    }

    @Test
    fun engineShutdownDuringActiveAnnounceAndTickerLeavesZeroUncaughtExceptions() = runBlocking {
        val uncaught = CopyOnWriteArrayList<Throwable>()
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            uncaught += RuntimeException("Uncaught on ${thread.name}", throwable)
        }
        try {
            val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = File(tempDir, "shutdown-race").path, osName = "Linux")
            val secrets = DesktopSecretStore(dirs, useOsBackend = false)
            val vault = DesktopVault(dirs, secrets)
            val db = DesktopDatabase(dirs)
            val idDao = DesktopIdentityNetworkDao(db, vault)
            val cDao = DesktopContactsGroupsDao(db, vault)
            val mDao = DesktopMessagesDao(db, vault, cDao)
            idDao.resolveOrCreateIdentity("ShutdownDesktop", onboardingDone = true)
            val audio = DesktopAudioPipeline()
            val inbound = DesktopInboundHandler(idDao, cDao, mDao, vault, DesktopPlatformActions(dirs))
            val engine = DesktopNodeEngine(idDao, cDao, mDao, vault, audio, inbound, enableNetworkSockets = false)
            try {
                engine.startIfReady()
                val announceJob = launch(Dispatchers.IO) { engine.announceNow() }
                delay(50L)
                val t0 = System.currentTimeMillis()
                engine.shutdown()
                val shutdownMs = System.currentTimeMillis() - t0
                announceJob.cancel()
                announceJob.join()
                db.close()
                delay(80L)
                assertTrue("Expected shutdown < 1500ms, was ${shutdownMs}ms", shutdownMs < 1_500L)
                assertTrue("Unexpected uncaught exceptions: $uncaught", uncaught.isEmpty())
            } finally {
                engine.shutdown()
                runCatching { db.close() }
            }
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(prevHandler)
        }
    }
}
