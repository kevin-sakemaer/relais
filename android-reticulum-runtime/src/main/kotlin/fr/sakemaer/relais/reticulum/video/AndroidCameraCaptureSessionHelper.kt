package fr.sakemaer.relais.reticulum.video

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.MediaCodec
import android.os.Handler
import android.util.Log
import android.util.Range
import android.view.Surface
import fr.sakemaer.relais.reticulum.lxst.video.VideoCallProfile
import fr.sakemaer.relais.reticulum.qr.domain.CameraPreviewGeometry
import fr.sakemaer.relais.reticulum.qr.domain.CameraSize
import fr.sakemaer.relais.reticulum.video.domain.AndroidVideoViewportGeometry

internal data class OpenedCameraMetadata(
    val sensorOrientationDeg: Int,
    val uprightRotationDeg: Int,
    val targetFpsRange: Range<Int>?,
)

/**
 * Encapsulates Camera2 device opening and repeating capture-session setup for [AndroidCameraVideoEncoder].
 */
internal object AndroidCameraCaptureSessionHelper {

    private const val TAG = "RelaisVideoCam"

    @SuppressLint("MissingPermission")
    fun openCamera(
        appContext: Context,
        useFrontCamera: Boolean,
        profile: VideoCallProfile,
        handler: Handler,
        isRunning: () -> Boolean,
        onMetadataReady: (OpenedCameraMetadata) -> Unit,
        onOpened: (CameraDevice) -> Unit,
        onDisconnected: (CameraDevice) -> Unit,
        onError: (String) -> Unit,
    ) {
        runCatching {
            val mgr = appContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: run {
                onError("Camera service unavailable")
                return
            }
            val wantedFacing = if (useFrontCamera) {
                CameraCharacteristics.LENS_FACING_FRONT
            } else {
                CameraCharacteristics.LENS_FACING_BACK
            }
            val camId = mgr.cameraIdList.firstOrNull {
                mgr.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == wantedFacing
            } ?: mgr.cameraIdList.firstOrNull() ?: run {
                onError("No camera device found")
                return
            }
            val chars = mgr.getCameraCharacteristics(camId)
            val sensorDeg = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 270
            val fpsRange = AndroidVideoEncoderConfig.chooseCameraFpsRange(
                chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES),
                profile.fps,
            )
            val uprightDeg = AndroidVideoViewportGeometry.computeUprightRotationDeg(
                sensorOrientationDeg = sensorDeg,
                isFrontCamera = useFrontCamera,
                displayRotationDeg = 0,
            )
            onMetadataReady(OpenedCameraMetadata(sensorDeg, uprightDeg, fpsRange))
            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val sizes = map?.getOutputSizes(MediaCodec::class.java)?.map { CameraSize(it.width, it.height) }.orEmpty()
            if (sizes.isNotEmpty()) {
                CameraPreviewGeometry.chooseSupportedSize(sizes, profile.width, profile.height)
            }

            mgr.openCamera(
                camId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (!isRunning()) {
                            runCatching { camera.close() }
                            return
                        }
                        onOpened(camera)
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        onDisconnected(camera)
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        runCatching { camera.close() }
                        onError("Camera error $error")
                    }
                },
                handler,
            )
        }.onFailure { err ->
            Log.e(TAG, "openCamera failed: ${err.message}", err)
            onError("Camera open failed: ${err.message}")
        }
    }

    @Suppress("DEPRECATION")
    fun createCaptureSession(
        camera: CameraDevice,
        encoderSurface: Surface,
        previewSurface: Surface?,
        targetFpsRange: Range<Int>?,
        handler: Handler,
        isRunning: () -> Boolean,
        onConfigured: (CameraCaptureSession) -> Unit,
        onFirstFrameSync: () -> Unit,
        onError: (String) -> Unit,
    ) {
        val targets = ArrayList<Surface>(2).apply {
            add(encoderSurface)
            previewSurface?.takeIf { it.isValid }?.let(::add)
        }
        runCatching {
            camera.createCaptureSession(
                targets,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (!isRunning()) {
                            runCatching { session.close() }
                            return
                        }
                        onConfigured(session)
                        runCatching {
                            val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                                for (s in targets) addTarget(s)
                                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                                targetFpsRange?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
                            }
                            session.setRepeatingRequest(req.build(), null, handler)
                            onFirstFrameSync()
                        }.onFailure { Log.w(TAG, "Repeating capture request failed: ${it.message}") }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        onError("Camera capture session configuration failed")
                    }
                },
                handler,
            )
        }.onFailure { err ->
            Log.e(TAG, "createCaptureSession failed: ${err.message}", err)
            onError("Camera session failed: ${err.message}")
        }
    }
}
