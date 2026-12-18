package fr.sakemaer.relais.reticulum.video

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import fr.sakemaer.relais.reticulum.lxst.video.VideoCodec
import fr.sakemaer.relais.reticulum.video.domain.AndroidVideoCodecDecision
import fr.sakemaer.relais.reticulum.video.domain.MediaCodecDescriptor

/**
 * Inspects Android [MediaCodecList] to select hardware/software encoders & decoders
 * without bundling any native video codec binary.
 */
object AndroidVideoCodecSelector {

    fun queryDescriptors(): List<MediaCodecDescriptor> {
        val infos = runCatching { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos }.getOrNull()
            ?: return emptyList()
        val out = ArrayList<MediaCodecDescriptor>(infos.size * 2)
        for (info in infos) {
            if (isAlias(info)) continue
            val hw = isHardwareAccelerated(info)
            for (mime in info.supportedTypes) {
                if (mime.equals(VideoCodec.H264.mimeType, ignoreCase = true) ||
                    mime.equals(VideoCodec.VP8.mimeType, ignoreCase = true)
                ) {
                    out += MediaCodecDescriptor(
                        name = info.name,
                        mimeType = mime,
                        isEncoder = info.isEncoder,
                        isHardwareAccelerated = hw,
                    )
                }
            }
        }
        return out
    }

    fun supportedOutboundCodecs(): List<VideoCodec> =
        AndroidVideoCodecDecision.supportedOutboundCodecs(queryDescriptors())

    fun pickEncoderName(codec: VideoCodec): String? =
        AndroidVideoCodecDecision.pickEncoderName(queryDescriptors(), codec)

    fun pickDecoderName(codec: VideoCodec): String? =
        AndroidVideoCodecDecision.pickDecoderName(queryDescriptors(), codec)

    fun pickSoftwareDecoderName(codec: VideoCodec): String? =
        AndroidVideoCodecDecision.pickSoftwareDecoderName(queryDescriptors(), codec)

    private fun isAlias(info: MediaCodecInfo): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && info.isAlias

    private fun isHardwareAccelerated(info: MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            info.isHardwareAccelerated
        } else {
            val lower = info.name.lowercase()
            !lower.startsWith("omx.google.") && !lower.startsWith("c2.android.")
        }
}
