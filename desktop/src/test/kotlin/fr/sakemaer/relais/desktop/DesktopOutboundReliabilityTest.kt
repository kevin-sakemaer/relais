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
import fr.sakemaer.relais.desktop.platform.DesktopSingleInstanceLock
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo
import fr.sakemaer.relais.features.messaging.domain.model.PeerTransportKind
import fr.sakemaer.relais.features.messaging.domain.usecase.ReadReceiptDeliveryPolicy
import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPack
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsPacket
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import fr.sakemaer.relais.shared.core.SharedAnnounce
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList

class DesktopOutboundReliabilityTest {

    private data class PeerNode(
        val db: DesktopDatabase,
        val idDao: DesktopIdentityNetworkDao,
        val contactsDao: DesktopContactsGroupsDao,
        val msgsDao: DesktopMessagesDao,
        val inbound: DesktopInboundHandler,
        val engine: DesktopNodeEngine,
    )

    private class InMemoryWireInterface(
        override val id: String,
        override val name: String,
        override val kind: RnsInterface.Kind = RnsInterface.Kind.TCP_CLIENT,
    ) : RnsInterface {
        override val bitrateBps = 10_000_000L
        override var isOnline = false; private set
        override var txBytes = 0L; private set
        override var rxBytes = 0L; private set
        private val inbound = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
        override val incomingFrames: Flow<ByteArray> = inbound.asSharedFlow()
        var peer: InMemoryWireInterface? = null
        val txPackets = CopyOnWriteArrayList<RnsPacket>()

        override suspend fun start() { isOnline = true }
        override suspend fun stop() { isOnline = false }
        override suspend fun sendFrame(frame: ByteArray): Boolean {
            if (!isOnline) return false
            RnsPacket.unpack(frame)?.let { txPackets += it }
            val target = peer ?: return false
            if (!target.isOnline) return false
            txBytes += frame.size
            target.rxBytes += frame.size
            return target.inbound.tryEmit(frame.copyOf())
        }
    }

    private lateinit var rootTemp: File

    @Before
    fun setUp() {
        rootTemp = Files.createTempDirectory("relais-desktop-reliability").toFile()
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
        return PeerNode(db, idDao, contactsDao, msgsDao, inbound, engine)
    }

