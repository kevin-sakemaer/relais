package fr.sakemaer.relais.reticulum.qr

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import android.view.TextureView
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import fr.sakemaer.relais.reticulum.qr.domain.CameraPreviewGeometry
import fr.sakemaer.relais.reticulum.qr.domain.CameraSize
import java.util.concurrent.atomic.AtomicBoolean

/**
 * UI-agnostic offline Camera2 + ZXing QR code scanner controller.
 */
class Camera2QrController(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val decodedLock = AtomicBoolean(false)
    private var bgThread: HandlerThread? = null
    private var bgHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var previewSurface: Surface? = null
    private var lastDecodeAttemptMs = 0L

    @Volatile
    private var activePreviewSize: CameraSize? = null

    @Volatile
    private var activeSensorOrientation: Int = 90

    private val qrReader = MultiFormatReader().apply {
        setHints(
            mapOf(
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                DecodeHintType.TRY_HARDER to true,
            ),
        )
    }

    @SuppressLint("MissingPermission")
    fun startCamera(
        texture: SurfaceTexture,
        torchEnabled: Boolean,
        onFrameAnalyzed: () -> Unit = {},
        onPreviewConfigured: (() -> Unit)? = null,
        onDecoded: (String) -> Unit,
    ) {
        if (appContext.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        stopAndReleaseAll()
        decodedLock.set(false)

        val thread = HandlerThread("RelaisQrCam").apply { start() }
        bgThread = thread
        val handler = Handler(thread.looper)
        bgHandler = handler

        val camMgr = appContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
        val camId = camMgr.cameraIdList.firstOrNull { id ->
            camMgr.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) ==
                CameraCharacteristics.LENS_FACING_BACK
        } ?: camMgr.cameraIdList.firstOrNull() ?: return

        val chars = camMgr.getCameraCharacteristics(camId)
        val sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val streamMap = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val previewSizes = streamMap?.getOutputSizes(SurfaceTexture::class.java)
            ?.map { CameraSize(it.width, it.height) }
            .orEmpty()
        val previewSize = CameraPreviewGeometry.chooseSupportedSize(previewSizes, 1280, 960)
        val yuvSizes = streamMap?.getOutputSizes(ImageFormat.YUV_420_888)
            ?.map { CameraSize(it.width, it.height) }
            .orEmpty()
        val analysisSize = CameraPreviewGeometry.chooseSupportedSize(yuvSizes, 640, 480)

        activePreviewSize = previewSize
        activeSensorOrientation = sensorOrientation
        texture.setDefaultBufferSize(previewSize.width, previewSize.height)
        onPreviewConfigured?.invoke()
        val pSurface = Surface(texture)
        previewSurface = pSurface

        val reader = ImageReader.newInstance(analysisSize.width, analysisSize.height, ImageFormat.YUV_420_888, 2)
        imageReader = reader
        reader.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                if (decodedLock.get()) return@setOnImageAvailableListener
                val now = SystemClock.elapsedRealtime()
                if (now - lastDecodeAttemptMs < 110L) return@setOnImageAvailableListener
                lastDecodeAttemptMs = now

                val yPlane = img.planes.firstOrNull() ?: return@setOnImageAvailableListener
                val buf = yPlane.buffer
                val yData = ByteArray(buf.remaining())
                buf.get(yData)
                val w = img.width
                val h = img.height
                val rowStride = yPlane.rowStride
                val luma = if (rowStride == w) yData else ByteArray(w * h).also { dst ->
                    for (row in 0 until h) {
                        val srcOff = row * rowStride
                        if (srcOff + w <= yData.size) {
                            System.arraycopy(yData, srcOff, dst, row * w, w)
                        }
                    }
                }
                mainHandler.post { onFrameAnalyzed() }

                val source = PlanarYUVLuminanceSource(luma, w, h, 0, 0, w, h, false)
                val bitmap = BinaryBitmap(HybridBinarizer(source))
                val res = runCatching { qrReader.decodeWithState(bitmap) }.getOrNull()
                qrReader.reset()
                if (res != null && res.text.isNotBlank() && decodedLock.compareAndSet(false, true)) {
                    mainHandler.post { onDecoded(res.text) }
                }
            } finally {
                img.close()
            }
        }, handler)

        camMgr.openCamera(
            camId,
            object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraDevice = camera
                    val targets = listOf(pSurface, reader.surface)
                    @Suppress("DEPRECATION")
                    camera.createCaptureSession(
                        targets,
                        object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(session: CameraCaptureSession) {
                                captureSession = session
                                updateRepeatingRequest(camera, session, pSurface, reader.surface, torchEnabled)
                            }

                            override fun onConfigureFailed(session: CameraCaptureSession) = Unit
                        },
                        handler,
                    )
                }

                override fun onDisconnected(camera: CameraDevice) = stopAndReleaseAll()
                override fun onError(camera: CameraDevice, error: Int) = stopAndReleaseAll()
            },
            handler,
        )
    }

    fun applyPreviewTransform(textureView: TextureView, viewWidth: Int, viewHeight: Int) {
        val size = activePreviewSize ?: return
        val displayRotationDegrees = when (textureView.display?.rotation ?: Surface.ROTATION_0) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        val t = CameraPreviewGeometry.computeCenterCropTransform(
            viewWidth = viewWidth,
            viewHeight = viewHeight,
            bufferWidth = size.width,
            bufferHeight = size.height,
            sensorOrientationDegrees = activeSensorOrientation,
            displayRotationDegrees = displayRotationDegrees,
        )
        val matrix = Matrix().apply {
            setScale(t.scaleX, t.scaleY, t.pivotX, t.pivotY)
            if (t.rotationDegrees != 0f) {
                postRotate(t.rotationDegrees, t.pivotX, t.pivotY)
            }
        }
        textureView.setTransform(matrix)
    }

    fun setTorch(enabled: Boolean) {
        val cam = cameraDevice ?: return
        val session = captureSession ?: return
        val pSurface = previewSurface ?: return
        val rSurface = imageReader?.surface ?: return
        updateRepeatingRequest(cam, session, pSurface, rSurface, enabled)
    }

    private fun updateRepeatingRequest(
        camera: CameraDevice,
        session: CameraCaptureSession,
        pSurface: Surface,
        rSurface: Surface,
        torch: Boolean,
    ) {
        runCatching {
            val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(pSurface)
                addTarget(rSurface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                set(CaptureRequest.FLASH_MODE, if (torch) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF)
            }
            session.setRepeatingRequest(req.build(), null, bgHandler)
        }
    }

    fun stopAndReleaseAll() {
        runCatching { captureSession?.close() }
        captureSession = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { previewSurface?.release() }
        previewSurface = null
        activePreviewSize = null
        bgThread?.quitSafely()
        bgThread = null
        bgHandler = null
    }
}
