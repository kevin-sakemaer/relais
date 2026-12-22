// SPDX-License-Identifier: CC-BY-NC-SA-4.0
// Copyright (c) 2026 Kevin Segaud - Relais non-commercial 1-to-1 video layer (separate from LXST).
package fr.sakemaer.relais.reticulum.lxst.video

import fr.sakemaer.relais.reticulum.rns.RnsLink
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/**
 * v1 [VideoMediaTransport] transmitting RFC 3550 RTP packets (VP8 RFC 7741 / H.264 RFC 6184)
 * and 12-byte RTCP-lite feedback over the active [RnsLink]'s `CONTEXT_CHANNEL (0x0E)`.
 */
class RnsLinkRtpVideoTransport(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) : VideoMediaTransport {

    override val kind: VideoTransportKind = VideoTransportKind.RNS_LINK_RTP

    override var onFrameReceived: ((EncodedVideoFrame) -> Unit)? = null
    override var onFeedbackReceived: ((VideoFeedbackReport) -> Unit)? = null
    override var onTxCongestionChanged: ((congested: Boolean, avgSendMs: Long) -> Unit)? = null
    var onLocalKeyframeNeeded: (() -> Unit)? = null
    var onLog: ((String) -> Unit)? = null

    private val running = AtomicBoolean(false)
    private val seqCounter = AtomicInteger(Random.nextInt(0, 65_536))
    private val ssrc = Random.nextInt()

    @Volatile private var activeLink: RnsLink? = null
    @Volatile private var activeCodec: VideoCodec = VideoCodec.VP8
    @Volatile private var maxRtpPayloadBytes: Int = 1_000
    @Volatile private var scheduler: PriorityCallTxScheduler? = null

    private val vp8Depacketizer = Vp8RtpPacketizer.Depacketizer()
    private val h264Depacketizer = H264RtpPacketizer.Depacketizer()

    private val rxLock = Any()
    private val txLock = Any()
    private var lastRxSeq = -1
    private var windowReceived = 0
    private var windowLost = 0
    private var windowStartMs = 0L
    private var lastPliSentMs = Long.MIN_VALUE / 2
    private var lastFeedbackSentMs = 0L
    @Volatile private var awaitingTxKeyframeAfterDrop = false
    private var awaitingTxKeyframeSinceMs = 0L
    private var lastTxDropKfMs = Long.MIN_VALUE / 2
    private var txDropCountSincePoll = 0
    private var txOversizedKeyframeSincePoll = false

    @Volatile var lastAudioTsMs: Long = 0L

    override fun start(
        link: RnsLink,
        codec: VideoCodec,
        maxPayloadBytes: Int,
        txScheduler: PriorityCallTxScheduler,
    ) {
        activeLink = link
        activeCodec = codec
        maxRtpPayloadBytes = maxPayloadBytes.coerceIn(300, 14_000)
        scheduler = txScheduler
        txScheduler.onCongestionChanged = { congested, avgMs ->
            onTxCongestionChanged?.invoke(congested, avgMs)
        }
        synchronized(rxLock) {
            vp8Depacketizer.reset()
            h264Depacketizer.reset()
            lastRxSeq = -1
            windowReceived = 0
            windowLost = 0
            windowStartMs = clockMs()
            lastPliSentMs = Long.MIN_VALUE / 2
            lastFeedbackSentMs = 0L
        }
        synchronized(txLock) {
            awaitingTxKeyframeAfterDrop = false
            awaitingTxKeyframeSinceMs = 0L
            lastTxDropKfMs = Long.MIN_VALUE / 2
            txDropCountSincePoll = 0
            txOversizedKeyframeSincePoll = false
        }
        running.set(true)
    }

