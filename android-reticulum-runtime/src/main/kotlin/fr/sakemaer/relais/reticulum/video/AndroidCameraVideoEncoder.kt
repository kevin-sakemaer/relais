package fr.sakemaer.relais.reticulum.video

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.media.MediaCodec
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Range
import android.view.Surface
import fr.sakemaer.relais.reticulum.lxst.video.EncodedVideoFrame
import fr.sakemaer.relais.reticulum.lxst.video.H264RtpPacketizer
import fr.sakemaer.relais.reticulum.lxst.video.VideoCallProfile
import fr.sakemaer.relais.reticulum.lxst.video.VideoCodec
import fr.sakemaer.relais.reticulum.lxst.video.VideoProtocolConstants
import fr.sakemaer.relais.reticulum.lxst.video.Vp8RtpPacketizer
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Zero-copy Camera2 -> `MediaCodec.createInputSurface()` real-time video encoder
 * with optional simultaneous local preview [Surface], front/back camera switching,
 * and automatic stall/disconnect recovery.
 */
class AndroidCameraVideoEncoder(
    context: Context,
    private val onEncodedFrame: (EncodedVideoFrame) -> Unit,
    private val onCameraError: (String) -> Unit = {},
    private val onLocalGeometryChanged: (width: Int, height: Int, uprightRotationDeg: Int) -> Unit = { _, _, _ -> },
) {
    private val appContext = context.applicationContext
    private val running = AtomicBoolean(false)
    private val lock = Any()

    private var bgThread: HandlerThread? = null
    private var bgHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var encoder: MediaCodec? = null
    private var encoderInputSurface: Surface? = null
    private var drainThread: Thread? = null

    @Volatile private var previewSurface: Surface? = null
    @Volatile private var activeCodec: VideoCodec = VideoCodec.VP8
    @Volatile private var activeProfile: VideoCallProfile = VideoCallProfile.DEFAULT
    @Volatile private var useFrontCamera: Boolean = true
    @Volatile private var sensorOrientationDeg: Int = 270
    @Volatile private var activeEncWidth: Int = 1280
    @Volatile private var activeEncHeight: Int = 720
    @Volatile private var cachedConfigBytes: ByteArray? = null
    @Volatile private var targetFpsRange: Range<Int>? = null
    @Volatile private var lastKeyframeRequestNs: Long = Long.MIN_VALUE / 2
    @Volatile private var lastEncodedFrameMs: Long = 0L
    @Volatile private var sessionStartedAtMs: Long = 0L
    @Volatile private var autoRecoveryCount: Int = 0
    private val pendingKeyframeRequest = AtomicBoolean(false)

    private val watchdogTick: Runnable = object : Runnable {
        override fun run() {
            if (!running.get()) return
            val now = System.currentTimeMillis()
            val lastActivity = if (lastEncodedFrameMs > 0L) lastEncodedFrameMs else sessionStartedAtMs
            if (lastEncodedFrameMs > 0L && sessionStartedAtMs > 0L && now - sessionStartedAtMs >= STABLE_RESET_MS) {
                autoRecoveryCount = 0
            }
            if (lastActivity > 0L && now - lastActivity >= ENCODER_STALL_TIMEOUT_MS &&
                autoRecoveryCount < MAX_AUTO_RECOVERIES
            ) {
                autoRecoveryCount += 1
                Log.w(TAG, "Encoder/camera stall (${now - lastActivity}ms), restarting ($autoRecoveryCount/$MAX_AUTO_RECOVERIES)")
                startInternal(activeCodec, activeProfile, useFrontCamera, preserveRecoveryCount = true)
                return
            }
            bgHandler?.postDelayed(this, WATCHDOG_INTERVAL_MS)
        }
    }

    fun setLocalPreviewSurface(surface: Surface?) {
        if (previewSurface === surface) return
        previewSurface = surface
        if (running.get()) {
            bgHandler?.post {
                reconfigureSessionOutputs()
                bgHandler?.postDelayed({ if (running.get()) triggerSyncFrame() }, 150L)
            }
        }
    }

    fun start(codec: VideoCodec, profile: VideoCallProfile, frontCamera: Boolean = useFrontCamera) {
        startInternal(codec, profile, frontCamera, preserveRecoveryCount = false)
    }

    @SuppressLint("MissingPermission")
    private fun startInternal(
        codec: VideoCodec,
        profile: VideoCallProfile,
        frontCamera: Boolean,
        preserveRecoveryCount: Boolean,
    ) {
        if (appContext.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            onCameraError("Missing CAMERA permission")
            return
        }
        stop()
        activeCodec = codec
        activeProfile = profile
        useFrontCamera = frontCamera
        cachedConfigBytes = null
        lastEncodedFrameMs = 0L
        sessionStartedAtMs = System.currentTimeMillis()
        if (!preserveRecoveryCount) autoRecoveryCount = 0
        running.set(true)

        val thread = HandlerThread("RelaisVideoCam").apply { start() }
        bgThread = thread
        val handler = Handler(thread.looper)
        bgHandler = handler

        if (!initEncoder(codec, profile)) {
            stop()
            onCameraError("Failed to initialize ${codec.label} encoder")
            return
        }
        openCamera(handler)
        handler.postDelayed(watchdogTick, WATCHDOG_INTERVAL_MS)
    }

    fun switchCamera() {
        val nextFront = !useFrontCamera
        useFrontCamera = nextFront
        if (running.get()) {
            start(activeCodec, activeProfile, nextFront)
        }
    }

    fun updateProfile(profile: VideoCallProfile) {
        val prev = activeProfile
        activeProfile = profile
        val enc = encoder ?: return
        if (running.get() && prev.width == profile.width && prev.height == profile.height) {
            runCatching {
                enc.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, profile.bitrateBps) })
            }
        } else if (running.get()) {
            start(activeCodec, profile, useFrontCamera)
        }
    }

    private fun triggerSyncFrame() {
        runCatching {
            encoder?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        }
    }

    fun requestKeyFrame() {
        val nowNs = System.nanoTime()
        if (nowNs - lastKeyframeRequestNs < KEYFRAME_REQUEST_MIN_INTERVAL_NS) return
        lastKeyframeRequestNs = nowNs
        pendingKeyframeRequest.set(true)
        if (encoder != null && running.get()) {
            pendingKeyframeRequest.set(false)
            triggerSyncFrame()
        }
    }

    fun stop() {
        running.set(false)
        val dt = synchronized(lock) {
            bgHandler?.removeCallbacks(watchdogTick)
            runCatching { captureSession?.close() }
            captureSession = null
            runCatching { cameraDevice?.close() }
            cameraDevice = null
            runCatching { encoder?.signalEndOfInputStream() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            encoder = null
            runCatching { encoderInputSurface?.release() }
            encoderInputSurface = null
            val t = drainThread
            drainThread = null
            bgThread?.quitSafely()
            bgThread = null
            bgHandler = null
            cachedConfigBytes = null
            lastEncodedFrameMs = 0L
            sessionStartedAtMs = 0L
            t
        }
        if (dt != null && Thread.currentThread() !== dt) {
            dt.interrupt()
        }
    }

    private fun initEncoder(codec: VideoCodec, profile: VideoCallProfile): Boolean {
        val encW = (profile.width and 15.inv()).coerceAtLeast(160)
        val encH = (profile.height and 15.inv()).coerceAtLeast(128)
        activeEncWidth = encW
        activeEncHeight = encH
        val formats = AndroidVideoEncoderConfig.buildEncoderFormats(codec, encW, encH, profile)
        var configured: Pair<MediaCodec, Surface>? = null
        for (fmt in formats) {
            configured = tryConfigureEncoder(codec, fmt)
            if (configured != null) break
        }
        if (configured == null) return false

        val (mc, surface) = configured
        synchronized(lock) {
            if (!running.get()) {
                runCatching { mc.stop() }
                runCatching { mc.release() }
                runCatching { surface.release() }
                return false
            }
            encoder = mc
            encoderInputSurface = surface
            drainThread = Thread({ drainEncoderLoop(mc, codec) }, "RelaisVideoEncDrain").apply {
                isDaemon = true
                start()
            }
        }
        return true
    }

    private fun tryConfigureEncoder(
        codec: VideoCodec,
        fmt: android.media.MediaFormat,
    ): Pair<MediaCodec, Surface>? {
        val encName = AndroidVideoCodecSelector.pickEncoderName(codec)
        val mc = runCatching {
            if (encName != null) MediaCodec.createByCodecName(encName)
            else MediaCodec.createEncoderByType(codec.mimeType)
        }.onFailure { Log.e(TAG, "createEncoder failed: ${it.message}") }.getOrNull() ?: return null

        return runCatching {
            mc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = mc.createInputSurface()
            mc.start()
            mc to surface
        }.onFailure {
            Log.e(TAG, "Encoder configure failed: ${it.message}")
            runCatching { mc.release() }
        }.getOrNull()
    }

    private fun drainEncoderLoop(mc: MediaCodec, codec: VideoCodec) {
        val info = MediaCodec.BufferInfo()
        val baseNs = System.nanoTime()
        var lastTs90k = -1L
        try {
            while (running.get()) {
                val outIdx = try {
                    mc.dequeueOutputBuffer(info, 15_000L)
                } catch (_: Throwable) {
                    break
                }
                if (outIdx < 0) continue
                try {
                    val buf = mc.getOutputBuffer(outIdx) ?: continue
                    if (info.size > 0) {
                        val bytes = ByteArray(info.size)
                        buf.position(info.offset)
                        buf.get(bytes)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                            cachedConfigBytes = bytes
                        } else {
                            lastEncodedFrameMs = System.currentTimeMillis()
                            val isKey = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0 ||
                                (codec == VideoCodec.H264 && H264RtpPacketizer.isH264KeyFrame(bytes)) ||
                                (codec == VideoCodec.VP8 && Vp8RtpPacketizer.isVp8KeyFrame(bytes))
                            val payload = prependConfigIfKeyframe(codec, isKey, bytes)
                            val elapsedNs = (System.nanoTime() - baseNs).coerceAtLeast(0L)
                            val rawTs90k = (elapsedNs * VideoProtocolConstants.DEFAULT_CLOCK_HZ) / 1_000_000_000L
                            val ts90k = maxOf(rawTs90k, lastTs90k + 1L)
                            lastTs90k = ts90k
                            onEncodedFrame(
                                EncodedVideoFrame(
                                    codec = codec,
                                    data = payload,
                                    timestamp90kHz = ts90k,
                                    isKeyFrame = isKey,
                                    rotationDeg = sensorOrientationDeg,
                                ),
                            )
                        }
                    }
                } finally {
                    runCatching { mc.releaseOutputBuffer(outIdx, false) }
                }
            }
        } catch (_: InterruptedException) {
        } catch (t: Throwable) {
            Log.w(TAG, "Encoder drain loop exited with error: ${t.message}")
        }
    }

    private fun prependConfigIfKeyframe(codec: VideoCodec, isKey: Boolean, frame: ByteArray): ByteArray {
        if (!isKey || codec != VideoCodec.H264 || H264RtpPacketizer.hasParamSets(frame)) return frame
        val cfg = cachedConfigBytes ?: return frame
        val out = ByteArrayOutputStream(cfg.size + frame.size)
        out.write(cfg)
        out.write(frame)
        return out.toByteArray()
    }

    private fun openCamera(handler: Handler) {
        AndroidCameraCaptureSessionHelper.openCamera(
            appContext = appContext,
            useFrontCamera = useFrontCamera,
            profile = activeProfile,
            handler = handler,
            isRunning = { running.get() },
            onMetadataReady = { meta ->
                sensorOrientationDeg = meta.sensorOrientationDeg
                targetFpsRange = meta.targetFpsRange
                onLocalGeometryChanged(activeEncWidth, activeEncHeight, meta.uprightRotationDeg)
            },
            onOpened = { camera ->
                synchronized(lock) { cameraDevice = camera }
                createSession(camera)
            },
            onDisconnected = { camera ->
                runCatching { camera.close() }
                if (running.get() && autoRecoveryCount < MAX_AUTO_RECOVERIES) {
                    autoRecoveryCount += 1
                    Log.w(TAG, "Camera disconnected unexpectedly, restarting ($autoRecoveryCount/$MAX_AUTO_RECOVERIES)")
                    bgHandler?.postDelayed(
                        { if (running.get()) startInternal(activeCodec, activeProfile, useFrontCamera, preserveRecoveryCount = true) },
                        DISCONNECT_RECOVERY_DELAY_MS,
                    )
                }
            },
            onError = onCameraError,
        )
    }

    private fun reconfigureSessionOutputs() {
        val cam = synchronized(lock) { cameraDevice } ?: return
        if (running.get()) createSession(cam)
    }

    private fun createSession(camera: CameraDevice) {
        val (handler, encSurf) = synchronized(lock) {
            if (!running.get()) return
            bgHandler to encoderInputSurface
        }
        if (handler == null || encSurf == null || !encSurf.isValid) return
        synchronized(lock) {
            runCatching { captureSession?.close() }
            captureSession = null
        }
        AndroidCameraCaptureSessionHelper.createCaptureSession(
            camera = camera,
            encoderSurface = encSurf,
            previewSurface = previewSurface,
            targetFpsRange = targetFpsRange,
            handler = handler,
            isRunning = { running.get() },
            onConfigured = { session -> synchronized(lock) { captureSession = session } },
            onFirstFrameSync = {
                if (pendingKeyframeRequest.getAndSet(false)) triggerSyncFrame()
                else handler.postDelayed({ if (running.get()) triggerSyncFrame() }, 200L)
            },
            onError = onCameraError,
        )
    }

    companion object {
        private const val TAG = "RelaisVideoEnc"
        private const val KEYFRAME_REQUEST_MIN_INTERVAL_NS = 500_000_000L
        private const val WATCHDOG_INTERVAL_MS = 1_500L
        private const val ENCODER_STALL_TIMEOUT_MS = 3_500L
        private const val STABLE_RESET_MS = 5_000L
        private const val DISCONNECT_RECOVERY_DELAY_MS = 600L
        private const val MAX_AUTO_RECOVERIES = 3
    }
}