    @Test
    fun propagatedDeliveryMarksMessageAsSentNotDelivered() = runBlocking {
        val alice = createNode("alice-prop", "Alice")
        val pnId = RnsIdentity.generate()
        val bobId = RnsIdentity.generate()
        val pnTransport = RnsTransport()
        try {
            alice.engine.startIfReady()
            val aliceT = alice.engine.transport!!
            val wireA = InMemoryWireInterface("mem-a-pn", "AliceToPn")
            val wirePn = InMemoryWireInterface("mem-pn-a", "PnToAlice")
            wireA.peer = wirePn; wirePn.peer = wireA
            wireA.start(); wirePn.start()
            aliceT.registerInterface(wireA)
            pnTransport.registerInterface(wirePn)

            val pnDest = RnsDestination.destinationHash(pnId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_PROPAGATION)
            pnTransport.registerLocalDestination(
                RnsTransport.LocalDestinationHandler(
                    destHash = pnDest,
                    identity = pnId,
                    onData = {},
                    onLinkRequest = { reqPkt, ifaceId ->
                        RnsLink.acceptInbound(pnTransport, reqPkt, pnId, ifaceId) { link ->
                            link.onPacketWithRaw = { pkt, _ -> link.provePacket(pkt) }
                        }
                    },
                ),
            )
            aliceT.pathTable.rememberIdentity(pnDest, pnId)
            aliceT.pathTable.rememberPropagationStampCostExact(pnDest, 2.0)
            alice.engine.router!!.propagationNodeDestHash = pnDest

            val bobDest = RnsDestination.destinationHash(bobId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
            val bobDestHex = RelaisCryptoPrimitives.toHexLower(bobDest)
            alice.contactsDao.upsertContact(bobDestHex, "OfflineBob", bobId.hexHash, RelaisCryptoPrimitives.toHexLower(bobId.publicKey), "TRUSTED")
            aliceT.pathTable.rememberIdentity(bobDest, bobId)

            alice.engine.sendTextOrMedia(bobDestHex, isGroup = false, body = "stored on relay")

            val stored = alice.msgsDao.listMessages(bobDestHex).single()
            assertEquals(SharedDeliveryState.SENT, stored.deliveryState)
            assertEquals(0L, stored.deliveredAtMs)
        } finally {
            pnTransport.shutdown()
            alice.engine.shutdown()
            alice.db.close()
        }
    }

    @Test
    fun rapidBurstOfEightMessagesWithConcurrentTypingDeliversAllEightAndReadReceipts() = runBlocking {
        val alice = createNode("alice-burst", "Alice")
        val bob = createNode("bob-burst", "Bob")
        try {
            alice.engine.startIfReady()
            bob.engine.startIfReady()
            val wireA = InMemoryWireInterface("tcp-a", "AliceTcp")
            val wireB = InMemoryWireInterface("tcp-b", "BobTcp")
            wireA.peer = wireB; wireB.peer = wireA
            wireA.start(); wireB.start()
            alice.engine.transport!!.registerInterface(wireA)
            bob.engine.transport!!.registerInterface(wireB)

            val aliceDest = alice.engine.router!!.deliveryDestHex.lowercase()
            val bobDest = bob.engine.router!!.deliveryDestHex.lowercase()
            val aliceId = alice.engine.localIdentity!!
            val bobId = bob.engine.localIdentity!!

            bob.contactsDao.upsertContact(aliceDest, "Alice", aliceId.hexHash, RelaisCryptoPrimitives.toHexLower(aliceId.publicKey), "TRUSTED")
            alice.contactsDao.upsertContact(bobDest, "Bob", bobId.hexHash, RelaisCryptoPrimitives.toHexLower(bobId.publicKey), "TRUSTED")
            alice.engine.transport!!.pathTable.rememberIdentity(RelaisCryptoPrimitives.hexToBytes(bobDest), bobId)
            bob.engine.transport!!.pathTable.rememberIdentity(RelaisCryptoPrimitives.hexToBytes(aliceDest), aliceId)
            alice.engine.transport!!.pathTable.updatePath(RelaisCryptoPrimitives.hexToBytes(bobDest), null, 1, wireA.id)
            bob.engine.transport!!.pathTable.updatePath(RelaisCryptoPrimitives.hexToBytes(aliceDest), null, 1, wireB.id)

            // Typing indicators must never generate PKT_LINKREQUEST
            alice.engine.sendTyping(bobDest, true)
            delay(100L)
            assertFalse(
                "Ephemeral typing must never send PKT_LINKREQUEST",
                wireA.txPackets.any { it.packetType == RnsConstants.PKT_LINKREQUEST },
            )

            // Send 8 messages in a rapid concurrent burst interleaved with typing stop
            val jobs = (1..8).map { idx ->
                async {
                    if (idx == 4) alice.engine.sendTyping(bobDest, false)
                    alice.engine.sendTextOrMedia(bobDest, isGroup = false, body = "msg-$idx")
                }
            }
            jobs.awaitAll()

            val deadline = System.currentTimeMillis() + 6_000L
            while (System.currentTimeMillis() < deadline) {
                if (bob.msgsDao.listMessages(aliceDest).count { !it.outgoing } == 8) break
                delay(50L)
            }

            val bobReceived = bob.msgsDao.listMessages(aliceDest).filter { !it.outgoing }
            assertEquals(8, bobReceived.size)
            assertEquals((1..8).map { "msg-$it" }.toSet(), bobReceived.map { it.body }.toSet())

            val aliceSent = alice.msgsDao.listMessages(bobDest).filter { it.outgoing }
            assertEquals(8, aliceSent.size)
            assertTrue(aliceSent.all { it.deliveryState == SharedDeliveryState.DELIVERED })

            bob.engine.sendReadReceipts(aliceDest, bobReceived.map { it.messageHash })
            val readDeadline = System.currentTimeMillis() + 5_000L
            while (System.currentTimeMillis() < readDeadline) {
                if (alice.msgsDao.listMessages(bobDest).count { it.outgoing && it.peerReadAtMs > 0L } == 8) break
                delay(50L)
            }
            assertEquals(8, alice.msgsDao.listMessages(bobDest).count { it.outgoing && it.peerReadAtMs > 0L })
        } finally {
            alice.engine.shutdown(); bob.engine.shutdown()
            alice.db.close(); bob.db.close()
        }
    }

    @Test
    fun queuedRetryLinksWireHashSoReadReceiptMarksMessageRead() = runBlocking {
        val alice = createNode("alice-retry", "Alice")
        val bob = createNode("bob-retry", "Bob")
        try {
            alice.engine.startIfReady()
            bob.engine.startIfReady()
            val wireA = InMemoryWireInterface("retry-a", "AliceWire")
            val wireB = InMemoryWireInterface("retry-b", "BobWire")
            wireA.peer = wireB; wireB.peer = wireA
            alice.engine.transport!!.registerInterface(wireA)
            bob.engine.transport!!.registerInterface(wireB)

            val aliceDest = alice.engine.router!!.deliveryDestHex.lowercase()
            val bobDest = bob.engine.router!!.deliveryDestHex.lowercase()
            val aliceId = alice.engine.localIdentity!!
            val bobId = bob.engine.localIdentity!!
            bob.contactsDao.upsertContact(aliceDest, "Alice", aliceId.hexHash, RelaisCryptoPrimitives.toHexLower(aliceId.publicKey), "TRUSTED")
            alice.contactsDao.upsertContact(bobDest, "Bob", bobId.hexHash, RelaisCryptoPrimitives.toHexLower(bobId.publicKey), "TRUSTED")

            // Send while offline -> queues into pending_outbound_queue
            alice.engine.sendTextOrMedia(bobDest, isGroup = false, body = "queued-after-offline")
            val queuedBefore = alice.msgsDao.listMessages(bobDest).single()
            assertEquals(SharedDeliveryState.SENDING, queuedBefore.deliveryState)

            // Bring links online and force queue due time
            wireA.start(); wireB.start()
            alice.engine.transport!!.pathTable.rememberIdentity(RelaisCryptoPrimitives.hexToBytes(bobDest), bobId)
            bob.engine.transport!!.pathTable.rememberIdentity(RelaisCryptoPrimitives.hexToBytes(aliceDest), aliceId)
            alice.db.withDb { conn ->
                conn.createStatement().use { it.executeUpdate("UPDATE pending_outbound_queue SET next_retry_ms = 0") }
            }

            alice.engine.flushOutboundQueue()

            val deadline = System.currentTimeMillis() + 4_000L
            var rxHash: String? = null
            while (System.currentTimeMillis() < deadline) {
                rxHash = bob.msgsDao.listMessages(aliceDest).firstOrNull { it.body == "queued-after-offline" }?.messageHash
                if (rxHash != null) break
                delay(50L)
            }
            assertNotNull("Bob must receive retried message", rxHash)
            assertEquals(SharedDeliveryState.DELIVERED, alice.msgsDao.listMessages(bobDest).single().deliveryState)

            bob.engine.sendReadReceipts(aliceDest, listOf(rxHash!!))
            val readDeadline = System.currentTimeMillis() + 4_000L
            while (System.currentTimeMillis() < readDeadline) {
                if (alice.msgsDao.listMessages(bobDest).single().peerReadAtMs > 0L) break
                delay(50L)
            }
            assertTrue("Retried message must flip peerReadAtMs on read receipt", alice.msgsDao.listMessages(bobDest).single().peerReadAtMs > 0L)
        } finally {
            alice.engine.shutdown(); bob.engine.shutdown()
            alice.db.close(); bob.db.close()
        }
    }

    @Test
    fun desktopHandleAnnounceRecordsStampCostsAndTransferLimitInPathTable() {
        val node = createNode("announce-meta", "MetaDesktop")
        try {
            val transport = RnsTransport()
            val pnId = RnsIdentity.generate()
            val propAppData = MinimalMsgPack.pack(
                listOf<Any?>(
                    false,
                    1765555555L,
                    true,
                    153600,
                    307200,
                    listOf(13, 3, 24),
                    mapOf(1 to "SAKEMAER".toByteArray(Charsets.UTF_8)),
                    listOf(13.0, 3.0, 24.0),
                ),
            )
            val propPkt = RnsDestination.buildAnnouncePacket(pnId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_PROPAGATION, appData = propAppData)
            val propInfo = RnsDestination.parseAndVerifyAnnounce(propPkt)!!
            node.inbound.handleAnnounce(RnsTransport.InboundAnnounceEvent(propInfo, "tcp_sakemaer"), transport)

            assertEquals(13.0, transport.pathTable.recallPropagationStampCostExact(propInfo.destinationHash)!!, 0.001)
            assertEquals(153600, transport.pathTable.recallPropagationTransferLimitKb(propInfo.destinationHash))

            val peerId = RnsIdentity.generate()
            val delivAppData = LxmaUriCodec.encodeAnnounceAppData("PixelPeer", stampCost = 8)
            val delivPkt = RnsDestination.buildAnnouncePacket(peerId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY, appData = delivAppData)
            val delivInfo = RnsDestination.parseAndVerifyAnnounce(delivPkt)!!
            node.inbound.handleAnnounce(RnsTransport.InboundAnnounceEvent(delivInfo, "auto_lan"), transport)

            assertEquals(8, transport.pathTable.recallLxmfStampCost(delivInfo.destinationHash))
            transport.shutdown()
        } finally {
            node.db.close()
        }
    }

    @Test
    fun desktopPersistsDestinationStampAndReloadsWithoutRemining() = runBlocking {
        val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = File(rootTemp, "stamp-persist").path, osName = "Linux")
        val secrets = DesktopSecretStore(dirs, useOsBackend = false)
        val vault = DesktopVault(dirs, secrets)
        val db = DesktopDatabase(dirs)
        val platform = DesktopPlatformActions(dirs)
        val idDao = DesktopIdentityNetworkDao(db, vault)
        val contactsDao = DesktopContactsGroupsDao(db, vault)
        val msgsDao = DesktopMessagesDao(db, vault, contactsDao)
        val audio = DesktopAudioPipeline()
        val inbound = DesktopInboundHandler(idDao, contactsDao, msgsDao, vault, platform)
        idDao.resolveOrCreateIdentity("StampAlice", onboardingDone = true)
        val engine1 = DesktopNodeEngine(idDao, contactsDao, msgsDao, vault, audio, inbound, enableNetworkSockets = false)
        var engine2: DesktopNodeEngine? = null
        try {
            engine1.startIfReady()
            val wire1 = InMemoryWireInterface("wire-stamp-1", "Wire1")
            val sink1 = InMemoryWireInterface("sink-stamp-1", "Sink1")
            wire1.peer = sink1; sink1.peer = wire1
            wire1.start(); sink1.start()
            engine1.transport!!.registerInterface(wire1)

            engine1.announceNow()
            val destHex = engine1.router!!.deliveryDestHex.lowercase()
            val storedHex = idDao.getSetting("rns_dst_stamp_$destHex").orEmpty()
            assertEquals("Desktop must persist 14-byte destination stamp", 28, storedHex.length)
            assertTrue(wire1.txPackets.any { it.packetType == RnsConstants.PKT_ANNOUNCE })
            engine1.shutdown()

            val inbound2 = DesktopInboundHandler(idDao, contactsDao, msgsDao, vault, platform)
            engine2 = DesktopNodeEngine(idDao, contactsDao, msgsDao, vault, DesktopAudioPipeline(), inbound2, enableNetworkSockets = false)
            engine2.startIfReady()
            val wire2 = InMemoryWireInterface("wire-stamp-2", "Wire2")
            val sink2 = InMemoryWireInterface("sink-stamp-2", "Sink2")
            wire2.peer = sink2; sink2.peer = wire2
            wire2.start(); sink2.start()
            engine2.transport!!.registerInterface(wire2)

            val startMs = System.currentTimeMillis()
            engine2.announceNow()
            val elapsedMs = System.currentTimeMillis() - startMs
            assertTrue("Reloaded node should reuse cached stamp quickly (${elapsedMs}ms)", elapsedMs < 2_500L)
            assertEquals(storedHex, idDao.getSetting("rns_dst_stamp_$destHex"))
            assertTrue(wire2.txPackets.any { it.packetType == RnsConstants.PKT_ANNOUNCE })
        } finally {
            engine2?.shutdown()
            engine1.shutdown()
            db.close()
        }
    }

