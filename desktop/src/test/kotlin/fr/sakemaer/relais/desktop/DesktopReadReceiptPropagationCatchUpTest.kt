package fr.sakemaer.relais.desktop

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.desktop.audio.DesktopAudioPipeline
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopDatabase
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.engine.DesktopInboundHandler
import fr.sakemaer.relais.desktop.engine.DesktopNodeEngine
import fr.sakemaer.relais.desktop.engine.DesktopReadReceiptDispatcher
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.desktop.platform.DesktopPlatformActions
import fr.sakemaer.relais.desktop.platform.DesktopSecretStore
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.features.messaging.domain.usecase.ReadReceiptDeliveryPolicy
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfInteractionCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfReadReceiptCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DesktopReadReceiptPropagationCatchUpTest {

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
        override val kind: RnsInterface.Kind = RnsInterface.Kind.TCP_CLIENT,
    ) : RnsInterface {
        override val bitrateBps = 10_000_000L
        override var isOnline = false; private set
        override var txBytes = 0L; private set
        override var rxBytes = 0L; private set
        private val inbound = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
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
            return target.inbound.tryEmit(frame.copyOf())
        }
    }

    private lateinit var rootTemp: File

    @Before
    fun setUp() { rootTemp = Files.createTempDirectory("relais-rr-catchup").toFile() }

    @After
    fun tearDown() { rootTemp.deleteRecursively() }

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
    fun propagatedReceiptRetainsDirectConfirmAndHealsViaPiggybackReply() = runBlocking {
        val alice = createNode("alice-piggy", "Alice")
        val bob = createNode("bob-piggy", "Bob")
        val pnId = RnsIdentity.generate()
        val pnTransport = RnsTransport()
        try {
            alice.engine.startIfReady()
            bob.engine.startIfReady()
            val wireA = InMemoryWireInterface("a-b", "AtoB")
            val wireB = InMemoryWireInterface("b-a", "BtoA")
            wireA.peer = wireB; wireB.peer = wireA
            wireA.start(); wireB.start()
            alice.engine.transport!!.registerInterface(wireA)
            bob.engine.transport!!.registerInterface(wireB)

            val bobPnWire = InMemoryWireInterface("b-pn", "BtoPn")
            val pnBobWire = InMemoryWireInterface("pn-b", "PnToB")
            bobPnWire.peer = pnBobWire; pnBobWire.peer = bobPnWire
            bobPnWire.start(); pnBobWire.start()
            bob.engine.transport!!.registerInterface(bobPnWire)
            pnTransport.registerInterface(pnBobWire)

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
            bob.engine.transport!!.pathTable.rememberIdentity(pnDest, pnId)
            bob.engine.transport!!.pathTable.rememberPropagationStampCostExact(pnDest, 2.0)
            bob.engine.router!!.propagationNodeDestHash = pnDest

            val aliceDest = alice.engine.router!!.deliveryDestHex.lowercase()
            val bobDest = bob.engine.router!!.deliveryDestHex.lowercase()
            val aliceId = alice.engine.localIdentity!!
            val bobId = bob.engine.localIdentity!!
            alice.contactsDao.upsertContact(bobDest, "Bob", bobId.hexHash, RelaisCryptoPrimitives.toHexLower(bobId.publicKey), "TRUSTED")
            bob.contactsDao.upsertContact(aliceDest, "Alice", aliceId.hexHash, RelaisCryptoPrimitives.toHexLower(aliceId.publicKey), "TRUSTED")
            alice.engine.transport!!.pathTable.rememberIdentity(RelaisCryptoPrimitives.hexToBytes(bobDest), bobId)
            bob.engine.transport!!.pathTable.rememberIdentity(RelaisCryptoPrimitives.hexToBytes(aliceDest), aliceId)

            alice.engine.sendTextOrMedia(bobDest, isGroup = false, body = "first-msg")
            val rxDeadline = System.currentTimeMillis() + 4_000L
            var rxHash: String? = null
            while (System.currentTimeMillis() < rxDeadline) {
                rxHash = bob.msgsDao.listMessages(aliceDest).firstOrNull { !it.outgoing }?.messageHash
                if (rxHash != null) break
                delay(25L)
            }
            assertNotNull(rxHash)
            assertTrue(bob.contactsDao.getContact(aliceDest)!!.supportsReadReceipts)
            bob.msgsDao.markConversationRead(aliceDest)

            // Take Alice offline so Bob's read receipt falls back to PN (~19.8s timeout chain) -> must enqueue DIRECT_CONFIRM
            wireA.stop()
            bob.engine.sendReadReceipts(aliceDest, listOf(rxHash!!))
            val confirmDeadline = System.currentTimeMillis() + 35_000L
            while (System.currentTimeMillis() < confirmDeadline) {
                if (bob.msgsDao.listDueQueueEntries(Long.MAX_VALUE).any { it.reason == ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT_DIRECT_CONFIRM }) break
                delay(100L)
            }
            val queued = bob.msgsDao.listDueQueueEntries(Long.MAX_VALUE)
            assertEquals(
                "Expected DIRECT_CONFIRM entry for $rxHash, got: $queued",
                1,
                queued.count { it.reason == ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT_DIRECT_CONFIRM && it.messageHash == rxHash },
            )
            assertEquals(0L, alice.msgsDao.listMessages(bobDest).single().peerReadAtMs)

            // Reconnect Alice directly; Bob sends a normal reply -> piggybacks rxHash and clears DIRECT_CONFIRM
            wireA.start()
            bob.engine.sendTextOrMedia(aliceDest, isGroup = false, body = "reply-after-sync")
            val healedDeadline = System.currentTimeMillis() + 10_000L
            while (System.currentTimeMillis() < healedDeadline) {
                if (alice.msgsDao.listMessages(bobDest).single { it.outgoing }.peerReadAtMs > 0L) break
                delay(25L)
            }
            assertTrue("Piggybacked reply must heal earlier message to READ", alice.msgsDao.listMessages(bobDest).single { it.outgoing }.peerReadAtMs > 0L)
            assertTrue(bob.msgsDao.listDueQueueEntries(Long.MAX_VALUE).none { ReadReceiptDeliveryPolicy.isReadReceiptQueueReason(it.reason) })
        } finally {
            pnTransport.shutdown()
            alice.engine.shutdown(); bob.engine.shutdown()
            alice.db.close(); bob.db.close()
        }
    }

    @Test
    fun catchUpWindowAndOfflineDirectConfirmDeferWorkCleanly() = runBlocking {
        val node = createNode("catchup-node", "Bob")
        try {
            val peerHex = "ab".repeat(16)
            val m1 = "11".repeat(32)
            val m2 = "22".repeat(32)
            val now = System.currentTimeMillis()
            node.contactsDao.upsertContact(peerHex, "Alice", "cd".repeat(16), "ef".repeat(64), "TRUSTED")
            node.msgsDao.upsertMessage(SharedMessage(m1, peerHex, false, peerHex, false, "one", SharedMessageKind.TEXT, SharedDeliveryState.DELIVERED, timestampMs = now - 5_000L), readAtMs = now - 2_000L)
            node.msgsDao.upsertMessage(SharedMessage(m2, peerHex, false, peerHex, false, "two", SharedMessageKind.TEXT, SharedDeliveryState.DELIVERED, timestampMs = now - 1_000L), readAtMs = now)

            // 1. Trailing catch-up window includes m1 when sending receipt for m2
            val captured = ArrayList<Pair<List<String>, Boolean>>()
            DesktopReadReceiptDispatcher.sendReadReceipts(node.msgsDao, peerHex, listOf(m2), now) { _, fields, allowProp ->
                captured += (LxmfReadReceiptCodec.decodeReadReceipt(fields)?.targetMessageHashes.orEmpty()) to allowProp
                LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT
            }
            assertEquals(1, captured.size)
            assertEquals(listOf(m2, m1), captured[0].first)
            assertTrue(captured[0].second)

            // 2. Offline direct-confirm defers without dispatching or burning attempts
            DesktopReadReceiptDispatcher.enqueuePendingReadReceipts(
                node.msgsDao, peerHex, listOf(m1), now, attempts = 2, nextRetryMs = 0L,
                reason = ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT_DIRECT_CONFIRM,
            )
            var called = 0
            DesktopReadReceiptDispatcher.flushPendingReadReceipts(
                node.contactsDao, node.msgsDao, node.msgsDao.listDueQueueEntries(now), mutableSetOf(),
                hasLivePath = { false }, forceDirectConfirm = false,
            ) { _, _, _ -> called++; LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT }
            assertEquals(0, called)
            assertEquals(2, node.msgsDao.listDueQueueEntries(Long.MAX_VALUE).single().attempts)

            // 3. Forced direct-confirm dispatches with allowPropagatedFallback = false and clears on direct delivery
            var allowPropSeen = true
            DesktopReadReceiptDispatcher.flushPendingReadReceipts(
                node.contactsDao, node.msgsDao, node.msgsDao.listDueQueueEntries(Long.MAX_VALUE, targetDestHash = peerHex), mutableSetOf(),
                hasLivePath = { true }, forceDirectConfirm = true,
            ) { _, _, allowProp -> allowPropSeen = allowProp; LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT }
            assertFalse(allowPropSeen)
            assertTrue(node.msgsDao.listDueQueueEntries(Long.MAX_VALUE).isEmpty())
        } finally {
            node.engine.shutdown()
            node.db.close()
        }
    }

    @Test
    fun monotonicCascadeHealsDeliveredOnlyAndIsolatesConversations() {
        val node = createNode("cascade-node", "Alice")
        try {
            val bobHex = "10".repeat(16)
            val carolHex = "20".repeat(16)
            val m1Delivered = "a1".repeat(32)
            val m2SentRelay = "a2".repeat(32)
            val m3Sending = "a3".repeat(32)
            val m4Delivered = "a4".repeat(32)
            val carolMsg = "c1".repeat(32)

            node.msgsDao.upsertMessage(SharedMessage(m1Delivered, bobHex, false, "01".repeat(16), true, "d1", SharedMessageKind.TEXT, SharedDeliveryState.DELIVERED, timestampMs = 1_000L))
            node.msgsDao.upsertMessage(SharedMessage(m2SentRelay, bobHex, false, "01".repeat(16), true, "p2", SharedMessageKind.TEXT, SharedDeliveryState.SENT, timestampMs = 2_000L))
            node.msgsDao.upsertMessage(SharedMessage(m3Sending, bobHex, false, "01".repeat(16), true, "s3", SharedMessageKind.TEXT, SharedDeliveryState.SENDING, timestampMs = 3_000L))
            node.msgsDao.upsertMessage(SharedMessage(m4Delivered, bobHex, false, "01".repeat(16), true, "d4", SharedMessageKind.TEXT, SharedDeliveryState.DELIVERED, timestampMs = 4_000L))
            node.msgsDao.upsertMessage(SharedMessage(carolMsg, carolHex, false, "01".repeat(16), true, "carol", SharedMessageKind.TEXT, SharedDeliveryState.DELIVERED, timestampMs = 1_500L))

            // Spoofed receipt from Bob referencing Carol's message must be ignored
            assertEquals(0, node.msgsDao.markOutgoingMessagesReadByPeer(bobHex, listOf(carolMsg), 9_000L))
            assertEquals(0L, node.msgsDao.getMessage(carolMsg)!!.peerReadAtMs)

            // Receipt for m4 cascades to m1 (DELIVERED), NEVER m2 (SENT/propagated) or m3 (SENDING)
            node.msgsDao.markOutgoingMessagesReadByPeer(bobHex, listOf(m4Delivered), 9_000L)
            assertEquals(9_000L, node.msgsDao.getMessage(m4Delivered)!!.peerReadAtMs)
            assertEquals(9_000L, node.msgsDao.getMessage(m1Delivered)!!.peerReadAtMs)
            assertEquals(0L, node.msgsDao.getMessage(m2SentRelay)!!.peerReadAtMs)
            assertEquals(0L, node.msgsDao.getMessage(m3Sending)!!.peerReadAtMs)

            // Direct reply/explicit target targeting m2 heals m2 explicitly
            assertEquals(1, node.msgsDao.markOutgoingMessagesReadByPeer(bobHex, listOf(m2SentRelay), 10_000L))
            assertEquals(10_000L, node.msgsDao.getMessage(m2SentRelay)!!.peerReadAtMs)
            assertEquals(SharedDeliveryState.DELIVERED, node.msgsDao.getMessage(m2SentRelay)!!.deliveryState)
            assertTrue(LxmfInteractionCodec.decodeReply(LxmfInteractionCodec.encodeReplyFields(m2SentRelay)) != null)
        } finally {
            node.engine.shutdown()
            node.db.close()
        }
    }
}
