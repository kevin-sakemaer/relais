package fr.sakemaer.relais.features.calls.domain

import fr.sakemaer.relais.reticulum.lxst.video.VideoCodec

/**
 * Pure domain policy governing codec selection, receive-time privacy gates,
 * and speakerphone routing during encrypted video calls.
 */
object VideoCallSessionPolicy {

    fun selectPreferredCodec(
        localSupported: List<VideoCodec>,
        remoteSupported: List<VideoCodec>,
    ): VideoCodec? {
        if (VideoCodec.H264 in localSupported && VideoCodec.H264 in remoteSupported) {
            return VideoCodec.H264
        }
        if (VideoCodec.VP8 in localSupported && VideoCodec.VP8 in remoteSupported) {
            return VideoCodec.VP8
        }
        return null
    }

    fun shouldTransmitCamera(
        isCallActive: Boolean,
        peerSupportsVideo: Boolean,
        localVideoEnabled: Boolean,
        isAudioFallbackActive: Boolean,
        hasCameraPermission: Boolean,
    ): Boolean = isCallActive &&
        peerSupportsVideo &&
        localVideoEnabled &&
        !isAudioFallbackActive &&
        hasCameraPermission

    fun shouldAutoEnableSpeaker(
        isVideoActive: Boolean,
        isBluetoothConnected: Boolean,
        isWiredHeadsetConnected: Boolean,
    ): Boolean = isVideoActive && !isBluetoothConnected && !isWiredHeadsetConnected

    fun resolveAnswerWithVideo(
        userChoseVideo: Boolean,
        hasCameraPermission: Boolean,
        isVideoBlocked: Boolean,
    ): Boolean = userChoseVideo && hasCameraPermission && !isVideoBlocked

    fun isHardVideoBlock(videoBlockedReason: String): Boolean =
        videoBlockedReason.isNotEmpty() &&
            videoBlockedReason != VideoBlockReason.CONGESTION_AUDIO_FALLBACK.code
}