    @Test
    fun desktopSelectsBackupPropagationNodesAndPersistsUpgradedRouteInSqlite() = runBlocking {
        val node = createNode("backup-route", "RouteAlice")
        try {
            node.engine.startIfReady()
            val t = node.engine.transport!!
            val router = node.engine.router!!

            val p1 = RnsIdentity.generate()
            val p2 = RnsIdentity.generate()
            val p3 = RnsIdentity.generate()
            val pn1 = RelaisCryptoPrimitives.toHexLower(RnsDestination.destinationHash(p1, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_PROPAGATION))
            val pn2 = RelaisCryptoPrimitives.toHexLower(RnsDestination.destinationHash(p2, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_PROPAGATION))
            val pn3 = RelaisCryptoPrimitives.toHexLower(RnsDestination.destinationHash(p3, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_PROPAGATION))
            val now = System.currentTimeMillis()
            node.idDao.upsertAnnounce(SharedAnnounce(pn1, p1.hexHash, RelaisCryptoPrimitives.toHexLower(p1.publicKey), "PN1", "lxmf.propagation", hops = 1, viaInterface = "tcp_1", lastSeenMs = now))
            node.idDao.upsertAnnounce(SharedAnnounce(pn3, p3.hexHash, RelaisCryptoPrimitives.toHexLower(p3.publicKey), "PN3", "lxmf.propagation", hops = 4, viaInterface = "tcp_1", lastSeenMs = now))
            node.idDao.upsertAnnounce(SharedAnnounce(pn2, p2.hexHash, RelaisCryptoPrimitives.toHexLower(p2.publicKey), "PN2", "lxmf.propagation", hops = 2, viaInterface = "tcp_1", lastSeenMs = now))
            router.propagationNodeDestHash = RelaisCryptoPrimitives.hexToBytes(pn1)

            val backups = router.backupPropagationNodesProvider?.invoke().orEmpty().map(RelaisCryptoPrimitives::toHexLower)
            assertEquals(listOf(pn2, pn3), backups)

            val tcpIface = InMemoryWireInterface("tcp_hub", "TCP Hub", kind = RnsInterface.Kind.TCP_CLIENT)
            val lanIface = InMemoryWireInterface("auto_lan", "Auto LAN", kind = RnsInterface.Kind.AUTO_LAN)
            t.registerInterface(tcpIface)
            t.registerInterface(lanIface)

            val peerId = RnsIdentity.generate()
            val hubId = RelaisCryptoPrimitives.randomBytes(16)
            val rawAnn = RnsDestination.buildAnnouncePacket(peerId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY, appData = LxmaUriCodec.encodeAnnounceAppData("PeerTwo"))
            val relayed9Hops = rawAnn.copy(
                headerType = RnsConstants.HEADER_2,
                propagationType = RnsConstants.PROPAGATION_TRANSPORT,
                transportId = hubId,
                hops = 8,
            ).pack()
            t.handleRawInbound(relayed9Hops, "tcp_hub")

            val peerHex = RelaisCryptoPrimitives.toHexLower(rawAnn.destinationHash)
            val deadlineInitial = System.currentTimeMillis() + 2_000L
            while (System.currentTimeMillis() < deadlineInitial) {
                if (node.idDao.listAnnounces().any { it.destHash == peerHex && it.hops == 9 }) break
                delay(25L)
            }
            val storedRelayed = node.idDao.listAnnounces().firstOrNull { it.destHash == peerHex }
            assertNotNull(storedRelayed)
            assertEquals(9, storedRelayed!!.hops)
            assertEquals("tcp_hub", storedRelayed.viaInterface)

            // Same announce over direct auto_lan upgrades PathTable AND persists to SQLite even without duplicate announce event
            t.handleRawInbound(rawAnn.pack(), "auto_lan")
            val storedUpgraded = node.idDao.listAnnounces().firstOrNull { it.destHash == peerHex }
            assertNotNull(storedUpgraded)
            assertEquals(1, storedUpgraded!!.hops)
            assertEquals("auto_lan", storedUpgraded.viaInterface)
        } finally {
            node.engine.shutdown()
            node.db.close()
        }
    }

