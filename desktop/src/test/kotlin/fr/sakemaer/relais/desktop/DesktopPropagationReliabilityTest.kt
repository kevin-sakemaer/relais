package fr.sakemaer.relais.desktop

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.desktop.audio.DesktopAudioPipeline
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopDatabase
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.engine.DesktopInboundHandler
import fr.sakemaer.relais.desktop.engine.DesktopNodeEngine
import fr.sakemaer.relais.desktop.engine.DesktopPropagationSelector
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.desktop.platform.DesktopPlatformActions
import fr.sakemaer.relais.desktop.platform.DesktopSecretStore
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.lxmf.LxmfCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import fr.sakemaer.relais.shared.core.SharedAnnounce
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap

class DesktopPropagationReliabilityTest {

    private class MemCable(
        override val id: String,
    ) : RnsInterface {
        override val name: String = id
        override val kind: RnsInterface.Kind = RnsInterface.Kind.TCP_CLIENT
        override val bitrateBps: Long = 10_000_000L
        override var isOnline: Boolean = false; private set
        override var txBytes: Long = 0L; private set
        override var rxBytes: Long = 0L; private set
        private val inbound = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
        override val incomingFrames: Flow<ByteArray> = inbound.asSharedFlow()
        var peer: MemCable? = null

        override suspend fun start() { isOnline = true }
        override suspend fun stop() { isOnline = false }
        override suspend fun sendFrame(frame: ByteArray): Boolean {
            if (!isOnline) return false
            val target = peer ?: return false
            if (!target.isOnline) return false
            txBytes += frame.size
            target.rxBytes += frame.size
            return target.inbound.tryEmit(frame.copyOf())
        }
    }

    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("relais-desktop-prop-rel").toFile()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun resolveRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(5) {
            if (dir != null && File(dir, "relais-shared").isDirectory) return dir!!
            dir = dir?.parentFile
        }
        error("Could not locate repository root")
    }

    private fun registerPropHandler(
        transport: RnsTransport,
        pnIdentity: RnsIdentity,
        requestDelayMs: Long = 0L,
        onFirstRequestEntered: CompletableDeferred<Unit>? = null,
        storedByTid: ConcurrentHashMap<String, Pair<String, ByteArray>> = ConcurrentHashMap(),
    ): Pair<ByteArray, String> {
        val destHash = RnsDestination.destinationHash(pnIdentity, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_PROPAGATION)
        val destHex = RelaisCryptoPrimitives.toHexLower(destHash)
        transport.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = destHash,
                identity = pnIdentity,
                onData = {},
                onLinkRequest = { reqPkt, ifaceId ->
                    RnsLink.acceptInbound(transport, reqPkt, pnIdentity, ifaceId) { link ->
                        var requesterHex: String? = null
                        link.onRemoteIdentified = { id ->
                            requesterHex = RelaisCryptoPrimitives.toHexLower(
                                RnsDestination.destinationHash(id, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY),
                            )
                        }
                        link.onRequest = { _, _, reqData ->
                            onFirstRequestEntered?.complete(Unit)
                            if (requestDelayMs > 0L) delay(requestDelayMs)
                            val reqList = reqData as? List<*>
                            val wants = reqList?.getOrNull(0) as? List<*>
                            val haves = reqList?.getOrNull(1) as? List<*>
                            when {
                                wants == null && haves == null -> {
                                    val dst = requesterHex.orEmpty()
                                    storedByTid.entries.filter { it.value.first == dst }
                                        .map { listOf<Any>(RelaisCryptoPrimitives.hexToBytes(it.key), it.value.second.size) }
                                }
                                wants == null && haves != null -> {
                                    haves.mapNotNull { it as? ByteArray }.forEach {
                                        storedByTid.remove(RelaisCryptoPrimitives.toHexLower(it))
                                    }
                                    0
                                }
                                wants != null -> wants.mapNotNull { w ->
                                    (w as? ByteArray)?.let { storedByTid[RelaisCryptoPrimitives.toHexLower(it)]?.second }
                                }
                                else -> 0
                            }
                        }
                    }
                },
            ),
        )
        return destHash to destHex
    }

    @Test
    fun desktopStartSubscribesCollectorsBeforeInterfacesAndSerializesForcedSync() = runBlocking {
        val engineSrc = File(resolveRepoRoot(), "desktop/src/main/kotlin/fr/sakemaer/relais/desktop/engine/DesktopNodeEngine.kt").readText()
        val startBody = engineSrc.substringAfter("suspend fun startIfReady()").substringBefore("suspend fun reloadInterfaces()")
        val announceIdx = startBody.indexOf("announceJob =")
        val inboundIdx = startBody.indexOf("inboundJob =")
        val reloadIdx = startBody.indexOf("reloadInterfacesLocked()")
        assertTrue(announceIdx in 1 until reloadIdx)
        assertTrue(inboundIdx in 1 until reloadIdx)
        assertTrue(engineSrc.contains("propSyncMutex.withLock"))
        assertTrue(engineSrc.contains("hasReachableInterfaceForPropagation()"))

        val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = File(tempDir, "serialized").path, osName = "Linux")
        val vault = DesktopVault(dirs, DesktopSecretStore(dirs, useOsBackend = false))
        val db = DesktopDatabase(dirs)
        val platform = DesktopPlatformActions(dirs)
        val idDao = DesktopIdentityNetworkDao(db, vault)
        val contactsDao = DesktopContactsGroupsDao(db, vault)
        val msgsDao = DesktopMessagesDao(db, vault, contactsDao)
        idDao.resolveOrCreateIdentity("BobDesktop", onboardingDone = true)
        val inbound = DesktopInboundHandler(idDao, contactsDao, msgsDao, vault, platform)
        val engine = DesktopNodeEngine(idDao, contactsDao, msgsDao, vault, DesktopAudioPipeline(), inbound, enableNetworkSockets = false)
        val relayTransport = RnsTransport()

        try {
            val slowPnId = RnsIdentity.generate()
            val healthyPnId = RnsIdentity.generate()
            val slowEntered = CompletableDeferred<Unit>()
            val (slowDest, slowHex) = registerPropHandler(relayTransport, slowPnId, requestDelayMs = 600L, onFirstRequestEntered = slowEntered)
            val stored = ConcurrentHashMap<String, Pair<String, ByteArray>>()
            val (healthyDest, healthyHex) = registerPropHandler(relayTransport, healthyPnId, storedByTid = stored)

            idDao.upsertAnnounce(SharedAnnounce(slowHex, slowPnId.hexHash, RelaisCryptoPrimitives.toHexLower(slowPnId.publicKey), "SlowPN", "lxmf.propagation", 1, "desk-w", 2_000L))
            idDao.upsertAnnounce(SharedAnnounce(healthyHex, healthyPnId.hexHash, RelaisCryptoPrimitives.toHexLower(healthyPnId.publicKey), "HealthyPN", "lxmf.propagation", 2, "desk-w", 1_000L))

            engine.startIfReady()
            val deskT = engine.transport!!
            val bobId = engine.localIdentity!!
            val bobDest = engine.router!!.deliveryDestHash
            val bobDestHex = RelaisCryptoPrimitives.toHexLower(bobDest)

            val wireDesk = MemCable("desk-w")
            val wirePn = MemCable("pn-w")
            wireDesk.peer = wirePn; wirePn.peer = wireDesk
            wireDesk.start(); wirePn.start()
            deskT.registerInterface(wireDesk)
            relayTransport.registerInterface(wirePn)
            deskT.pathTable.updatePath(slowDest, null, 1, wireDesk.id)
            deskT.pathTable.updatePath(healthyDest, null, 2, wireDesk.id)

            val aliceId = RnsIdentity.generate()
            val aliceDest = RnsDestination.destinationHash(aliceId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
            val aliceHex = RelaisCryptoPrimitives.toHexLower(aliceDest)
            contactsDao.upsertContact(aliceHex, "Alice", aliceId.hexHash, RelaisCryptoPrimitives.toHexLower(aliceId.publicKey), "TRUSTED")
            deskT.pathTable.rememberIdentity(aliceDest, aliceId)

            val packedDirect = LxmfCodec.packDirect(
                LxmfMessage(bobDest, aliceDest, System.currentTimeMillis() / 1000.0, "", "delayed manual message"),
                aliceId,
            )
            val enc = bobId.encrypt(packedDirect.fullBytes.copyOfRange(16, packedDirect.fullBytes.size))
            val blob = ByteArray(16 + enc.size).apply {
                System.arraycopy(bobDest, 0, this, 0, 16)
                System.arraycopy(enc, 0, this, 16, enc.size)
            }
            stored[RelaisCryptoPrimitives.toHexLower(RelaisCryptoPrimitives.sha256(blob))] = bobDestHex to blob

            val firstSync = launch { engine.syncPropagationNow(force = false) }
            withTimeout(5_000L) { slowEntered.await() }
            assertTrue("Initial sync should hold propSyncMutex", engine.isSyncingPropagation)

            // Switching to manual while first sync is still running must queue behind mutex instead of being dropped!
            engine.setPropagationConfig("manual", healthyHex)
            firstSync.join()

            val deadline = System.currentTimeMillis() + 6_000L
            while (System.currentTimeMillis() < deadline && msgsDao.listMessages(aliceHex).isEmpty()) {
                delay(25L)
            }
            val msgs = msgsDao.listMessages(aliceHex)
            assertEquals(1, msgs.size)
            assertEquals("delayed manual message", msgs.single().body)
        } finally {
            relayTransport.shutdown()
            engine.shutdown()
            db.close()
        }
    }

    @Test
    fun desktopPropagationLookupSurvivesMoreThan200NonPropagationAnnouncesAndRespectsManualModeBackups() {
        val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = File(tempDir, "lookup").path, osName = "Linux")
        val vault = DesktopVault(dirs, DesktopSecretStore(dirs, useOsBackend = false))
        val db = DesktopDatabase(dirs)
        try {
            val idDao = DesktopIdentityNetworkDao(db, vault)
            val targetPnId = RnsIdentity.generate()
            val backupPnId = RnsIdentity.generate()
            val targetPnDest = RnsDestination.destinationHash(targetPnId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_PROPAGATION)
            val targetPnHex = RelaisCryptoPrimitives.toHexLower(targetPnDest)
            val backupPnHex = RelaisCryptoPrimitives.toHexLower(
                RnsDestination.destinationHash(backupPnId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_PROPAGATION),
            )
            val targetPkHex = RelaisCryptoPrimitives.toHexLower(targetPnId.publicKey)

            idDao.upsertAnnounce(SharedAnnounce(targetPnHex, targetPnId.hexHash, targetPkHex, "SAKEMAER", "lxmf.propagation", 1, "tcp_1", 1_000L))
            idDao.upsertAnnounce(SharedAnnounce(backupPnHex, backupPnId.hexHash, RelaisCryptoPrimitives.toHexLower(backupPnId.publicKey), "BackupPN", "lxmf.propagation", 2, "tcp_1", 1_100L))
            repeat(240) { i ->
                val d = "%032x".format(i + 1)
                idDao.upsertAnnounce(SharedAnnounce(d, d, "11".repeat(64), "Peer$i", "lxmf.delivery", 3, "tcp_1", 10_000L + i))
            }

            assertEquals(targetPkHex, idDao.findAnnounce(targetPnHex)?.publicKeyHex)
            val propList = idDao.listAnnouncesByAspect("lxmf.propagation", 200)
            assertEquals(2, propList.size)
            assertTrue(propList.any { it.destHash == targetPnHex })

            val transport = RnsTransport()
            val router = fr.sakemaer.relais.reticulum.lxmf.LxmfRouter(transport, RnsIdentity.generate(), "Me")
            val selector = DesktopPropagationSelector(idDao)
            val selected = selector.setModeAndNode("manual", targetPnHex, router, transport, null)
            assertEquals(targetPnHex, selected)
            assertNotNull("Manual PN outside top-200 global announces must still pre-seed identity", transport.pathTable.recallIdentity(targetPnDest))
            assertTrue("Manual mode must NOT enqueue backup propagation nodes", selector.resolveBackupNodes(router, transport).isEmpty())

            selector.setModeAndNode("auto", "", router, transport, null)
            assertEquals(1, selector.resolveBackupNodes(router, transport).size)
            transport.shutdown()
        } finally {
            db.close()
        }
    }
}
