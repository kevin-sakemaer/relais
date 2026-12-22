package fr.sakemaer.relais.reticulum

import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPack
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.lxmf.LxmfOpportunisticSender
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsStamps
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class LxmfAnnounceStampAndMultiHopTimeoutTest {

    private class PipeInterface(
        override val id: String,
        private val peer: () -> PipeInterface,
    ) : RnsInterface {
        override val name: String = id
        override val kind: RnsInterface.Kind = RnsInterface.Kind.TCP_CLIENT
        override val bitrateBps: Long = 10_000_000L
        override var isOnline: Boolean = true
        override var txBytes: Long = 0L
        override var rxBytes: Long = 0L
        private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
        override val incomingFrames: Flow<ByteArray> = _incoming.asSharedFlow()

        override suspend fun start() { isOnline = true }
        override suspend fun stop() { isOnline = false }
        override suspend fun sendFrame(frame: ByteArray): Boolean {
            if (!isOnline) return false
            txBytes += frame.size
            val target = peer()
            target.rxBytes += frame.size
            target._incoming.emit(frame.copyOf())
            return true
        }
    }

    private fun buildStampedDeliveryAnnounce(
        identity: RnsIdentity,
        displayName: String,
        stampCostExact: Double,
        flags: Any,
        lrCost: Double,
        hops: Int = 5,
        context: Int = RnsConstants.CONTEXT_PATH_RESPONSE,
        includeRatchet: Boolean = true,
    ): fr.sakemaer.relais.reticulum.rns.RnsPacket {
        val nh = RnsDestination.nameHash(LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val dh = RnsDestination.destinationHash(nh, identity.identityHash)
        val material = RnsDestination.destinationStampMaterial(dh, identity.publicKey, nh)
        val stamp = RnsStamps.generateStampBlocking(
            material = material,
            targetCost = 6.0,
            stampSize = RnsConstants.STAMP_LENGTH,
            timeoutMs = 10_000L,
        )!!.stamp
        val ratchetPub = if (includeRatchet) RnsIdentity.computeRatchetKeyPair().second else null
        val appData = MinimalMsgPack.pack(
            listOf<Any?>(
                displayName.toByteArray(Charsets.UTF_8),
                kotlin.math.ceil(stampCostExact).toLong(),
                flags,
                stampCostExact,
            ),
        )
        return RnsDestination.buildAnnouncePacket(
            identity = identity,
            appName = LxmfConstants.APP_NAME,
            LxmfConstants.ASPECT_DELIVERY,
            appData = appData,
            ratchetPublic32 = ratchetPub,
            context = context,
            destinationStamp14 = stamp,
            linkRequestCost = lrCost,
        ).copy(hops = hops)
    }

    @Test
    fun deliveryAnnounceIndexesStampCostRatchetAndLinkCostSynchronouslyWithoutCollector() = runBlocking {
        val transport = RnsTransport()
        val peerId = RnsIdentity.generate()
        val destHash = RnsDestination.destinationHash(peerId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val pkt = buildStampedDeliveryAnnounce(
            identity = peerId,
            displayName = "Spec Peer",
            stampCostExact = 8.0,
            flags = listOf(0L),
            lrCost = 3.25,
            hops = 5,
        )

        transport.handleRawInbound(pkt.pack(), "tcp_hub")

        assertTrue(transport.pathTable.hasPath(destHash))
        assertEquals(8.0, transport.pathTable.recallLxmfStampCostExact(destHash)!!, 1e-6)
        assertEquals(8, transport.pathTable.recallLxmfStampCost(destHash))
        assertEquals(3.25, transport.pathTable.recallLinkCost(destHash)!!, 1e-6)
        assertEquals(32, transport.pathTable.recallRatchet(destHash)?.size)
        transport.shutdown()
    }

    @Test
    fun processAnnounceUpdateOnlyStillRefreshesLxmfStampCostSynchronously() = runBlocking {
        val transport = RnsTransport()
        val announceEvents = AtomicInteger(0)
        val collectJob = launch(start = CoroutineStart.UNDISPATCHED) {
            transport.announces.collect { announceEvents.incrementAndGet() }
        }
        try {
            val peerId = RnsIdentity.generate()
            val destHash = RnsDestination.destinationHash(peerId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
            val pkt = buildStampedDeliveryAnnounce(
                identity = peerId,
                displayName = "Update Only Peer",
                stampCostExact = 8.0,
                flags = listOf(0L),
                lrCost = 3.25,
                hops = 1,
                context = RnsConstants.CONTEXT_PATH_RESPONSE,
            )
            val randomBlob = pkt.data.copyOfRange(74, 84)
            // Simulate packet hash already seen + worse cached path with NO lxmfStampCost yet.
            assertTrue(transport.pathTable.markPacketSeenIfNew(pkt.packetHash()))
            assertTrue(
                transport.pathTable.updatePath(
                    destHash = destHash,
                    nextHop = null,
                    hops = 6,
                    interfaceId = "tcp_hub",
                    randomBlob = randomBlob,
                    isPathResponse = false,
                ),
            )
            assertEquals(null, transport.pathTable.recallLxmfStampCostExact(destHash))

            transport.handleRawInbound(pkt.pack(), "tcp_hub")

            assertEquals(0, announceEvents.get())
            assertEquals(2, transport.pathTable.getPath(destHash)?.hops)
            assertEquals(8.0, transport.pathTable.recallLxmfStampCostExact(destHash)!!, 1e-6)
            assertEquals(3.25, transport.pathTable.recallLinkCost(destHash)!!, 1e-6)
        } finally {
            collectJob.cancel()
            transport.shutdown()
        }
    }

    @Test
    fun propagationAnnounceIndexesStampCostAndTransferLimitSynchronouslyWithoutCollector() = runBlocking {
        val transport = RnsTransport()
        val pnId = RnsIdentity.generate()
        val pnDest = RnsDestination.destinationHash(pnId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_PROPAGATION)
        val appData = MinimalMsgPack.pack(
            listOf<Any?>(
                false,
                1_750_000_000L,
                true,
                256L,
                1024L,
                listOf(16L, 3L, 18L),
                mapOf<Any?, Any?>(
                    LxmaUriCodec.PN_META_VERSION to "1.3.2".toByteArray(),
                    LxmaUriCodec.PN_META_NAME to "Sync PN".toByteArray(),
                    LxmaUriCodec.PN_META_IMPL_NAME to "lxmd".toByteArray(),
                ),
                listOf(15.5, 3.0, 18.0),
            ),
        )
        val pkt = RnsDestination.buildAnnouncePacket(
            identity = pnId,
            appName = LxmfConstants.APP_NAME,
            LxmfConstants.ASPECT_PROPAGATION,
            appData = appData,
            context = RnsConstants.CONTEXT_PATH_RESPONSE,
        )

        transport.handleRawInbound(pkt.pack(), "tcp_hub")

        assertTrue(transport.pathTable.hasPath(pnDest))
        assertEquals(15.5, transport.pathTable.recallPropagationStampCostExact(pnDest)!!, 1e-6)
        assertEquals(16, transport.pathTable.recallPropagationStampCost(pnDest))
        assertEquals(256, transport.pathTable.recallPropagationTransferLimitKb(pnDest))
        transport.shutdown()
    }

    @Test
    fun sendMessageImmediatelyAfterPathResponseIncludesValidLxmfStamp() = runBlocking {
        val senderTransport = RnsTransport()
        val receiverTransport = RnsTransport()
        lateinit var senderIf: PipeInterface
        lateinit var receiverIf: PipeInterface
        senderIf = PipeInterface("tcp_sender") { receiverIf }
        receiverIf = PipeInterface("tcp_receiver") { senderIf }
        senderTransport.registerInterface(senderIf)
        receiverTransport.registerInterface(receiverIf)

        val senderId = RnsIdentity.generate()
        val receiverId = RnsIdentity.generate()
        val senderRouter = LxmfRouter(senderTransport, senderId, "Sender")
        val receiverRouter = LxmfRouter(receiverTransport, receiverId, "Receiver")
        senderRouter.start()
        receiverRouter.start()
        receiverTransport.pathTable.rememberIdentity(senderRouter.deliveryDestHash, senderId)

        val inbox = Channel<LxmfMessage>(1)
        val collectJob = launch(start = CoroutineStart.UNDISPATCHED) {
            receiverRouter.inboundMessages.collect { inbox.trySend(it) }
        }
        try {
            // Inject receiver announce directly with NO collector on senderTransport.announces.
            val ann = buildStampedDeliveryAnnounce(
                identity = receiverId,
                displayName = "Receiver",
                stampCostExact = 8.0,
                flags = listOf(0L),
                lrCost = 3.25,
                hops = 0,
                includeRatchet = false,
            )
            senderTransport.handleRawInbound(ann.pack(), senderIf.id)
            assertTrue(senderTransport.pathTable.hasPath(receiverRouter.deliveryDestHash))

            val res = senderRouter.sendMessage(
                destinationHash16 = receiverRouter.deliveryDestHash,
                content = "Hello with required LXMF stamp",
                allowPropagatedFallback = false,
            )
            assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_OPPORTUNISTIC, res.outcome)

            val received = withTimeout(3_000L) { inbox.receive() }
            assertNotNull(received.stamp)
            assertEquals(RnsConstants.LXMF_STAMP_LENGTH, received.stamp!!.size)
            assertTrue(received.signatureValid)
            assertTrue(RnsStamps.stampValid(received.stamp!!, 8.0, received.messageHash!!))
        } finally {
            collectJob.cancel()
            senderRouter.stop()
            receiverRouter.stop()
            senderTransport.shutdown()
            receiverTransport.shutdown()
        }
    }

    @Test
    fun decodeAnnounceAppDataSupportsLxmf132ListSupportedFunctionality() {
        fun packPeer(flags: Any): ByteArray = MinimalMsgPack.pack(
            listOf<Any?>("Peer".toByteArray(Charsets.UTF_8), 8L, flags, 8.0),
        )

        val listCompression = LxmaUriCodec.decodeAnnounceAppData(packPeer(listOf(0L)))
        assertTrue(listCompression.compressionSupported)
        assertEquals(8, listCompression.stampCost)
        assertEquals(8.0, listCompression.stampCostExact!!, 1e-6)

        assertFalse(LxmaUriCodec.decodeAnnounceAppData(packPeer(emptyList<Long>())).compressionSupported)
        assertFalse(LxmaUriCodec.decodeAnnounceAppData(packPeer(listOf(1L))).compressionSupported)
        assertTrue(LxmaUriCodec.decodeAnnounceAppData(packPeer(1L)).compressionSupported)
        assertTrue(LxmaUriCodec.decodeAnnounceAppData(packPeer(true)).compressionSupported)
        assertFalse(LxmaUriCodec.decodeAnnounceAppData(packPeer(false)).compressionSupported)
    }

    @Test
    fun hopScaledTimeoutsScaleDefaultValuesAndPreserveCustomTimeouts() {
        assertEquals(4_000L, LxmfOpportunisticSender.effectiveOpportunisticTimeoutMs(null, 4_000L))
        assertEquals(4_000L, LxmfOpportunisticSender.effectiveOpportunisticTimeoutMs(1, 4_000L))
        assertEquals(4_000L, LxmfOpportunisticSender.effectiveOpportunisticTimeoutMs(2, 4_000L))
        assertEquals(6_000L, LxmfOpportunisticSender.effectiveOpportunisticTimeoutMs(3, 4_000L))
        assertEquals(12_000L, LxmfOpportunisticSender.effectiveOpportunisticTimeoutMs(6, 4_000L))
        assertEquals(12_000L, LxmfOpportunisticSender.effectiveOpportunisticTimeoutMs(10, 4_000L))
        assertEquals(500L, LxmfOpportunisticSender.effectiveOpportunisticTimeoutMs(6, 500L))

        assertEquals(10_000L, LxmfOpportunisticSender.effectiveDirectLinkTimeoutMs(null, 10_000L))
        assertEquals(10_000L, LxmfOpportunisticSender.effectiveDirectLinkTimeoutMs(1, 10_000L))
        assertEquals(10_000L, LxmfOpportunisticSender.effectiveDirectLinkTimeoutMs(5, 10_000L))
        assertEquals(12_000L, LxmfOpportunisticSender.effectiveDirectLinkTimeoutMs(6, 10_000L))
        assertEquals(18_000L, LxmfOpportunisticSender.effectiveDirectLinkTimeoutMs(9, 10_000L))
        assertEquals(20_000L, LxmfOpportunisticSender.effectiveDirectLinkTimeoutMs(12, 10_000L))
        assertEquals(6_000L, LxmfOpportunisticSender.effectiveDirectLinkTimeoutMs(8, 6_000L))
    }
}