    @Test
    fun failedOrOfflineDesktopReadReceiptQueuesAndRetriesUntilPeerMarksMessageRead() = runBlocking {
        val alice = createNode("rr-alice", "Alice")
        val bob = createNode("rr-bob", "Bob")
        try {
            alice.engine.startIfReady()
            bob.engine.startIfReady()
            val wireA = InMemoryWireInterface("rr-wire-a", "AliceWire")
            val wireB = InMemoryWireInterface("rr-wire-b", "BobWire")
            wireA.peer = wireB; wireB.peer = wireA
            wireA.start(); wireB.start()
            alice.engine.transport!!.registerInterface(wireA)
            bob.engine.transport!!.registerInterface(wireB)

            val aliceDest = alice.engine.router!!.deliveryDestHex.lowercase()
            val bobDest = bob.engine.router!!.deliveryDestHex.lowercase()
            val aliceId = alice.engine.localIdentity!!
            val bobId = bob.engine.localIdentity!!
            bob.contactsDao.upsertContact(aliceDest, "Alice", aliceId.hexHash, RelaisCryptoPrimitives.toHexLower(aliceId.publicKey), "TRUSTED")
            alice.contactsDao.upsertContact(bobDest, "Bob", bobId.hexHash, RelaisCryptoPrimitives.toHexLower(bobId.publicKey), "TRUSTED")
            alice.engine.transport!!.pathTable.rememberIdentity(RelaisCryptoPrimitives.hexToBytes(bobDest), bobId)
            bob.engine.transport!!.pathTable.rememberIdentity(RelaisCryptoPrimitives.hexToBytes(aliceDest), aliceId)

            alice.engine.sendTextOrMedia(bobDest, isGroup = false, body = "msg-to-ack-later")
            val rxDeadline = System.currentTimeMillis() + 4_000L
            var rxHash: String? = null
            while (System.currentTimeMillis() < rxDeadline) {
                rxHash = bob.msgsDao.listMessages(aliceDest).firstOrNull { !it.outgoing }?.messageHash
                if (rxHash != null) break
                delay(25L)
            }
            assertNotNull(rxHash)
            assertEquals(0L, alice.msgsDao.listMessages(bobDest).single().peerReadAtMs)

            // Take Bob offline and emit read receipt -> must queue persistently in pending_outbound_queue once direct link attempts fail
            wireB.stop()
            bob.engine.sendReadReceipts(aliceDest, listOf(rxHash!!))
            val qDeadline = System.currentTimeMillis() + 25_000L
            while (System.currentTimeMillis() < qDeadline) {
                if (bob.msgsDao.listDueQueueEntries(Long.MAX_VALUE).any { it.reason == ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT }) break
                delay(100L)
            }
            val queued = bob.msgsDao.listDueQueueEntries(Long.MAX_VALUE)
            assertEquals(1, queued.count { it.reason == ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT && it.messageHash == rxHash })

            // Bring Bob back online, force queue entry due, flush -> Alice flips to READ and queue clears
            wireB.start()
            bob.db.withDb { conn -> conn.createStatement().use { it.executeUpdate("UPDATE pending_outbound_queue SET next_retry_ms = 0") } }
            bob.engine.flushOutboundQueue()

            val readDeadline = System.currentTimeMillis() + 4_000L
            while (System.currentTimeMillis() < readDeadline) {
                if (alice.msgsDao.listMessages(bobDest).single().peerReadAtMs > 0L) break
                delay(25L)
            }
            assertTrue("Queued read receipt must mark sender's message READ after reconnect", alice.msgsDao.listMessages(bobDest).single().peerReadAtMs > 0L)
            assertTrue(bob.msgsDao.listDueQueueEntries(Long.MAX_VALUE).none { it.reason == ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT })
        } finally {
            alice.engine.shutdown(); bob.engine.shutdown()
            alice.db.close(); bob.db.close()
        }
    }

