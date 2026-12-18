package fr.sakemaer.relais.reticulum.video.domain

import fr.sakemaer.relais.reticulum.lxst.video.VideoCodec

data class MediaCodecDescriptor(
    val name: String,
    val mimeType: String,
    val isEncoder: Boolean,
    val isHardwareAccelerated: Boolean,
)

/**
 * Pure policy ranking platform `MediaCodec` implementations:
 * prefers H.264 hardware, then VP8 hardware, then VP8 software (`c2.android.vp8.*`),
 * ensuring guaranteed cross-platform VP8 interoperability plus H.264 battery savings.
 */
object AndroidVideoCodecDecision {

    fun supportedOutboundCodecs(descriptors: List<MediaCodecDescriptor>): List<VideoCodec> {
        val out = ArrayList<VideoCodec>(2)
        if (pickEncoderName(descriptors, VideoCodec.H264) != null) out += VideoCodec.H264
        if (pickEncoderName(descriptors, VideoCodec.VP8) != null) out += VideoCodec.VP8
        return out
    }

    fun pickEncoderName(
        descriptors: List<MediaCodecDescriptor>,
        codec: VideoCodec,
    ): String? {
        val candidates = descriptors.filter {
            it.isEncoder && it.mimeType.equals(codec.mimeType, ignoreCase = true)
        }
        return candidates.firstOrNull { it.isHardwareAccelerated }?.name
            ?: candidates.firstOrNull()?.name
    }

    fun pickDecoderName(
        descriptors: List<MediaCodecDescriptor>,
        codec: VideoCodec,
    ): String? {
        val candidates = descriptors.filter {
            !it.isEncoder && it.mimeType.equals(codec.mimeType, ignoreCase = true)
        }
        return candidates.firstOrNull { it.isHardwareAccelerated }?.name
            ?: candidates.firstOrNull()?.name
    }

    fun pickSoftwareDecoderName(
        descriptors: List<MediaCodecDescriptor>,
        codec: VideoCodec,
    ): String? = descriptors.firstOrNull {
        !it.isEncoder && !it.isHardwareAccelerated && it.mimeType.equals(codec.mimeType, ignoreCase = true)
    }?.name
}
