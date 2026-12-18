package fr.sakemaer.relais.reticulum.video

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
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
import fr.sakemaer.relais.reticulum.qr.domain.CameraPreviewGeometry
import fr.sakemaer.relais.reticulum.qr.domain.CameraSize
import fr.sakemaer.relais.reticulum.video.domain.AndroidVideoViewportGeometry
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Zero-copy Camera2 -> `MediaCodec.createInputSurface()` real-time video encoder
 * with optional simultaneous local preview [Surface] and front/back camera switching.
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
    private val pendingKeyframeRequest = AtomicBoolean(false)

    fun setLocalPreviewSurface(surface: Surface?) {
        previewSurface = surface
        if (running.get()) {
            bgHandler?.post { reconfigureSessionOutputs() }
        }
    }

    @SuppressLint("MissingPermission")
    fun start(codec: VideoCodec, profile: VideoCallProfile, frontCamera: Boolean = useFrontCamera) {
        if (appContext.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            onCameraError("Missing CAMERA permission")
            return
        }
        stop()
        activeCodec = codec
        activeProfile = profile
        useFrontCamera = frontCamera
        cachedConfigBytes = null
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

    @SuppressLint("MissingPermission")
    private fun openCamera(handler: Handler) {
        runCatching {
            val mgr = appContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: run {
                onCameraError("Camera service unavailable")
                return
            }
            val wantedFacing = if (useFrontCamera) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
            val camId = mgr.cameraIdList.firstOrNull {
                mgr.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == wantedFacing
            } ?: mgr.cameraIdList.firstOrNull() ?: run {
                onCameraError("No camera device found")
                return
            }

            val chars = mgr.getCameraCharacteristics(camId)
            sensorOrientationDeg = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 270
            targetFpsRange = AndroidVideoEncoderConfig.chooseCameraFpsRange(
                chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES),
                activeProfile.fps,
            )
            val uprightDeg = AndroidVideoViewportGeometry.computeUprightRotationDeg(
                sensorOrientationDeg = sensorOrientationDeg,
                isFrontCamera = useFrontCamera,
                displayRotationDeg = 0,
            )
            onLocalGeometryChanged(activeEncWidth, activeEncHeight, uprightDeg)
            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val sizes = map?.getOutputSizes(MediaCodec::class.java)?.map { CameraSize(it.width, it.height) }.orEmpty()
            if (sizes.isNotEmpty()) {
                CameraPreviewGeometry.chooseSupportedSize(sizes, activeProfile.width, activeProfile.height)
            }

            mgr.openCamera(
                camId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (!running.get()) {
                            runCatching { camera.close() }
                            return
                        }
                        synchronized(lock) { cameraDevice = camera }
                        createSession(camera)
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        runCatching { camera.close() }
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        runCatching { camera.close() }
                        onCameraError("Camera error $error")
                    }
                },
                handler,
            )
        }.onFailure { err ->
            Log.e(TAG, "openCamera failed: ${err.message}", err)
            onCameraError("Camera open failed: ${err.message}")
        }
    }

    private fun reconfigureSessionOutputs() {
        val cam = synchronized(lock) { cameraDevice } ?: return
        if (running.get()) createSession(cam)
    }

    private fun createSession(camera: CameraDevice) {
        val (handler, encSurf) = synchronized(lock) {
            if (!running.get()) return
            val h = bgHandler
            val s = encoderInputSurface
            h to s
        }
        if (handler == null || encSurf == null || !encSurf.isValid) return
        val targets = ArrayList<Surface>(2).apply {
            add(encSurf)
            previewSurface?.takeIf { it.isValid }?.let(::add)
        }
        synchronized(lock) {
            runCatching { captureSession?.close() }
            captureSession = null
        }
        @Suppress("DEPRECATION")
        runCatching {
            camera.createCaptureSession(
                targets,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (!running.get()) {
                            runCatching { session.close() }
                            return
                        }
                        synchronized(lock) { captureSession = session }
                        runCatching {
                            val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                                for (s in targets) addTarget(s)
                                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                                targetFpsRange?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
                            }
                            session.setRepeatingRequest(req.build(), null, handler)
                            if (pendingKeyframeRequest.getAndSet(false)) triggerSyncFrame()
                            else handler.postDelayed({ if (running.get()) triggerSyncFrame() }, 200L)
                        }.onFailure { Log.w(TAG, "Repeating capture request failed: ${it.message}") }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        onCameraError("Camera capture session configuration failed")
                    }
                },
                handler,
            )
        }.onFailure { err ->
            Log.e(TAG, "createCaptureSession failed: ${err.message}", err)
            onCameraError("Camera session failed: ${err.message}")
        }
    }

    companion object {
        private const val TAG = "RelaisVideoEnc"
        private const val KEYFRAME_REQUEST_MIN_INTERVAL_NS = 500_000_000L
    }
}
