package fr.sakemaer.relais.reticulum.lxst.video

import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class VideoFreezeRecoveryTest {

    private class PipeIface(
        override val id: String,
        private val sendDelayMs: Long = 0L,
    ) : RnsInterface {
        override val name: String = id
        override val kind: RnsInterface.Kind = RnsInterface.Kind.IN_MEMORY
        override val bitrateBps: Long = 10_000_000L
        override var isOnline: Boolean = true
        override var txBytes: Long = 0L
        override var rxBytes: Long = 0L
        private val flow = MutableSharedFlow<ByteArray>(extraBufferCapacity = 1024)
        override val incomingFrames: Flow<ByteArray> = flow
        var peer: PipeIface? = null

        override suspend fun start() {}
        override suspend fun stop() { isOnline = false }
        override suspend fun sendFrame(frame: ByteArray): Boolean {
            if (!isOnline) return false
            if (sendDelayMs > 0L) delay(sendDelayMs)
            txBytes += frame.size
            peer?.let {
                it.rxBytes += frame.size
                it.flow.emit(frame.copyOf())
            }
            return true
        }
    }

    private suspend fun setupActiveLinkPair(
        scope: CoroutineScope,
        sendDelayMs: Long = 0L,
    ): Pair<RnsLink, RnsLink> {
        val pipeA = PipeIface("pA", sendDelayMs)
        val pipeB = PipeIface("pB", sendDelayMs)
        pipeA.peer = pipeB
        pipeB.peer = pipeA
        val idA = RnsIdentity.generate()
        val idB = RnsIdentity.generate()
        val tA = RnsTransport(scope = scope).apply { registerInterface(pipeA) }
        val tB = RnsTransport(scope = scope).apply { registerInterface(pipeB) }
        var inboundLink: RnsLink? = null
        val destHash = ByteArray(16) { 0x42 }
        tB.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = destHash,
                identity = idB,
                onData = {},
                onLinkRequest = { req, iface ->
                    RnsLink.acceptInbound(tB, req, idB, iface) { l -> inboundLink = l }
                },
            ),
        )
        val outLink = RnsLink.createOutbound(tA, destHash, idB)
        assertTrue(outLink.establish(5_000L))
        var waited = 0
        while (inboundLink == null || inboundLink!!.state != RnsLink.State.ACTIVE) {
            delay(20)
            waited += 20
            check(waited < 4_000)
        }
        return outLink to inboundLink!!
    }

    @Test
    fun large120FragmentH264KeyframeTransmitsWithoutSlicingAndFlushesStalePFrames() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val (linkA, linkB) = setupActiveLinkPair(scope)

        val rxTransport = RnsLinkRtpVideoTransport()
        val txTransport = RnsLinkRtpVideoTransport()
        val rxFrames = CopyOnWriteArrayList<EncodedVideoFrame>()
        rxTransport.onFrameReceived = { rxFrames += it }

        val schedA = PriorityCallTxScheduler(linkA, parentScope = scope)
        val schedB = PriorityCallTxScheduler(linkB, parentScope = scope)
        linkB.onChannelMessage = { msg -> rxTransport.onInboundChannelMessage(msg) }
        txTransport.start(linkA, VideoCodec.H264, 480, schedA)
        rxTransport.start(linkB, VideoCodec.H264, 480, schedB)

        val sc = byteArrayOf(0, 0, 0, 1)
        val sps = byteArrayOf(0x67, 0x42, 0x00, 0x1E, 0x99.toByte())
        val pps = byteArrayOf(0x68, 0xCE.toByte(), 0x3C, 0x80.toByte())
        val hugeIdrNal = ByteArray(54_000) { i -> if (i == 0) 0x65 else ((i % 97) + 1).toByte() }
        val bigKeyframe = sc + sps + sc + pps + sc + hugeIdrNal
        val fragmentCount = H264RtpPacketizer.packetize(bigKeyframe, 480 - RtpPacketCodec.HEADER_BYTES).size
        assertTrue("Expected >110 fragments (> old 96 cap), got $fragmentCount", fragmentCount > 110)

        val smallPFrame = sc + ByteArray(600) { i -> if (i == 0) 0x41 else 0x12 }
        txTransport.sendFrame(EncodedVideoFrame(VideoCodec.H264, smallPFrame, 3_000L, isKeyFrame = false))
        assertTrue(txTransport.sendFrame(EncodedVideoFrame(VideoCodec.H264, bigKeyframe, 6_000L, isKeyFrame = true)))

        var waited = 0
        while (waited < 4_000 && rxFrames.none { it.isKeyFrame }) {
            delay(30)
            waited += 30
        }
        val receivedKey = rxFrames.firstOrNull { it.isKeyFrame }
        assertTrue("Huge H.264 IDR keyframe must arrive intact", receivedKey != null)
        assertTrue(H264RtpPacketizer.hasParamSets(receivedKey!!.data))
        assertTrue(receivedKey.data.size >= hugeIdrNal.size)

        txTransport.stop()
        rxTransport.stop()
        schedA.stop()
        schedB.stop()
        scope.cancel()
    }

    @Test
    fun pliFeedbackIsDebouncedAndPrioritizedAheadOfQueuedVideoPackets() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val (linkA, linkB) = setupActiveLinkPair(scope, sendDelayMs = 4L)
        var nowMs = 1_000L
        val rxTransport = RnsLinkRtpVideoTransport(clockMs = { nowMs })
        val txTransport = RnsLinkRtpVideoTransport(clockMs = { nowMs })

        val rxFeedbackCount = AtomicInteger(0)
        val rxOrder = CopyOnWriteArrayList<Int>()
        linkB.onChannelMessage = { msg ->
            rxOrder += msg.msgType
            rxTransport.onInboundChannelMessage(msg)
        }
        rxTransport.onFeedbackReceived = { report ->
            if (report.requestKeyFrame) rxFeedbackCount.incrementAndGet()
        }

        val schedA = PriorityCallTxScheduler(linkA, clockMs = { nowMs }, parentScope = scope)
        val schedB = PriorityCallTxScheduler(linkB, clockMs = { nowMs }, parentScope = scope)
        txTransport.start(linkA, VideoCodec.H264, 500, schedA)
        rxTransport.start(linkB, VideoCodec.H264, 500, schedB)

        val sc = byteArrayOf(0, 0, 0, 1)
        val bigP = sc + ByteArray(15_000) { i -> if (i == 0) 0x41 else 0x22 }
        assertTrue(txTransport.sendFrame(EncodedVideoFrame(VideoCodec.H264, bigP, 9_000L, isKeyFrame = false)))

        // Burst 20 PLI calls inside debounce window -> only 1 transmitted, and ahead of remaining video packets!
        repeat(20) {
            txTransport.sendFeedback(VideoFeedbackReport(requestKeyFrame = true, lossPermille = 0, receiverRttMs = 20, suggestedBitrateKbps = 800, lastAudioTsMs = 0L))
        }
        delay(250)
        assertEquals(1, rxFeedbackCount.get())
        val firstFeedbackIdx = rxOrder.indexOf(VideoProtocolConstants.MSG_VIDEO_FEEDBACK)
        val lastVideoIdx = rxOrder.lastIndexOf(VideoProtocolConstants.MSG_VIDEO_RTP)
        assertTrue("Feedback must preempt remaining video queue ($firstFeedbackIdx < $lastVideoIdx)", firstFeedbackIdx in 0 until lastVideoIdx)

        // Advance past debounce window -> second PLI goes through
        nowMs += VideoProtocolConstants.PLI_DEBOUNCE_MS + 50L
        assertTrue(txTransport.sendFeedback(VideoFeedbackReport(requestKeyFrame = true, lossPermille = 0, receiverRttMs = 20, suggestedBitrateKbps = 800, lastAudioTsMs = 0L)))
        delay(120)
        assertEquals(2, rxFeedbackCount.get())

        txTransport.stop()
        rxTransport.stop()
        schedA.stop()
        schedB.stop()
        scope.cancel()
    }

    @Test
    fun txBackpressureDropsWholePFramesSuppressesDependentPFramesAndRecoversOnKeyframe() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val (linkA, linkB) = setupActiveLinkPair(scope, sendDelayMs = 80L)
        var nowMs = 5_000L
        val txTransport = RnsLinkRtpVideoTransport(clockMs = { nowMs })
        val keyframeRequests = AtomicInteger(0)
        txTransport.onLocalKeyframeNeeded = { keyframeRequests.incrementAndGet() }

        val schedA = PriorityCallTxScheduler(linkA, clockMs = { nowMs }, parentScope = scope)
        txTransport.start(linkA, VideoCodec.H264, 480, schedA)

        // Fill pipeline (1 active frame + MAX_QUEUED_VIDEO_FRAMES = 4) -> 6th P-frame fails atomically and requests 1 keyframe
        val sc = byteArrayOf(0, 0, 0, 1)
        val sps = byteArrayOf(0x67, 0x42, 0x00, 0x1E)
        val pps = byteArrayOf(0x68, 0xCE.toByte(), 0x3C, 0x80.toByte())
        val pFrame = sc + ByteArray(600) { i -> if (i == 0) 0x41 else 0x10 }
        val keyFrame = sc + sps + sc + pps + sc + ByteArray(800) { i -> if (i == 0) 0x65 else 0x20 }

        var droppedAt = -1
        for (idx in 0 until 6) {
            val ok = txTransport.sendFrame(EncodedVideoFrame(VideoCodec.H264, pFrame, (idx + 1) * 3_000L, isKeyFrame = false))
            if (!ok) {
                droppedAt = idx
                break
            }
        }
        assertTrue("Expected TX queue backpressure drop within 6 back-to-back P-frames", droppedAt >= 4)
        assertEquals(1, keyframeRequests.get())

        // Subsequent P-frame while awaiting keyframe recovery must also stay suppressed
        assertFalse(txTransport.sendFrame(EncodedVideoFrame(VideoCodec.H264, pFrame, 18_000L, isKeyFrame = false)))

        // Keyframe must clear backlog, be accepted, and clear suppression flag
        assertTrue(txTransport.sendFrame(EncodedVideoFrame(VideoCodec.H264, keyFrame, 21_000L, isKeyFrame = true)))
        assertTrue(txTransport.sendFrame(EncodedVideoFrame(VideoCodec.H264, pFrame, 24_000L, isKeyFrame = false)))

        assertEquals(RnsConstants.CONTEXT_CHANNEL, RnsConstants.CONTEXT_CHANNEL)
        txTransport.stop()
        schedA.stop()
        scope.cancel()
    }

    @Test
    fun oversized400FragmentKeyframeAndFollowingPFrameTransmitWithoutDeadlock() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val (linkA, linkB) = setupActiveLinkPair(scope)

        val rxTransport = RnsLinkRtpVideoTransport()
        val txTransport = RnsLinkRtpVideoTransport()
        val rxFrames = CopyOnWriteArrayList<EncodedVideoFrame>()
        rxTransport.onFrameReceived = { rxFrames += it }

        val schedA = PriorityCallTxScheduler(linkA, parentScope = scope)
        val schedB = PriorityCallTxScheduler(linkB, parentScope = scope)
        linkB.onChannelMessage = { msg -> rxTransport.onInboundChannelMessage(msg) }
        txTransport.start(linkA, VideoCodec.H264, 440, schedA)
        rxTransport.start(linkB, VideoCodec.H264, 440, schedB)

        val sc = byteArrayOf(0, 0, 0, 1)
        val sps = byteArrayOf(0x67, 0x42, 0x00, 0x1E, 0x99.toByte())
        val pps = byteArrayOf(0x68, 0xCE.toByte(), 0x3C, 0x80.toByte())
        val massiveIdr = ByteArray(165_000) { i -> if (i == 0) 0x65 else ((i % 97) + 1).toByte() }
        val bigKey = sc + sps + sc + pps + sc + massiveIdr
        val fragCount = H264RtpPacketizer.packetize(bigKey, 440 - RtpPacketCodec.HEADER_BYTES).size
        assertTrue("Expected >360 fragments (> old 320 cap), got $fragCount", fragCount > 360)

        assertTrue(txTransport.sendFrame(EncodedVideoFrame(VideoCodec.H264, bigKey, 3_000L, isKeyFrame = true)))
        val smallP = sc + ByteArray(600) { i -> if (i == 0) 0x41 else 0x15 }
        assertTrue("P-frame after in-flight keyframe must not deadlock", txTransport.sendFrame(EncodedVideoFrame(VideoCodec.H264, smallP, 6_000L, isKeyFrame = false)))

        var waited = 0
        while (waited < 6_000 && rxFrames.size < 2) {
            delay(40)
            waited += 40
        }
        assertTrue("Massive keyframe + following P-frame must both be decoded", rxFrames.size >= 2)
        assertTrue(rxFrames.first().isKeyFrame)
        assertTrue(H264RtpPacketizer.hasParamSets(rxFrames.first().data))

        txTransport.stop()
        rxTransport.stop()
        schedA.stop()
        schedB.stop()
        scope.cancel()
    }

    @Test
    fun txDropPressureAndKeyframeRecoveryTimeoutSelfHeal() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val (linkA, _) = setupActiveLinkPair(scope, sendDelayMs = 80L)
        var nowMs = 10_000L
        val txTransport = RnsLinkRtpVideoTransport(clockMs = { nowMs })
        val keyframeRequests = AtomicInteger(0)
        txTransport.onLocalKeyframeNeeded = { keyframeRequests.incrementAndGet() }

        val schedA = PriorityCallTxScheduler(linkA, clockMs = { nowMs }, parentScope = scope)
        txTransport.start(linkA, VideoCodec.H264, 480, schedA)

        val sc = byteArrayOf(0, 0, 0, 1)
        val pFrame = sc + ByteArray(600) { i -> if (i == 0) 0x41 else 0x10 }
        repeat(6) { idx ->
            txTransport.sendFrame(EncodedVideoFrame(VideoCodec.H264, pFrame, (idx + 1) * 3_000L, isKeyFrame = false))
        }
        assertEquals(1, keyframeRequests.get())
        assertFalse("Single drop alone should not trigger sustained TX drop pressure yet", txTransport.consumeTxDropPressure())

        // Waiting > 1.5s without receiving an IDR keyframe re-requests keyframes and, when repeated in a window, flags TX drop pressure for ABR.
        nowMs += 1_550L
        assertFalse(txTransport.sendFrame(EncodedVideoFrame(VideoCodec.H264, pFrame, 24_000L, isKeyFrame = false)))
        assertEquals(2, keyframeRequests.get())
        nowMs += 1_550L
        assertFalse(txTransport.sendFrame(EncodedVideoFrame(VideoCodec.H264, pFrame, 27_000L, isKeyFrame = false)))
        assertEquals(3, keyframeRequests.get())
        assertTrue(txTransport.consumeTxDropPressure())
        assertFalse(txTransport.consumeTxDropPressure())

        txTransport.stop()
        schedA.stop()
        scope.cancel()
    }
}
