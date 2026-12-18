package fr.sakemaer.relais.reticulum.video

import android.content.Context
import android.view.Surface
import fr.sakemaer.relais.reticulum.lxst.video.EncodedVideoFrame
import fr.sakemaer.relais.reticulum.lxst.video.VideoCallProfile
import fr.sakemaer.relais.reticulum.lxst.video.VideoCodec

/**
 * Coordinates Android camera capture/encoding and remote video surface decoding
 * for a single active video call.
 */
class AndroidLxstVideoPipeline(
    context: Context,
    private val onEncodedFrame: (EncodedVideoFrame) -> Unit,
    private val onRequestRemoteKeyframe: () -> Unit,
    private val onCameraError: (String) -> Unit = {},
    onLocalGeometryChanged: (width: Int, height: Int, uprightRotationDeg: Int) -> Unit = { _, _, _ -> },
    onRemoteVideoSizeChanged: (width: Int, height: Int) -> Unit = { _, _ -> },
) {
    private val encoder = AndroidCameraVideoEncoder(
        context = context,
        onEncodedFrame = onEncodedFrame,
        onCameraError = onCameraError,
        onLocalGeometryChanged = onLocalGeometryChanged,
    )
    private val decoder = AndroidVideoDecoderSurface(
        onRequestKeyframe = onRequestRemoteKeyframe,
        onVideoSizeChanged = onRemoteVideoSizeChanged,
    )

    @Volatile private var sendingActive = false
    @Volatile private var receivingActive = false

    fun supportedCodecs(): List<VideoCodec> =
        AndroidVideoCodecSelector.supportedOutboundCodecs()

    fun attachLocalPreviewSurface(surface: Surface?) =
        encoder.setLocalPreviewSurface(surface)

    fun attachRemoteSurface(surface: Surface?) =
        decoder.attachSurface(surface)

    fun startSending(codec: VideoCodec, profile: VideoCallProfile) {
        sendingActive = true
        encoder.start(codec, profile)
    }

    fun stopSending() {
        sendingActive = false
        encoder.stop()
    }

    fun startReceiving(codec: VideoCodec) {
        if (!receivingActive) {
            receivingActive = true
            decoder.start(codec)
        }
    }

    fun stopReceiving() {
        receivingActive = false
        decoder.stop()
    }

    fun switchCamera() {
        encoder.switchCamera()
    }

    fun updateProfile(profile: VideoCallProfile) {
        if (sendingActive) {
            encoder.updateProfile(profile)
        }
    }

    fun requestLocalKeyframe() {
        if (sendingActive) {
            encoder.requestKeyFrame()
        }
    }

    fun onRemoteFrame(frame: EncodedVideoFrame) {
        if (!receivingActive) {
            receivingActive = true
            decoder.start(frame.codec)
        }
        decoder.submitFrame(frame)
    }

    fun stopAll() {
        sendingActive = false
        receivingActive = false
        encoder.stop()
        decoder.stop()
    }
}