    override fun sendFrame(frame: EncodedVideoFrame): Boolean {
        if (!running.get()) return false
        val sched = scheduler ?: return false
        val link = activeLink ?: return false
        if (link.state != RnsLink.State.ACTIVE || frame.data.isEmpty()) return false
        if (!frame.isKeyFrame && awaitingTxKeyframeAfterDrop) {
            val stalledWaitingKf = synchronized(txLock) {
                val stalled = awaitingTxKeyframeAfterDrop && clockMs() - awaitingTxKeyframeSinceMs >= KEYFRAME_RECOVERY_TIMEOUT_MS
                if (stalled) txDropCountSincePoll += 1
                stalled
            }
            if (stalledWaitingKf) requestLocalKeyframeDebounced()
            return false
        }

        val payloadLimit = (maxRtpPayloadBytes - RtpPacketCodec.HEADER_BYTES).coerceAtLeast(120)
        val fragments = when (frame.codec) {
            VideoCodec.VP8 -> Vp8RtpPacketizer.packetize(frame.data, payloadLimit)
                .map { it.marker to it.payload }
            VideoCodec.H264 -> H264RtpPacketizer.packetize(frame.data, payloadLimit)
                .map { it.marker to it.payload }
        }
        if (fragments.isEmpty()) return false

        if (!frame.isKeyFrame && !sched.canAcceptVideoPFrame(fragments.size)) {
            onTxFrameDropped(oversizedKeyframe = false, packetCount = fragments.size)
            return false
        }

        val rtpPackets = ArrayList<ByteArray>(fragments.size)
        for ((marker, payload) in fragments) {
            val seq = seqCounter.getAndIncrement() and 0xFFFF
            rtpPackets += RtpPacketCodec.encode(
                RtpPacketCodec.RtpPacket(
                    marker = marker,
                    payloadType = frame.codec.rtpPayloadType,
                    sequenceNumber = seq,
                    timestamp = frame.timestamp90kHz,
                    ssrc = ssrc,
                    payload = payload,
                ),
            )
        }
        val accepted = sched.enqueueVideoFrame(rtpPackets, isKeyFrame = frame.isKeyFrame)
        if (accepted && frame.isKeyFrame) {
            synchronized(txLock) {
                awaitingTxKeyframeAfterDrop = false
                awaitingTxKeyframeSinceMs = 0L
            }
        } else if (!accepted) {
            onTxFrameDropped(oversizedKeyframe = frame.isKeyFrame, packetCount = rtpPackets.size)
        }
        return accepted
    }

    fun consumeTxDropPressure(): Boolean = synchronized(txLock) {
        val pressured = txOversizedKeyframeSincePoll || txDropCountSincePoll >= 2
        txDropCountSincePoll = 0
        txOversizedKeyframeSincePoll = false
        pressured
    }

    override fun sendFeedback(feedback: VideoFeedbackReport): Boolean {
        if (!running.get()) return false
        val sched = scheduler ?: return false
        if (feedback.requestKeyFrame) {
            val now = clockMs()
            synchronized(rxLock) {
                if (now - lastPliSentMs < VideoProtocolConstants.PLI_DEBOUNCE_MS) return false
                lastPliSentMs = now
            }
        }
        return sched.enqueueVideoFeedback(
            VideoProtocolConstants.MSG_VIDEO_FEEDBACK,
            VideoControlCodec.encodeFeedback(feedback),
        )
    }

    private fun onTxFrameDropped(oversizedKeyframe: Boolean, packetCount: Int) {
        synchronized(txLock) {
            if (!awaitingTxKeyframeAfterDrop) awaitingTxKeyframeSinceMs = clockMs()
            awaitingTxKeyframeAfterDrop = true
            txDropCountSincePoll += 1
            if (oversizedKeyframe) txOversizedKeyframeSincePoll = true
        }
        onLog?.invoke("TX dropped ${if (oversizedKeyframe) "keyframe" else "P-frame"} ($packetCount RTP pkts)")
        requestLocalKeyframeDebounced()
    }

    private fun requestLocalKeyframeDebounced() {
        val now = clockMs()
        val shouldRequestKf = synchronized(txLock) {
            if (now - lastTxDropKfMs >= VideoProtocolConstants.PLI_DEBOUNCE_MS) {
                lastTxDropKfMs = now
                if (awaitingTxKeyframeAfterDrop) awaitingTxKeyframeSinceMs = now
                true
            } else false
        }
        if (shouldRequestKf) {
            onLocalKeyframeNeeded?.invoke()
        }
    }

