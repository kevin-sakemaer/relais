// SPDX-License-Identifier: CC-BY-NC-SA-4.0
// Copyright (c) 2026 Kevin Segaud - Relais non-commercial 1-to-1 video layer (separate from LXST).
package fr.sakemaer.relais.reticulum.lxst.video

/**
 * Wire protocol constants and immutable models for encrypted 1-to-1 video calling
 * multiplexed over the active `lxst.telephony` [fr.sakemaer.relais.reticulum.rns.RnsLink]
 * via `CONTEXT_CHANNEL (0x0E)`.
 */
object VideoProtocolConstants {
    const val MSG_VIDEO_CONTROL = 0x5210
    const val MSG_VIDEO_RTP = 0x5211
    const val MSG_VIDEO_FEEDBACK = 0x5212

    const val CTRL_OFFER = 1
    const val CTRL_ANSWER = 2
    const val CTRL_STATE = 3
    const val CTRL_TRANSPORT_SIGNAL = 4

    const val DEFAULT_CLOCK_HZ = 90_000
    const val PLI_DEBOUNCE_MS = 800L
    const val FEEDBACK_INTERVAL_MS = 1_000L
}

enum class VideoCodec(
    val id: Int,
    val rtpPayloadType: Int,
    val mimeType: String,
    val label: String,
) {
    VP8(1, 96, "video/x-vnd.on2.vp8", "VP8"),
    H264(2, 97, "video/avc", "H.264"),
    ;

    companion object {
        fun fromId(id: Int): VideoCodec? = entries.firstOrNull { it.id == id }
        fun fromPayloadType(pt: Int): VideoCodec? = entries.firstOrNull { it.rtpPayloadType == pt }
    }
}

enum class VideoTransportKind(val id: Int) {
    RNS_LINK_RTP(1),
    WEBRTC_OPT_IN(2),
    ;

    companion object {
        fun fromId(id: Int): VideoTransportKind? = entries.firstOrNull { it.id == id }
    }
}

enum class VideoCallProfile(
    val id: Int,
    val shortLabel: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val bitrateBps: Int,
) {
    ECO_240P(1, "240p", 416, 240, 15, 180_000),
    BALANCED_360P(2, "360p", 640, 368, 20, 450_000),
    SHARP_480P(3, "480p", 848, 480, 24, 800_000),
    LAN_720P(4, "720p", 1280, 720, 24, 1_400_000),
    ;

    companion object {
        val DEFAULT: VideoCallProfile = BALANCED_360P
        fun fromId(id: Int): VideoCallProfile? = entries.firstOrNull { it.id == id }
    }
}

data class EncodedVideoFrame(
    val codec: VideoCodec,
    val data: ByteArray,
    val timestamp90kHz: Long,
    val isKeyFrame: Boolean,
    val rotationDeg: Int = 0,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EncodedVideoFrame) return false
        return codec == other.codec &&
            timestamp90kHz == other.timestamp90kHz &&
            isKeyFrame == other.isKeyFrame &&
            rotationDeg == other.rotationDeg &&
            data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var r = codec.hashCode()
        r = 31 * r + data.contentHashCode()
        r = 31 * r + timestamp90kHz.hashCode()
        r = 31 * r + isKeyFrame.hashCode()
        r = 31 * r + rotationDeg
        return r
    }
}

data class VideoFeedbackReport(
    val requestKeyFrame: Boolean,
    val lossPermille: Int,
    val receiverRttMs: Int,
    val suggestedBitrateKbps: Int,
    val lastAudioTsMs: Long,
)

sealed interface VideoControlMessage {
    data class Offer(
        val codecs: List<VideoCodec>,
        val transports: List<VideoTransportKind>,
        val initialVideoRequested: Boolean,
        val maxProfileId: Int,
        val maxPayloadBytes: Int,
    ) : VideoControlMessage

    data class Answer(
        val selectedCodec: VideoCodec?,
        val selectedTransport: VideoTransportKind,
        val videoAccepted: Boolean,
        val profileId: Int,
    ) : VideoControlMessage

    data class State(
        val sendingVideo: Boolean,
        val cameraMuted: Boolean,
        val rotationDeg: Int,
        val profileId: Int,
    ) : VideoControlMessage

    data class TransportSignal(
        val transport: VideoTransportKind,
        val payload: ByteArray,
    ) : VideoControlMessage {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is TransportSignal) return false
            return transport == other.transport && payload.contentEquals(other.payload)
        }

        override fun hashCode(): Int = 31 * transport.hashCode() + payload.contentHashCode()
    }
}

data class VideoCallSnapshot(
    val peerSupportsVideo: Boolean = false,
    val negotiatedCodec: VideoCodec? = null,
    val activeTransport: VideoTransportKind = VideoTransportKind.RNS_LINK_RTP,
    val remoteRequestedVideoOnRing: Boolean = false,
    val localVideoEnabled: Boolean = false,
    val remoteVideoEnabled: Boolean = false,
    val remoteRotationDeg: Int = 0,
    val activeProfile: VideoCallProfile = VideoCallProfile.DEFAULT,
    val videoBlockedReason: String = "",
    val isAudioFallbackActive: Boolean = false,
    val lossPermille: Int = 0,
    val estimatedBitrateKbps: Int = 0,
    val hasHadVideoInSession: Boolean = false,
    val remoteVideoWidth: Int = 0,
    val remoteVideoHeight: Int = 0,
    val localVideoWidth: Int = 0,
    val localVideoHeight: Int = 0,
)
