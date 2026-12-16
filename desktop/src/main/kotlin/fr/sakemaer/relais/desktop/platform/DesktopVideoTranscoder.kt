package fr.sakemaer.relais.desktop.platform

import fr.sakemaer.relais.features.media.domain.EffectiveMediaProfile
import fr.sakemaer.relais.features.media.domain.MediaQualityPolicy
import fr.sakemaer.relais.features.media.domain.MediaQualityTier
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

internal object DesktopVideoTranscoder {

    private val ffmpegPresent: Boolean by lazy {
        runCatching {
            val proc = ProcessBuilder("ffmpeg", "-version")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            proc.waitFor(3, TimeUnit.SECONDS) && proc.exitValue() == 0
        }.getOrDefault(false)
    }

    fun isFfmpegAvailable(): Boolean = ffmpegPresent

    data class TranscodeOutcome(
        val file: File,
        val isTempFile: Boolean,
    )

    fun transcodeIfNeeded(
        sourceFile: File,
        profile: EffectiveMediaProfile,
        tempDir: File,
        ffmpegChecker: () -> Boolean = ::isFfmpegAvailable,
    ): TranscodeOutcome? {
        if (!profile.videoEnabled || !sourceFile.isFile) return null
        val size = sourceFile.length()
        val fastCap = profile.videoFastPathMaxBytes.coerceAtMost(profile.videoMaxBytes)
        if (sourceFile.extension.equals("mp4", ignoreCase = true) && size in 1L..fastCap) {
            return TranscodeOutcome(sourceFile, isTempFile = false)
        }
        val shouldTranscode = profile.tier != MediaQualityTier.ULTRA_4K || !sourceFile.extension.equals("mp4", ignoreCase = true)
        if (shouldTranscode && ffmpegChecker()) {
            tempDir.mkdirs()
            val outFile = File(tempDir, "tx_${UUID.randomUUID().toString().take(8)}.mp4")
            val targetH = MediaQualityPolicy.resolveVideoTargetHeight(profile, sourceHeightPx = 0, durationMs = 0L).coerceAtLeast(240)
            val bitrateKbps = (profile.videoBitrateBps / 1000).coerceAtLeast(300)
            val ok = runCatching {
                val proc = ProcessBuilder(
                    "ffmpeg", "-y", "-loglevel", "error",
                    "-i", sourceFile.absolutePath,
                    "-vf", "scale=-2:'min($targetH,ih)'",
                    "-c:v", "libx264", "-preset", "veryfast", "-b:v", "${bitrateKbps}k", "-maxrate", "${bitrateKbps}k", "-bufsize", "${bitrateKbps * 2}k",
                    "-pix_fmt", "yuv420p", "-movflags", "+faststart",
                    "-c:a", "aac", "-b:a", "128k",
                    outFile.absolutePath,
                ).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
                proc.waitFor(180, TimeUnit.SECONDS) && proc.exitValue() == 0
            }.getOrDefault(false)
            if (ok && outFile.isFile && outFile.length() in 1L..profile.videoMaxBytes) {
                return TranscodeOutcome(outFile, isTempFile = true)
            }
            runCatching { outFile.delete() }
        }
        return if (size in 1L..profile.videoMaxBytes) TranscodeOutcome(sourceFile, isTempFile = false) else null
    }
}
