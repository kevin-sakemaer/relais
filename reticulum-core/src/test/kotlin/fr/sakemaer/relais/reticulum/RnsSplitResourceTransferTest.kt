package fr.sakemaer.relais.reticulum

import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsResourceConstants
import fr.sakemaer.relais.reticulum.rns.RnsResourceReceiver
import fr.sakemaer.relais.reticulum.rns.RnsResourceSender
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

class RnsSplitResourceTransferTest {

    private class InMemoryCableInterface(override val id: String) : RnsInterface {
        override val name: String = id
        override val kind: RnsInterface.Kind = RnsInterface.Kind.IN_MEMORY
        override val bitrateBps: Long = 1_000_000L
        private val online = AtomicBoolean(true)
        override val isOnline: Boolean get() = online.get()
        override var txBytes: Long = 0L
        override var rxBytes: Long = 0L
        private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
        override val incomingFrames: Flow<ByteArray> = _incoming.asSharedFlow()
        lateinit var peer: InMemoryCableInterface

        override suspend fun start() = Unit
        override suspend fun stop() { online.set(false) }
        override suspend fun sendFrame(frame: ByteArray): Boolean {
            txBytes += frame.size
            peer.rxBytes += frame.size
            return peer._incoming.tryEmit(frame.copyOf())
        }
    }