    @Test
    fun desktopResolvesLiveAndPersistedPeerRouteAndRequestsMissingPath() = runBlocking {
        val node = createNode("route-track", "RouteDesktop")
        try {
            node.engine.startIfReady()
            val t = node.engine.transport!!
            val peerId = RnsIdentity.generate()
            val peerDest = RnsDestination.destinationHash(peerId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
            val peerHex = RelaisCryptoPrimitives.toHexLower(peerDest)

            // 1. Falls back to persisted announce in SQLite when PathTable has no live path
            node.idDao.upsertAnnounce(SharedAnnounce(peerHex, peerId.hexHash, RelaisCryptoPrimitives.toHexLower(peerId.publicKey), "Peer", "lxmf.delivery", hops = 6, viaInterface = "tcp_hub", lastSeenMs = System.currentTimeMillis()))
            assertEquals(PeerRouteInfo(PeerTransportKind.INTERNET, 6), node.engine.resolvePeerRoute(peerHex))

            // 2. Live PathTable auto_lan overrides persisted 6-hop TCP entry
            val wire = InMemoryWireInterface("auto_lan", "Wi-Fi LAN", kind = RnsInterface.Kind.AUTO_LAN)
            wire.start()
            t.registerInterface(wire)
            t.pathTable.updatePath(peerDest, null, hops = 1, interfaceId = "auto_lan", preferDirectLocal = true)
            assertEquals(PeerRouteInfo(PeerTransportKind.LOCAL, 1), node.engine.resolvePeerRoute(peerHex))

            // 3. Unknown peer without live path triggers retried PATH_REQUEST when interface online
            val missingId = RnsIdentity.generate()
            val missingHex = RelaisCryptoPrimitives.toHexLower(RnsDestination.destinationHash(missingId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY))
            node.engine.requestPeerRouteIfMissing(missingHex)
            val deadline = System.currentTimeMillis() + 2_000L
            while (System.currentTimeMillis() < deadline && wire.txPackets.none { it.packetType == RnsConstants.PKT_DATA }) {
                delay(25L)
            }
            assertTrue("Expected PATH_REQUEST packet when opening 1:1 chat without live route", wire.txPackets.any { it.packetType == RnsConstants.PKT_DATA })
        } finally {
            node.engine.shutdown()
            node.db.close()
        }
    }

    @Test
    fun singleInstanceLockBlocksSecondConcurrentHolderAndReleasesCleanly() {
        val lockDir = File(rootTemp, "single-lock")
        val first = DesktopSingleInstanceLock.tryAcquire(lockDir)
        assertNotNull(first)
        assertNull(DesktopSingleInstanceLock.tryAcquire(lockDir))
        first!!.close()
        val third = DesktopSingleInstanceLock.tryAcquire(lockDir)
        assertNotNull(third)
        third!!.close()
    }
}
