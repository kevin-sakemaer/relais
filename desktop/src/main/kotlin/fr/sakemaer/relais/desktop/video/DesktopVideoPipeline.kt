package fr.sakemaer.relais.desktop.video

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import fr.sakemaer.relais.reticulum.lxst.video.EncodedVideoFrame
import fr.sakemaer.relais.reticulum.lxst.video.VideoCallProfile
import fr.sakemaer.relais.reticulum.lxst.video.VideoCodec
import fr.sakemaer.relais.reticulum.lxst.video.VideoProtocolConstants
import fr.sakemaer.relais.reticulum.lxst.video.Vp8RtpPacketizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Self-contained Desktop VP8 capture, encoding, and decoding pipeline
 * emitting Compose [ImageBitmap] flows for remote video and local PiP preview.
 */
class DesktopVideoPipeline(
    private val onEncodedFrame: (EncodedVideoFrame) -> Unit,
    private val onRequestRemoteKeyframe: () -> Unit,
    private val onCaptureError: (String) -> Unit = {},
) {
    private val webcam = DesktopWebcamCapture()
    private val encLock = Any()
    private val decLock = Any()

    private val _localPreview = MutableStateFlow<ImageBitmap?>(null)
    val localPreview: StateFlow<ImageBitmap?> = _localPreview.asStateFlow()

    private val _remoteFrame = MutableStateFlow<ImageBitmap?>(null)
    val remoteFrame: StateFlow<ImageBitmap?> = _remoteFrame.asStateFlow()

    private val _availableWebcams = MutableStateFlow<List<DesktopWebcamDevice>>(emptyList())
    val availableWebcams: StateFlow<List<DesktopWebcamDevice>> = _availableWebcams.asStateFlow()

    private val _selectedWebcamId = MutableStateFlow<String?>(null)
    val selectedWebcamId: StateFlow<String?> = _selectedWebcamId.asStateFlow()

    private var encoder: DesktopVpxJni.VpxEncoder? = null
    private var decoder: DesktopVpxJni.VpxDecoder? = null
    private var activeProfile: VideoCallProfile = VideoCallProfile.DEFAULT
    private val sending = AtomicBoolean(false)
    private val forceNextKeyframe = AtomicBoolean(false)
    @Volatile private var remoteRotationDeg: Int = 0
    @Volatile private var lastDecodedFrame: DesktopVpxJni.VpxDecoder.DecodedRgbaFrame? = null

    fun refreshWebcams(): List<DesktopWebcamDevice> {
        val list = webcam.listDevices()
        _availableWebcams.value = list
        if (_selectedWebcamId.value == null || list.none { it.id == _selectedWebcamId.value }) {
            _selectedWebcamId.value = list.firstOrNull()?.id
        }
        return list
    }

    fun selectWebcam(deviceId: String) {
        _selectedWebcamId.value = deviceId
        if (sending.get()) {
            startSending(activeProfile)
        }
    }

    fun startSending(profile: VideoCallProfile) {
        if (!DesktopVpxJni.isAvailable) {
            onCaptureError("VP8 native codec unavailable")
            return
        }
        stopSending()
        activeProfile = profile
        refreshWebcams()
        val enc = DesktopVpxJni.VpxEncoder(profile.width, profile.height, profile.fps, profile.bitrateBps)
        if (!enc.isOpen) {
            onCaptureError("Failed to create VP8 encoder")
            return
        }
        synchronized(encLock) { encoder = enc }
        sending.set(true)
        forceNextKeyframe.set(true)
        val baseNs = System.nanoTime()

        webcam.start(
            deviceId = _selectedWebcamId.value,
            targetWidth = enc.width,
            targetHeight = enc.height,
            fps = profile.fps,
            onFrame = { rgb24, _, _, preview ->
                if (!sending.get()) return@start
                if (preview != null) _localPreview.value = preview
                val forceKf = forceNextKeyframe.getAndSet(false)
                val pts90k = ((System.nanoTime() - baseNs).coerceAtLeast(0L) * VideoProtocolConstants.DEFAULT_CLOCK_HZ) / 1_000_000_000L
                val encoded = synchronized(encLock) {
                    encoder?.encodeRgb24(rgb24, isBgr = false, pts90k = pts90k, forceKey = forceKf)
                } ?: return@start
                onEncodedFrame(
                    EncodedVideoFrame(
                        codec = VideoCodec.VP8,
                        data = encoded,
                        timestamp90kHz = pts90k,
                        isKeyFrame = Vp8RtpPacketizer.isVp8KeyFrame(encoded),
                    ),
                )
            },
            onError = { err ->
                stopSending()
                onCaptureError(err)
            },
        )
    }

    fun updateProfile(profile: VideoCallProfile) {
        val prev = activeProfile
        activeProfile = profile
        if (!sending.get()) return
        if (prev.width == profile.width && prev.height == profile.height) {
            synchronized(encLock) { encoder?.updateBitrate(profile.bitrateBps) }
        } else {
            startSending(profile)
        }
    }

    fun requestLocalKeyframe() {
        forceNextKeyframe.set(true)
    }

    fun updateRemoteRotation(rotationDeg: Int) {
        val norm = ((rotationDeg % 360) + 360) % 360
        if (remoteRotationDeg == norm) return
        remoteRotationDeg = norm
        lastDecodedFrame?.let { renderDecodedFrame(it, norm) }
    }

    fun onRemoteFrame(frame: EncodedVideoFrame) {
        if (frame.codec != VideoCodec.VP8 || !DesktopVpxJni.isAvailable) return
        val decoded = synchronized(decLock) {
            val dec = decoder ?: DesktopVpxJni.VpxDecoder().also { decoder = it }
            if (!dec.isOpen) null else dec.decode(frame.data)
        }
        if (decoded == null) {
            onRequestRemoteKeyframe()
            return
        }
        lastDecodedFrame = decoded
        renderDecodedFrame(decoded, remoteRotationDeg)
    }

    private fun renderDecodedFrame(
        decoded: DesktopVpxJni.VpxDecoder.DecodedRgbaFrame,
        rotationDeg: Int,
    ) {
        val rotated = DesktopVideoTransform.rotateRgba(decoded.rgbaBytes, decoded.width, decoded.height, rotationDeg)
        val bmp = runCatching {
            Image.makeRaster(
                ImageInfo(rotated.width, rotated.height, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL),
                rotated.rgbaBytes,
                rotated.width * 4,
            ).toComposeImageBitmap()
        }.getOrNull() ?: return
        _remoteFrame.value = bmp
    }

    fun stopSending() {
        sending.set(false)
        webcam.stop()
        synchronized(encLock) {
            encoder?.close()
            encoder = null
        }
        _localPreview.value = null
    }

    fun stopReceiving() {
        synchronized(decLock) {
            decoder?.close()
            decoder = null
        }
        lastDecodedFrame = null
        _remoteFrame.value = null
    }

    fun stopAll() {
        stopSending()
        stopReceiving()
    }
}