    override fun onInboundChannelMessage(msg: RnsLink.ChannelMessage) {
        if (!running.get()) return
        when (msg.msgType) {
            VideoProtocolConstants.MSG_VIDEO_RTP -> handleInboundRtp(msg.payload)
            VideoProtocolConstants.MSG_VIDEO_FEEDBACK -> {
                VideoControlCodec.decodeFeedback(msg.payload)?.let { report ->
                    onFeedbackReceived?.invoke(report)
                }
            }
        }
    }

    private fun handleInboundRtp(rawRtp: ByteArray) {
        val pkt = RtpPacketCodec.decode(rawRtp) ?: return
        val codec = VideoCodec.fromPayloadType(pkt.payloadType) ?: return

        var shouldSendPli = false
        var periodicFeedback: VideoFeedbackReport? = null
        val now = clockMs()

        synchronized(rxLock) {
            if (lastRxSeq != -1) {
                if (RtpPacketCodec.isNewerSequence(pkt.sequenceNumber, lastRxSeq)) {
                    val delta = RtpPacketCodec.seqDelta(pkt.sequenceNumber, lastRxSeq)
                    windowReceived += 1
                    if (delta > 1) {
                        windowLost += (delta - 1)
                    }
                    lastRxSeq = pkt.sequenceNumber
                } else {
                    // Out-of-order / duplicate packet
                    return
                }
            } else {
                lastRxSeq = pkt.sequenceNumber
                windowReceived = 1
            }

            val result = when (codec) {
                VideoCodec.VP8 -> vp8Depacketizer.push(pkt).let { it.frame to it.requestKeyframe }
                VideoCodec.H264 -> h264Depacketizer.push(pkt).let { it.frame to it.requestKeyframe }
            }

            if (result.second && now - lastPliSentMs >= VideoProtocolConstants.PLI_DEBOUNCE_MS) {
                shouldSendPli = true
            }

            val elapsedWin = now - windowStartMs
            if (shouldSendPli || (elapsedWin >= VideoProtocolConstants.FEEDBACK_INTERVAL_MS && now - lastFeedbackSentMs >= VideoProtocolConstants.FEEDBACK_INTERVAL_MS)) {
                val total = (windowReceived + windowLost).coerceAtLeast(1)
                val lossPermille = ((windowLost * 1000L) / total).toInt().coerceIn(0, 1000)
                val rttMs = ((activeLink?.rttSeconds ?: 0.05) * 1000.0).toInt().coerceIn(0, 60_000)
                if (elapsedWin >= VideoProtocolConstants.FEEDBACK_INTERVAL_MS) {
                    windowReceived = 0
                    windowLost = 0
                    windowStartMs = now
                }
                lastFeedbackSentMs = now
                periodicFeedback = VideoFeedbackReport(
                    requestKeyFrame = shouldSendPli,
                    lossPermille = lossPermille,
                    receiverRttMs = rttMs,
                    suggestedBitrateKbps = 0,
                    lastAudioTsMs = lastAudioTsMs,
                )
            }

            val assembled = result.first
            if (assembled != null) {
                onFrameReceived?.invoke(assembled)
            }
        }

        periodicFeedback?.let { sendFeedback(it) }
    }

    override fun stop() {
        running.set(false)
        scheduler?.onCongestionChanged = null
        scheduler?.clearVideoQueue()
        scheduler = null
        activeLink = null
        synchronized(rxLock) {
            vp8Depacketizer.reset()
            h264Depacketizer.reset()
        }
        synchronized(txLock) {
            awaitingTxKeyframeAfterDrop = false
            awaitingTxKeyframeSinceMs = 0L
            txDropCountSincePoll = 0
            txOversizedKeyframeSincePoll = false
        }
    }

    companion object {
        private const val KEYFRAME_RECOVERY_TIMEOUT_MS = 1_500L

        fun computeMaxRtpPacketBytes(link: RnsLink): Int =
            (link.mdu - 6).coerceIn(320, 14_000)
    }
}
