package fr.sakemaer.relais.reticulum.video

import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import android.util.Range
import fr.sakemaer.relais.reticulum.lxst.video.VideoCallProfile
import fr.sakemaer.relais.reticulum.lxst.video.VideoCodec

/**
 * Builds WebRTC-grade zero-B-frame Baseline `MediaFormat` candidates and selects
 * bounded Camera2 AE FPS ranges to keep real-time H.264/VP8 streams free of stalls.
 */
internal object AndroidVideoEncoderConfig {

    fun buildEncoderFormats(
        codec: VideoCodec,
        encW: Int,
        encH: Int,
        profile: VideoCallProfile,
    ): List<MediaFormat> = listOf(
        createFormat(
            codec = codec,
            encW = encW,
            encH = encH,
            profile = profile,
            includeBitrateMode = true,
            includeBaselineProfile = codec == VideoCodec.H264,
            includeZeroBFrames = codec == VideoCodec.H264,
            includeLowLatency = true,
        ),
        createFormat(
            codec = codec,
            encW = encW,
            encH = encH,
            profile = profile,
            includeBitrateMode = true,
            includeBaselineProfile = false,
            includeZeroBFrames = codec == VideoCodec.H264,
            includeLowLatency = false,
        ),
        createFormat(
            codec = codec,
            encW = encW,
            encH = encH,
            profile = profile,
            includeBitrateMode = false,
            includeBaselineProfile = false,
            includeZeroBFrames = false,
            includeLowLatency = false,
        ),
    )

    private fun createFormat(
        codec: VideoCodec,
        encW: Int,
        encH: Int,
        profile: VideoCallProfile,
        includeBitrateMode: Boolean,
        includeBaselineProfile: Boolean,
        includeZeroBFrames: Boolean,
        includeLowLatency: Boolean,
    ): MediaFormat = MediaFormat.createVideoFormat(codec.mimeType, encW, encH).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        setInteger(MediaFormat.KEY_BIT_RATE, profile.bitrateBps)
        setInteger(MediaFormat.KEY_FRAME_RATE, profile.fps)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        if (includeBitrateMode) {
            setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
        }
        if (includeBaselineProfile && codec == VideoCodec.H264) {
            setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
            setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel31)
        }
        if (includeZeroBFrames && codec == VideoCodec.H264 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            setInteger(MediaFormat.KEY_PREPEND_HEADER_TO_SYNC_FRAMES, 1)
        }
        if (includeLowLatency && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        }
    }

    fun chooseCameraFpsRange(
        available: Array<Range<Int>>?,
        targetFps: Int,
    ): Range<Int>? {
        if (available.isNullOrEmpty()) return null
        val bounded = available.filter { it.upper <= targetFps }
        return if (bounded.isNotEmpty()) {
            bounded.maxWithOrNull(compareBy<Range<Int>> { it.upper }.thenBy { it.lower })
        } else {
            available.minWithOrNull(compareBy<Range<Int>> { it.upper }.thenBy { it.lower })
        }
    }
}
