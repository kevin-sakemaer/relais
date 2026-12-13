package fr.sakemaer.relais.desktop

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.desktop.audio.DesktopAudioPipeline
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopDatabase
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.engine.DesktopInboundHandler
import fr.sakemaer.relais.desktop.engine.DesktopNodeEngine
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.desktop.platform.DesktopPlatformActions
import fr.sakemaer.relais.desktop.platform.DesktopSecretStore
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DesktopEngineLoopbackTest {

    private data class PeerNode(
        val db: DesktopDatabase,
        val idDao: DesktopIdentityNetworkDao,
        val contactsDao: DesktopContactsGroupsDao,
        val msgsDao: DesktopMessagesDao,
        val engine: DesktopNodeEngine,
    )

    private class InMemoryWireInterface(
        override val id: String,
        override val name: String,
    ) : RnsInterface {
        override val kind = RnsInterface.Kind.IN_MEMORY
        override val bitrateBps = 10_000_000L
        override var isOnline = false; private set
        override var txBytes = 0L; private set
        override var rxBytes = 0L; private set
        private val inbound = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
        override val incomingFrames: Flow<ByteArray> = inbound.asSharedFlow()
        var peer: InMemoryWireInterface? = null

        override suspend fun start() { isOnline = true }
        override suspend fun stop() { isOnline = false }
        override suspend fun sendFrame(frame: ByteArray): Boolean {
            if (!isOnline) return false
            val target = peer ?: return false
            if (!target.isOnline) return false
            txBytes += frame.size
            target.rxBytes += frame.size
            return target.inbound.tryEmit(frame)
        }
    }

    private lateinit var rootTemp: File

    @Before
    fun setUp() {
        rootTemp = Files.createTempDirectory("relais-loopback-test").toFile()
    }

    @After
    fun tearDown() {
        rootTemp.deleteRecursively()
    }

    private fun createNode(subDir: String, displayName: String): PeerNode {
        val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = File(rootTemp, subDir).path, osName = "Linux")
        val secrets = DesktopSecretStore(dirs, useOsBackend = false)
        val vault = DesktopVault(dirs, secrets)
        val db = DesktopDatabase(dirs)
        val platform = DesktopPlatformActions(dirs)
        val idDao = DesktopIdentityNetworkDao(db, vault)
        val contactsDao = DesktopContactsGroupsDao(db, vault)
        val msgsDao = DesktopMessagesDao(db, vault, contactsDao)
        val audio = DesktopAudioPipeline()
        val inbound = DesktopInboundHandler(idDao, contactsDao, msgsDao, vault, platform)
        idDao.resolveOrCreateIdentity(displayName, onboardingDone = true)
        val engine = DesktopNodeEngine(idDao, contactsDao, msgsDao, vault, audio, inbound, enableNetworkSockets = false)
        return PeerNode(db, idDao, contactsDao, msgsDao, engine)
    }

    @Test
    fun encryptedLxmfDeliveryAndReadReceiptBetweenTwoDesktopEngines() = runBlocking {
        val alice = createNode("alice", "Alice Desktop")
        val bob = createNode("bob", "Bob Desktop")
        try {
            alice.engine.startIfReady()
            bob.engine.startIfReady()
            val aliceT = alice.engine.transport!!
            val bobT = bob.engine.transport!!
            val wireA = InMemoryWireInterface("mem-a", "AliceWire")
            val wireB = InMemoryWireInterface("mem-b", "BobWire")
            wireA.peer = wireB; wireB.peer = wireA
            wireA.start(); wireB.start()
            aliceT.registerInterface(wireA)
            bobT.registerInterface(wireB)

            alice.engine.announceNow()
            bob.engine.announceNow()

            val aliceDest = alice.engine.router!!.deliveryDestHex.lowercase()
            val bobDest = bob.engine.router!!.deliveryDestHex.lowercase()
            val aliceId = alice.engine.localIdentity!!
            val bobId = bob.engine.localIdentity!!

            bob.contactsDao.upsertContact(aliceDest, "Alice Desktop", aliceId.hexHash, RelaisCryptoPrimitives.toHexLower(aliceId.publicKey), "TRUSTED")
            alice.contactsDao.upsertContact(bobDest, "Bob Desktop", bobId.hexHash, RelaisCryptoPrimitives.toHexLower(bobId.publicKey), "TRUSTED")

            val deadlineAnn = System.currentTimeMillis() + 3_000L
            while (System.currentTimeMillis() < deadlineAnn) {
                if (alice.idDao.listAnnounces().any { it.destHash == bobDest } && bob.idDao.listAnnounces().any { it.destHash == aliceDest }) break
                delay(50)
            }
            assertTrue("Both desktop engines must discover peer announces", alice.idDao.listAnnounces().any { it.destHash == bobDest })

            alice.engine.sendTextOrMedia(bobDest, isGroup = false, body = "Salut depuis Relais Desktop Linux !")

            val deadlineMsg = System.currentTimeMillis() + 4_000L
            var receivedHash: String? = null
            while (System.currentTimeMillis() < deadlineMsg) {
                val msg = bob.msgsDao.listMessages(aliceDest).firstOrNull { !it.outgoing && it.body == "Salut depuis Relais Desktop Linux !" }
                if (msg != null) { receivedHash = msg.messageHash; break }
                delay(50)
            }
            assertNotNull("Bob must decrypt and store Alice's LXMF message", receivedHash)

            bob.engine.sendReadReceipts(aliceDest, listOf(receivedHash!!))

            val deadlineRead = System.currentTimeMillis() + 4_000L
            var readAt = 0L
            while (System.currentTimeMillis() < deadlineRead) {
                val out = alice.msgsDao.listMessages(bobDest).firstOrNull { it.outgoing && it.body == "Salut depuis Relais Desktop Linux !" }
                if (out != null && out.peerReadAtMs > 0L) { readAt = out.peerReadAtMs; break }
                delay(50)
            }
            assertTrue("Alice must receive Bob's LXMF read receipt", readAt > 0L)
        } finally {
            alice.engine.shutdown(); bob.engine.shutdown()
            alice.db.close(); bob.db.close()
        }
    }
}