    @Test
    fun splitResourceSenderReassemblesMultiSegmentPayloadOverRnsLink() = runBlocking {
        val a = InMemoryCableInterface("cable_a")
        val b = InMemoryCableInterface("cable_b")
        a.peer = b
        b.peer = a

        val tA = RnsTransport()
        val tB = RnsTransport()
        tA.registerInterface(a)
        tB.registerInterface(b)

        val idB = RnsIdentity.generate()
        val destB = RnsDestination.destinationHash(idB, "lxmf", "delivery")
        val received = CompletableDeferred<ByteArray>()

        tB.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = destB,
                identity = idB,
                onData = {},
                onLinkRequest = { reqPkt, ifaceId ->
                    val inboundLink = RnsLink.acceptInbound(tB, reqPkt, idB, ifaceId)
                    val receiver = RnsResourceReceiver(inboundLink) { _, data ->
                        received.complete(data)
                    }
                    inboundLink.onResourcePacket = { ctx, plain -> receiver.handlePacket(ctx, plain) }
                },
            ),
        )

        val waitAnn = async(start = CoroutineStart.UNDISPATCHED) { tA.announces.first() }
        tB.sendPacket(RnsDestination.buildAnnouncePacket(idB, "lxmf", "delivery"))
        withTimeout(3_000L) { waitAnn.await() }

        val link = RnsLink.createOutbound(tA, destB, idB)
        assertTrue(link.establish(timeoutMs = 5_000L))

        val payload = ByteArray(2_500) { ((it * 31 + 7) % 251).toByte() }
        val ok = RnsResourceSender.sendAll(
            link = link,
            payload = payload,
            partSize = 350,
            maxSegmentBytes = 900,
            timeoutMs = 10_000L,
        )
        assertTrue(ok)
        assertArrayEquals(payload, withTimeout(5_000L) { received.await() })

        link.close()
        tA.shutdown()
        tB.shutdown()
    }

    @Test
    fun computeTransferTimeoutAndConstantsMatchLargeApkNeeds() {
        assertEquals(60_000L, RnsResourceSender.computeTransferTimeoutMs(1024))
        assertEquals(900_000L, RnsResourceSender.computeTransferTimeoutMs(50 * 1024 * 1024))
        assertTrue(RnsResourceConstants.MAX_SPLIT_TOTAL_BYTES >= 64 * 1024 * 1024)
    }

    @Test
    fun splitResourceSenderReportsMonotonicProgressFromZeroToOne() = runBlocking {
        val a = InMemoryCableInterface("prog_a")
        val b = InMemoryCableInterface("prog_b")
        a.peer = b
        b.peer = a

        val tA = RnsTransport()
        val tB = RnsTransport()
        tA.registerInterface(a)
        tB.registerInterface(b)

        val idB = RnsIdentity.generate()
        val destB = RnsDestination.destinationHash(idB, "lxmf", "delivery")
        val received = CompletableDeferred<ByteArray>()
        tB.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = destB,
                identity = idB,
                onData = {},
                onLinkRequest = { reqPkt, ifaceId ->
                    val inboundLink = RnsLink.acceptInbound(tB, reqPkt, idB, ifaceId)
                    val receiver = RnsResourceReceiver(inboundLink) { _, data ->
                        received.complete(data)
                    }
                    inboundLink.onResourcePacket = { ctx, plain -> receiver.handlePacket(ctx, plain) }
                },
            ),
        )

        val waitAnn = async(start = CoroutineStart.UNDISPATCHED) { tA.announces.first() }
        tB.sendPacket(RnsDestination.buildAnnouncePacket(idB, "lxmf", "delivery"))
        withTimeout(3_000L) { waitAnn.await() }

        val link = RnsLink.createOutbound(tA, destB, idB)
        assertTrue(link.establish(timeoutMs = 5_000L))

        val singleUpdates = ArrayList<Float>()
        val singlePayload = ByteArray(1_200) { (it * 7).toByte() }
        assertTrue(
            RnsResourceSender.sendAll(
                link = link,
                payload = singlePayload,
                partSize = 150,
                maxSegmentBytes = 2_000,
                timeoutMs = 10_000L,
                onProgress = { synchronized(singleUpdates) { singleUpdates.add(it) } },
            ),
        )
        assertArrayEquals(singlePayload, withTimeout(5_000L) { received.await() })
        assertTrue("Single-segment progress must emit 0f -> 1f", singleUpdates.first() == 0f && singleUpdates.last() == 1f)
        for (i in 1 until singleUpdates.size) {
            assertTrue("Non-monotonic single-segment progress: $singleUpdates", singleUpdates[i] >= singleUpdates[i - 1])
        }

        val multiUpdates = ArrayList<Float>()
        val multiPayload = ByteArray(3_200) { (it * 13).toByte() }
        assertTrue(
            RnsResourceSender.sendAll(
                link = link,
                payload = multiPayload,
                partSize = 150,
                maxSegmentBytes = 900,
                timeoutMs = 10_000L,
                onProgress = { synchronized(multiUpdates) { multiUpdates.add(it) } },
            ),
        )
        assertEquals(0f, multiUpdates.first())
        assertEquals(1f, multiUpdates.last())
        assertTrue("Expected intermediate progress updates, got $multiUpdates", multiUpdates.any { it > 0.05f && it < 0.99f })

        link.close()
        tA.shutdown()
        tB.shutdown()
    }

    @Test
    fun computeNextWindowScalesUpToWindowFastOnFastLinksAndHalvesOnTimeout() {
        var win = RnsResourceConstants.RECEIVER_WINDOW
        assertEquals(24, RnsResourceConstants.computeNextWindow(win, rttSeconds = 0.05, hadTimeout = false))
        win = RnsResourceConstants.computeNextWindow(70, rttSeconds = 0.2, hadTimeout = false)
        assertEquals(RnsResourceConstants.WINDOW_FAST, win)

        // Medium RTT (<1.5s) ramps by +4
        assertEquals(20, RnsResourceConstants.computeNextWindow(16, rttSeconds = 1.0, hadTimeout = false))

        // Slow RTT (>1.5s) caps at WINDOW_SLOW_MAX (10)
        assertEquals(RnsResourceConstants.WINDOW_SLOW_MAX, RnsResourceConstants.computeNextWindow(16, rttSeconds = 3.0, hadTimeout = false))

        // Timeout halves window and respects WINDOW_MIN
        assertEquals(37, RnsResourceConstants.computeNextWindow(75, rttSeconds = 0.2, hadTimeout = true))
        assertEquals(RnsResourceConstants.WINDOW_MIN, RnsResourceConstants.computeNextWindow(5, rttSeconds = 0.2, hadTimeout = true))
    }

    @Test
    fun adaptiveReceiverWindowTransfersLargeMultiHmuPayloadCleanly() = runBlocking {
        val a = InMemoryCableInterface("adapt_a")
        val b = InMemoryCableInterface("adapt_b")
        a.peer = b
        b.peer = a

        val tA = RnsTransport()
        val tB = RnsTransport()
        tA.registerInterface(a)
        tB.registerInterface(b)

        val idB = RnsIdentity.generate()
        val destB = RnsDestination.destinationHash(idB, "lxmf", "delivery")
        val received = CompletableDeferred<ByteArray>()
        tB.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = destB,
                identity = idB,
                onData = {},
                onLinkRequest = { reqPkt, ifaceId ->
                    val inboundLink = RnsLink.acceptInbound(tB, reqPkt, idB, ifaceId)
                    val receiver = RnsResourceReceiver(inboundLink) { _, data ->
                        received.complete(data)
                    }
                    inboundLink.onResourcePacket = { ctx, plain -> receiver.handlePacket(ctx, plain) }
                },
            ),
        )

        val waitAnn = async(start = CoroutineStart.UNDISPATCHED) { tA.announces.first() }
        tB.sendPacket(RnsDestination.buildAnnouncePacket(idB, "lxmf", "delivery"))
        withTimeout(3_000L) { waitAnn.await() }

        val link = RnsLink.createOutbound(tA, destB, idB)
        assertTrue(link.establish(timeoutMs = 5_000L))

        // ~80 KB (> 170 parts at SDU=464) -> exercises multiple HMU fetches & adaptive window scaling up to 75
        val largePayload = ByteArray(80_000) { ((it * 19 + 5) % 251).toByte() }
        assertTrue(
            RnsResourceSender.sendAll(
                link = link,
                payload = largePayload,
                timeoutMs = 20_000L,
            ),
        )
        assertArrayEquals(largePayload, withTimeout(5_000L) { received.await() })

        link.close()
        tA.shutdown()
        tB.shutdown()
    }

    @Test
    fun sendAllProgressRemainsStrictlyMonotonicAcrossRepeatedFastTransfers() = runBlocking {
        val a = InMemoryCableInterface("mono_a")
        val b = InMemoryCableInterface("mono_b")
        a.peer = b
        b.peer = a

        val tA = RnsTransport()
        val tB = RnsTransport()
        tA.registerInterface(a)
        tB.registerInterface(b)

        val idB = RnsIdentity.generate()
        val destB = RnsDestination.destinationHash(idB, "lxmf", "delivery")
        val deliveries = Channel<ByteArray>(Channel.UNLIMITED)
        tB.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = destB,
                identity = idB,
                onData = {},
                onLinkRequest = { reqPkt, ifaceId ->
                    val inboundLink = RnsLink.acceptInbound(tB, reqPkt, idB, ifaceId)
                    val receiver = RnsResourceReceiver(inboundLink) { _, data ->
                        deliveries.trySend(data)
                    }
                    inboundLink.onResourcePacket = { ctx, plain -> receiver.handlePacket(ctx, plain) }
                },
            ),
        )

        val waitAnn = async(start = CoroutineStart.UNDISPATCHED) { tA.announces.first() }
        tB.sendPacket(RnsDestination.buildAnnouncePacket(idB, "lxmf", "delivery"))
        withTimeout(3_000L) { waitAnn.await() }

        val link = RnsLink.createOutbound(tA, destB, idB)
        assertTrue(link.establish(timeoutMs = 5_000L))

        try {
            repeat(6) { round ->
                val updates = ArrayList<Float>()
                val payload = ByteArray(1_400 + round * 450) { ((it * 11 + round) % 251).toByte() }
                assertTrue(
                    RnsResourceSender.sendAll(
                        link = link,
                        payload = payload,
                        partSize = 150,
                        maxSegmentBytes = 900,
                        timeoutMs = 10_000L,
                        onProgress = { synchronized(updates) { updates.add(it) } },
                    ),
                )
                assertArrayEquals(payload, withTimeout(5_000L) { deliveries.receive() })
                assertTrue("Expected >= 2 progress updates on round $round, got $updates", updates.size >= 2)
                assertEquals("First progress must be 0f on round $round: $updates", 0f, updates.first())
                assertEquals("Last progress must be 1f on round $round: $updates", 1f, updates.last())
                for (i in 1 until updates.size) {
                    assertTrue("Progress regressed on round $round: $updates", updates[i] >= updates[i - 1])
                }
            }
        } finally {
            link.close()
            tA.shutdown()
            tB.shutdown()
        }
    }
}
