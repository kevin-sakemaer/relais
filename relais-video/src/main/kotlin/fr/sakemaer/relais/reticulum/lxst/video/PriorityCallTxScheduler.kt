// SPDX-License-Identifier: CC-BY-NC-SA-4.0
// Copyright (c) 2026 Kevin Segaud - Relais non-commercial 1-to-1 video layer (separate from LXST).
package fr.sakemaer.relais.reticulum.lxst.video

import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Per-call priority TX scheduler on a single [RnsLink]:
 * - `audioQueue` (capacity 16, drop-oldest) is ALWAYS drained completely first.
 * - `feedbackQueue` (capacity 16, drop-oldest) delivers PLI/RTCP feedback ahead of video fragments.
 * - `videoFrameQueue` (frame-atomic) drops complete obsolete P-frames instead of slicing fragments
 *   off large H.264/VP8 keyframes, and clears queued P-frames when a fresh keyframe arrives.
 * - Tracks sliding-window send latency to report sustained link congestion.
 */
class PriorityCallTxScheduler(
    private val link: RnsLink,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    parentScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private sealed interface TxTask {
        data class Audio(val wireBytes: ByteArray) : TxTask
        data class VideoChannel(val msgType: Int, val payload: ByteArray) : TxTask
    }

    private data class QueuedVideoFrame(
        val isKeyFrame: Boolean,
        val packets: ArrayDeque<ByteArray>,
    )

    private val queueLock = Any()
    private val audioQueue = ArrayDeque<TxTask.Audio>(AUDIO_CAP)
    private val feedbackQueue = ArrayDeque<TxTask.VideoChannel>(FEEDBACK_CAP)
    private var activeVideoFrame: QueuedVideoFrame? = null
    private val videoFrameQueue = ArrayDeque<QueuedVideoFrame>(MAX_QUEUED_VIDEO_FRAMES)
    private var queuedVideoPackets = 0
    private val wakeSignal = Channel<Unit>(Channel.CONFLATED)
    private val stopped = AtomicBoolean(false)

    private var lastWindowSendMsSum = 0L
    private var lastWindowSendCount = 0
    private var lastWindowEvaluatedMs = clockMs()
    private var congestedState = false

    @Volatile
    var onCongestionChanged: ((congested: Boolean, avgSendMs: Long) -> Unit)? = null

    private val workerJob: Job = parentScope.launch {
        while (isActive && !stopped.get() && link.state == RnsLink.State.ACTIVE) {
            val task = nextTask()
            if (task == null) {
                wakeSignal.receiveCatching()
                continue
            }
            val started = clockMs()
            runCatching {
                when (task) {
                    is TxTask.Audio -> link.sendEncrypted(RnsConstants.CONTEXT_NONE, task.wireBytes)
                    is TxTask.VideoChannel -> link.sendChannelMessage(task.msgType, task.payload)
                }
            }
            val elapsed = (clockMs() - started).coerceAtLeast(0L)
            recordSendLatency(elapsed)
        }
    }

    fun enqueueAudio(wirePacketBytes: ByteArray): Boolean {
        if (stopped.get() || link.state != RnsLink.State.ACTIVE) return false
        synchronized(queueLock) {
            if (audioQueue.size >= AUDIO_CAP) audioQueue.removeFirst()
            audioQueue.addLast(TxTask.Audio(wirePacketBytes))
        }
        wakeSignal.trySend(Unit)
        return true
    }

    fun enqueueVideoFeedback(msgType: Int, payload: ByteArray): Boolean {
        if (stopped.get() || link.state != RnsLink.State.ACTIVE) return false
        synchronized(queueLock) {
            if (feedbackQueue.size >= FEEDBACK_CAP) feedbackQueue.removeFirst()
            feedbackQueue.addLast(TxTask.VideoChannel(msgType, payload))
        }
        wakeSignal.trySend(Unit)
        return true
    }

    fun canAcceptVideoPFrame(packetCount: Int): Boolean {
        if (stopped.get() || link.state != RnsLink.State.ACTIVE || packetCount <= 0) return false
        return synchronized(queueLock) {
            videoFrameQueue.size < MAX_QUEUED_VIDEO_FRAMES &&
                pFrameBacklogPacketsLocked() + packetCount <= MAX_QUEUED_VIDEO_PACKETS
        }
    }

    fun enqueueVideoFrame(packets: List<ByteArray>, isKeyFrame: Boolean): Boolean {
        if (stopped.get() || link.state != RnsLink.State.ACTIVE || packets.isEmpty()) return false
        val accepted = synchronized(queueLock) {
            if (isKeyFrame) {
                if (packets.size > MAX_KEYFRAME_PACKETS) return@synchronized false
                // Drop stale unsent frames and any interrupted non-keyframe so the IDR starts cleanly.
                videoFrameQueue.clear()
                val cur = activeVideoFrame
                if (cur != null && !cur.isKeyFrame) {
                    activeVideoFrame = null
                }
                queuedVideoPackets = (activeVideoFrame?.packets?.size ?: 0) + packets.size
                videoFrameQueue.addLast(QueuedVideoFrame(isKeyFrame = true, packets = ArrayDeque(packets)))
                true
            } else {
                if (videoFrameQueue.size >= MAX_QUEUED_VIDEO_FRAMES ||
                    pFrameBacklogPacketsLocked() + packets.size > MAX_QUEUED_VIDEO_PACKETS
                ) {
                    return@synchronized false
                }
                videoFrameQueue.addLast(QueuedVideoFrame(isKeyFrame = false, packets = ArrayDeque(packets)))
                queuedVideoPackets += packets.size
                true
            }
        }
        if (accepted) wakeSignal.trySend(Unit)
        return accepted
    }

    private fun pFrameBacklogPacketsLocked(): Int {
        var queued = activeVideoFrame?.takeIf { !it.isKeyFrame }?.packets?.size ?: 0
        for (f in videoFrameQueue) {
            if (!f.isKeyFrame) queued += f.packets.size
        }
        return queued
    }

    fun enqueueVideoChannel(msgType: Int, payload: ByteArray): Boolean =
        if (msgType == VideoProtocolConstants.MSG_VIDEO_FEEDBACK) {
            enqueueVideoFeedback(msgType, payload)
        } else {
            enqueueVideoFrame(listOf(payload), isKeyFrame = false)
        }

    fun clearVideoQueue() {
        synchronized(queueLock) {
            activeVideoFrame = null
            videoFrameQueue.clear()
            queuedVideoPackets = 0
        }
    }

    fun stop() {
        if (!stopped.compareAndSet(false, true)) return
        synchronized(queueLock) {
            audioQueue.clear()
            feedbackQueue.clear()
            activeVideoFrame = null
            videoFrameQueue.clear()
            queuedVideoPackets = 0
        }
        wakeSignal.close()
        workerJob.cancel()
    }

    private fun nextTask(): TxTask? = synchronized(queueLock) {
        if (audioQueue.isNotEmpty()) return@synchronized audioQueue.removeFirst()
        if (feedbackQueue.isNotEmpty()) return@synchronized feedbackQueue.removeFirst()
        var current = activeVideoFrame
        while (current == null || current.packets.isEmpty()) {
            current = if (videoFrameQueue.isNotEmpty()) videoFrameQueue.removeFirst() else null
            activeVideoFrame = current
            if (current == null) return@synchronized null
        }
        val nextPkt = current.packets.removeFirst()
        queuedVideoPackets = (queuedVideoPackets - 1).coerceAtLeast(0)
        if (current.packets.isEmpty()) {
            activeVideoFrame = null
        }
        TxTask.VideoChannel(VideoProtocolConstants.MSG_VIDEO_RTP, nextPkt)
    }

    private fun recordSendLatency(elapsedMs: Long) {
        lastWindowSendMsSum += elapsedMs
        lastWindowSendCount += 1
        val now = clockMs()
        if (now - lastWindowEvaluatedMs >= WINDOW_MS && lastWindowSendCount > 0) {
            val avg = lastWindowSendMsSum / lastWindowSendCount
            val nowCongested = avg >= CONGESTION_THRESHOLD_MS
            lastWindowSendMsSum = 0L
            lastWindowSendCount = 0
            lastWindowEvaluatedMs = now
            if (nowCongested != congestedState) {
                congestedState = nowCongested
                onCongestionChanged?.invoke(nowCongested, avg)
            }
        }
    }

    companion object {
        private const val AUDIO_CAP = 16
        private const val FEEDBACK_CAP = 16
        private const val MAX_QUEUED_VIDEO_FRAMES = 4
        private const val MAX_QUEUED_VIDEO_PACKETS = 256
        private const val MAX_KEYFRAME_PACKETS = 1_024
        private const val WINDOW_MS = 1_000L
        private const val CONGESTION_THRESHOLD_MS = 180L
    }
}
