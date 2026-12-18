package fr.sakemaer.relais.reticulum.video

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import android.view.Surface
import fr.sakemaer.relais.reticulum.lxst.video.EncodedVideoFrame
import fr.sakemaer.relais.reticulum.lxst.video.H264RtpPacketizer
import fr.sakemaer.relais.reticulum.lxst.video.VideoCodec
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hardware/platform [MediaCodec] video decoder rendering decoded frames directly
 * onto a remote Android [Surface] with zero CPU pixel copy, stall watchdog,
 * H.264 `csd-0`/`csd-1` reconfiguration, and software-decoder fallback.
 */
class AndroidVideoDecoderSurface(
    private val onRequestKeyframe: () -> Unit = {},
    private val onVideoSizeChanged: (width: Int, height: Int) -> Unit = { _, _ -> },
) {
    private val running = AtomicBoolean(false)
    private val lock = Any()
    private val queueLock = Any()
    private val frameQueue = ArrayBlockingQueue<EncodedVideoFrame>(QUEUE_CAPACITY)

    @Volatile private var renderSurface: Surface? = null
    @Volatile private var configuredCodec: VideoCodec? = null
    @Volatile private var decoder: MediaCodec? = null
    @Volatile private var awaitingKeyframe = true
    @Volatile private var activeH264Params: H264RtpPacketizer.ParamSets? = null
    @Volatile private var preferSoftwareDecoder = false
    @Volatile private var lastRxFrameMs = 0L
    @Volatile private var surfaceAttachedAtMs = 0L
    @Volatile private var lastRenderedFrameMs = 0L

    private var consecutiveHwStalls = 0
    private var framesQueuedSinceOutput = 0
    private var firstQueuedWithoutOutputMs = 0L
    private var workerThread: Thread? = null

    fun attachSurface(surface: Surface?) {
        val changed = renderSurface !== surface
        renderSurface = surface
        surfaceAttachedAtMs = if (surface != null) System.currentTimeMillis() else 0L
        if (changed && running.get()) {
            synchronized(lock) {
                releaseDecoderLocked()
                resetWatchdogLocked()
            }
            if (surface != null) {
                awaitingKeyframe = true
                onRequestKeyframe()
            }
        }
    }

    fun start(codec: VideoCodec) {
        stop()
        configuredCodec = codec
        awaitingKeyframe = true
        activeH264Params = null
        preferSoftwareDecoder = false
        consecutiveHwStalls = 0
        lastRxFrameMs = System.currentTimeMillis()
        lastRenderedFrameMs = 0L
        frameQueue.clear()
        running.set(true)
        workerThread = Thread({ decodeLoop() }, "RelaisVideoDec").apply {
            isDaemon = true
            start()
        }
    }

    fun submitFrame(frame: EncodedVideoFrame) {
        if (!running.get()) return
        if (frame.codec != configuredCodec) {
            configuredCodec = frame.codec
            synchronized(lock) {
                releaseDecoderLocked()
                activeH264Params = null
                resetWatchdogLocked()
            }
            awaitingKeyframe = true
        }
        lastRxFrameMs = System.currentTimeMillis()
        var needPli = false
        synchronized(queueLock) {
            if (!running.get()) return
            if (frame.isKeyFrame) {
                frameQueue.clear()
                frameQueue.offer(frame)
            } else if (!frameQueue.offer(frame)) {
                frameQueue.clear()
                awaitingKeyframe = true
                needPli = true
            }
        }
        if (needPli) onRequestKeyframe()
    }

    fun stop() {
        running.set(false)
        val worker = synchronized(lock) {
            val t = workerThread
            workerThread = null
            t
        }
        synchronized(queueLock) {
            frameQueue.clear()
        }
        if (worker != null && Thread.currentThread() !== worker) {
            worker.interrupt()
            runCatching { worker.join(250L) }
        }
        synchronized(lock) {
            releaseDecoderLocked()
            configuredCodec = null
            activeH264Params = null
            preferSoftwareDecoder = false
            consecutiveHwStalls = 0
            lastRxFrameMs = 0L
            surfaceAttachedAtMs = 0L
            lastRenderedFrameMs = 0L
            resetWatchdogLocked()
            awaitingKeyframe = true
        }
    }

    private fun decodeLoop() {
        val info = MediaCodec.BufferInfo()
        val baseNs = System.nanoTime()
        var lastPtsUs = -1L
        try {
            while (running.get()) {
                val frame = try {
                    frameQueue.poll(POLL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    break
                }
                if (!running.get()) break
                val surface = renderSurface?.takeIf { it.isValid }
                if (frame == null) {
                    handleIdleTick(surface, info)
                    continue
                }
                if (surface == null) {
                    awaitingKeyframe = true
                    continue
                }
                if (awaitingKeyframe && !frame.isKeyFrame) {
                    onRequestKeyframe()
                    continue
                }
                var needPli = false
                synchronized(lock) {
                    if (!running.get()) return@synchronized
                    if (frame.codec == VideoCodec.H264 && frame.isKeyFrame) {
                        val params = H264RtpPacketizer.extractParamSets(frame.data)
                        if (params == null && activeH264Params == null) {
                            awaitingKeyframe = true
                            needPli = true
                            return@synchronized
                        }
                        if (params != null && params != activeH264Params) {
                            releaseDecoderLocked()
                            resetWatchdogLocked()
                            activeH264Params = params
                        }
                    }
                    val dec = ensureDecoderLocked(frame.codec, surface) ?: return@synchronized
                    runCatching {
                        drainOutputsLocked(dec, info, 0L)
                        var inIdx = -1
                        for (attempt in 0 until INPUT_RETRY_ATTEMPTS) {
                            inIdx = dec.dequeueInputBuffer(INPUT_TIMEOUT_US)
                            if (inIdx >= 0) break
                            drainOutputsLocked(dec, info, OUTPUT_DRAIN_US)
                        }
                        val inBuf = if (inIdx >= 0) dec.getInputBuffer(inIdx) else null
                        if (inIdx < 0 || inBuf == null || frame.data.size > inBuf.capacity()) {
                            if (inIdx >= 0) dec.queueInputBuffer(inIdx, 0, 0, 0L, 0)
                            Log.w(TAG, "Input unavailable or oversized (${frame.data.size}), resetting decoder")
                            releaseDecoderLocked()
                            resetWatchdogLocked()
                            awaitingKeyframe = true
                            needPli = true
                            return@runCatching
                        }
                        inBuf.clear()
                        inBuf.put(frame.data)
                        val rawPtsUs = ((System.nanoTime() - baseNs).coerceAtLeast(0L)) / 1_000L
                        val ptsUs = maxOf(rawPtsUs, lastPtsUs + 1L)
                        lastPtsUs = ptsUs
                        val flags = if (frame.isKeyFrame) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                        dec.queueInputBuffer(inIdx, 0, frame.data.size, ptsUs, flags)
                        if (frame.isKeyFrame) awaitingKeyframe = false

                        val now = System.currentTimeMillis()
                        if (firstQueuedWithoutOutputMs == 0L) firstQueuedWithoutOutputMs = now
                        framesQueuedSinceOutput += 1
                        val rendered = drainOutputsLocked(dec, info, OUTPUT_DRAIN_US)
                        if (rendered > 0) {
                            lastRenderedFrameMs = now
                            resetWatchdogLocked()
                            consecutiveHwStalls = 0
                        } else if (framesQueuedSinceOutput >= STALL_FRAME_THRESHOLD &&
                            now - firstQueuedWithoutOutputMs >= STALL_TIMEOUT_MS
                        ) {
                            triggerStallRecoveryLocked()
                            needPli = true
                        }
                    }.onFailure {
                        Log.w(TAG, "Decode error, resetting decoder: ${it.message}")
                        releaseDecoderLocked()
                        resetWatchdogLocked()
                        awaitingKeyframe = true
                        needPli = true
                    }
                }
                if (needPli) onRequestKeyframe()
            }
        } catch (_: InterruptedException) {
        } catch (t: Throwable) {
            Log.w(TAG, "Decode loop exited with error: ${t.message}")
        }
    }

    private fun handleIdleTick(surface: Surface?, info: MediaCodec.BufferInfo) {
        if (surface == null) return
        var stalledWithoutOutput = false
        synchronized(lock) {
            val dec = decoder
            if (dec != null) {
                val rendered = runCatching { drainOutputsLocked(dec, info, 0L) }.getOrDefault(0)
                if (rendered > 0) {
                    lastRenderedFrameMs = System.currentTimeMillis()
                    resetWatchdogLocked()
                    consecutiveHwStalls = 0
                } else if (framesQueuedSinceOutput > 0 &&
                    firstQueuedWithoutOutputMs > 0L &&
                    System.currentTimeMillis() - firstQueuedWithoutOutputMs >= STALL_TIMEOUT_MS
                ) {
                    triggerStallRecoveryLocked()
                    stalledWithoutOutput = true
                }
            }
        }
        val now = System.currentTimeMillis()
        val staleStream = lastRxFrameMs > 0L && now - lastRxFrameMs >= STALL_TIMEOUT_MS
        val waitingInitial = surfaceAttachedAtMs > 0L && lastRenderedFrameMs < surfaceAttachedAtMs && now - surfaceAttachedAtMs >= INITIAL_PLI_RETRY_MS
        val staleRender = lastRenderedFrameMs > 0L && now - lastRenderedFrameMs >= STALL_TIMEOUT_MS
        if (stalledWithoutOutput || awaitingKeyframe || staleStream || waitingInitial || staleRender) {
            onRequestKeyframe()
        }
    }

    private fun triggerStallRecoveryLocked() {
        Log.w(TAG, "Decoder stall detected (queued=$framesQueuedSinceOutput), resetting decoder")
        releaseDecoderLocked()
        resetWatchdogLocked()
        awaitingKeyframe = true
        consecutiveHwStalls += 1
        if (!preferSoftwareDecoder && consecutiveHwStalls >= 2) {
            Log.w(TAG, "Falling back to software video decoder after repeated HW stalls")
            preferSoftwareDecoder = true
        }
    }

    private fun resetWatchdogLocked() {
        framesQueuedSinceOutput = 0
        firstQueuedWithoutOutputMs = 0L
    }

    private fun drainOutputsLocked(dec: MediaCodec, info: MediaCodec.BufferInfo, initialTimeoutUs: Long): Int {
        var rendered = 0
        var timeoutUs = initialTimeoutUs
        while (running.get()) {
            val outIdx = dec.dequeueOutputBuffer(info, timeoutUs)
            timeoutUs = 0L
            if (outIdx >= 0) {
                dec.releaseOutputBuffer(outIdx, true)
                rendered += 1
            } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                notifyOutputFormatSize(dec.outputFormat)
            } else {
                break
            }
        }
        return rendered
    }

    private fun notifyOutputFormatSize(fmt: MediaFormat) {
        val w = if (fmt.containsKey("crop-right") && fmt.containsKey("crop-left")) {
            fmt.getInteger("crop-right") - fmt.getInteger("crop-left") + 1
        } else if (fmt.containsKey(MediaFormat.KEY_WIDTH)) fmt.getInteger(MediaFormat.KEY_WIDTH) else 0
        val h = if (fmt.containsKey("crop-bottom") && fmt.containsKey("crop-top")) {
            fmt.getInteger("crop-bottom") - fmt.getInteger("crop-top") + 1
        } else if (fmt.containsKey(MediaFormat.KEY_HEIGHT)) fmt.getInteger(MediaFormat.KEY_HEIGHT) else 0
        if (w > 0 && h > 0) onVideoSizeChanged(w, h)
    }

    private fun ensureDecoderLocked(codec: VideoCodec, surface: Surface): MediaCodec? {
        decoder?.let { return it }
        if (!surface.isValid) return null
        val params = if (codec == VideoCodec.H264) activeH264Params else null
        val mc = createDecoderInstance(codec, preferSoftwareDecoder) ?: return null
        if (configureAndStartDecoder(mc, codec, surface, params, lowLatency = !preferSoftwareDecoder)) {
            decoder = mc
            return mc
        }
        runCatching { mc.release() }
        if (!preferSoftwareDecoder && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val retryMc = createDecoderInstance(codec, forceSoftware = false)
            if (retryMc != null && configureAndStartDecoder(retryMc, codec, surface, params, lowLatency = false)) {
                decoder = retryMc
                return retryMc
            }
            runCatching { retryMc?.release() }
        }
        if (!preferSoftwareDecoder) {
            Log.w(TAG, "HW video decoder unavailable for ${codec.label}, switching to software decoder")
            preferSoftwareDecoder = true
            val swMc = createDecoderInstance(codec, forceSoftware = true)
            if (swMc != null && configureAndStartDecoder(swMc, codec, surface, params, lowLatency = false)) {
                decoder = swMc
                return swMc
            }
            runCatching { swMc?.release() }
        }
        return null
    }

    private fun createDecoderInstance(codec: VideoCodec, forceSoftware: Boolean): MediaCodec? {
        val decName = if (forceSoftware) {
            AndroidVideoCodecSelector.pickSoftwareDecoderName(codec)
                ?: AndroidVideoCodecSelector.pickDecoderName(codec)
        } else {
            AndroidVideoCodecSelector.pickDecoderName(codec)
        }
        return runCatching {
            if (decName != null) MediaCodec.createByCodecName(decName)
            else MediaCodec.createDecoderByType(codec.mimeType)
        }.onFailure { Log.e(TAG, "createDecoder failed: ${it.message}") }.getOrNull()
    }

    private fun configureAndStartDecoder(
        mc: MediaCodec,
        codec: VideoCodec,
        surface: Surface,
        h264Params: H264RtpPacketizer.ParamSets?,
        lowLatency: Boolean,
    ): Boolean {
        val fmt = MediaFormat.createVideoFormat(codec.mimeType, 1280, 720).apply {
            setInteger(MediaFormat.KEY_MAX_WIDTH, 1920)
            setInteger(MediaFormat.KEY_MAX_HEIGHT, 1920)
            if (codec == VideoCodec.H264 && h264Params != null) {
                setByteBuffer("csd-0", ByteBuffer.wrap(ANNEX_B_START + h264Params.sps))
                setByteBuffer("csd-1", ByteBuffer.wrap(ANNEX_B_START + h264Params.pps))
            }
            if (lowLatency && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }
        }
        return runCatching {
            mc.configure(fmt, surface, null, 0)
            mc.start()
        }.onFailure {
            Log.e(TAG, "Decoder configure failed (lowLatency=$lowLatency): ${it.message}")
        }.isSuccess
    }

    private fun releaseDecoderLocked() {
        val dec = decoder ?: return
        decoder = null
        runCatching { dec.stop() }
        runCatching { dec.release() }
    }

    companion object {
        private const val TAG = "RelaisVideoDec"
        private const val QUEUE_CAPACITY = 16
        private const val POLL_TIMEOUT_MS = 400L
        private const val INPUT_TIMEOUT_US = 15_000L
        private const val INPUT_RETRY_ATTEMPTS = 3
        private const val OUTPUT_DRAIN_US = 4_000L
        private const val STALL_FRAME_THRESHOLD = 12
        private const val STALL_TIMEOUT_MS = 1_800L
        private const val INITIAL_PLI_RETRY_MS = 800L
        private val ANNEX_B_START = byteArrayOf(0, 0, 0, 1)
    }
}
