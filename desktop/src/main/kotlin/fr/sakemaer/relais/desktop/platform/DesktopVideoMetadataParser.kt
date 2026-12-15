package fr.sakemaer.relais.desktop.platform

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Locale

internal data class DesktopVideoMetadata(
    val durationMs: Long,
    val hasAudio: Boolean,
    val fps: Double,
)

internal data class PamFrame(
    val width: Int,
    val height: Int,
    val rgbaBytes: ByteArray,
)

internal object DesktopVideoMetadataParser {

    fun parseFfprobeOutput(stdout: String, fallbackDurationMs: Long = 0L): DesktopVideoMetadata {
        var durationSec = 0.0
        var hasAudio = false
        var parsedFps = 0.0
        for (rawLine in stdout.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val key = line.substring(0, eq).trim()
            val value = line.substring(eq + 1).trim()
            when (key) {
                "codec_type" -> if (value.equals("audio", ignoreCase = true)) hasAudio = true
                "duration" -> {
                    val d = value.toDoubleOrNull()
                    if (d != null && d.isFinite() && d > durationSec) durationSec = d
                }
                "avg_frame_rate", "r_frame_rate" -> {
                    val fps = parseFraction(value)
                    if (fps != null && fps > 0.0 && parsedFps <= 0.0) parsedFps = fps
                }
            }
        }
        val effectiveDurationMs = if (durationSec > 0.0) (durationSec * 1000.0).toLong() else fallbackDurationMs.coerceAtLeast(0L)
        val clampedFps = if (parsedFps > 0.0) minOf(parsedFps, 30.0).coerceIn(10.0, 30.0) else 30.0
        return DesktopVideoMetadata(durationMs = effectiveDurationMs, hasAudio = hasAudio, fps = clampedFps)
    }

    private fun parseFraction(raw: String): Double? {
        if (raw.contains('/')) {
            val parts = raw.split('/')
            if (parts.size != 2) return null
            val num = parts[0].toDoubleOrNull() ?: return null
            val den = parts[1].toDoubleOrNull() ?: return null
            return if (den > 0.0 && num >= 0.0) num / den else null
        }
        return raw.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }
    }

    fun buildFfprobeCommand(filePath: String): List<String> = listOf(
        "ffprobe", "-v", "error",
        "-show_entries", "format=duration:stream=codec_type,avg_frame_rate,r_frame_rate",
        "-of", "default=noprint_wrappers=1",
        filePath,
    )

    fun buildVideoDecodeCommand(
        filePath: String,
        startSec: Double,
        targetFps: Double,
        maxLongEdge: Int = 960,
    ): List<String> {
        val ss = String.format(Locale.ROOT, "%.3f", startSec.coerceAtLeast(0.0))
        val fpsArg = String.format(Locale.ROOT, "%.3f", targetFps.coerceIn(10.0, 30.0))
        val vf = "fps=$fpsArg,scale='if(gte(iw,ih),min($maxLongEdge,iw),-2)':'if(gte(iw,ih),-2,min($maxLongEdge,ih))'"
        return listOf(
            "ffmpeg", "-nostdin", "-loglevel", "error",
            "-ss", ss,
            "-i", filePath,
            "-an",
            "-vf", vf,
            "-pix_fmt", "rgba",
            "-vcodec", "pam",
            "-f", "image2pipe",
            "pipe:1",
        )
    }

    fun buildAudioDecodeCommand(filePath: String, startSec: Double): List<String> {
        val ss = String.format(Locale.ROOT, "%.3f", startSec.coerceAtLeast(0.0))
        return listOf(
            "ffmpeg", "-nostdin", "-loglevel", "error",
            "-ss", ss,
            "-i", filePath,
            "-vn",
            "-ac", "2",
            "-ar", "48000",
            "-f", "s16le",
            "pipe:1",
        )
    }
}

internal object PamFrameReader {

    fun readNextFrame(input: InputStream): PamFrame? {
        val magic = readHeaderLine(input) ?: return null
        if (magic != "P7") return null
        var width = 0
        var height = 0
        var depth = 0
        var sawEndHdr = false
        while (true) {
            val line = readHeaderLine(input) ?: return null
            if (line == "ENDHDR") {
                sawEndHdr = true
                break
            }
            val sp = line.indexOf(' ')
            if (sp <= 0) continue
            val key = line.substring(0, sp)
            val value = line.substring(sp + 1).trim()
            when (key) {
                "WIDTH" -> width = value.toIntOrNull() ?: 0
                "HEIGHT" -> height = value.toIntOrNull() ?: 0
                "DEPTH" -> depth = value.toIntOrNull() ?: 0
            }
        }
        if (!sawEndHdr || width !in 1..4096 || height !in 1..4096 || depth != 4) return null
        val byteCountLong = width.toLong() * height.toLong() * 4L
        if (byteCountLong <= 0L || byteCountLong > 64L * 1024L * 1024L) return null
        val pixels = ByteArray(byteCountLong.toInt())
        var offset = 0
        while (offset < pixels.size) {
            val n = input.read(pixels, offset, pixels.size - offset)
            if (n <= 0) return null
            offset += n
        }
        return PamFrame(width = width, height = height, rgbaBytes = pixels)
    }

    private fun readHeaderLine(input: InputStream): String? {
        val out = ByteArrayOutputStream(32)
        while (true) {
            val b = input.read()
            if (b < 0) return if (out.size() == 0) null else String(out.toByteArray(), Charsets.US_ASCII).trim()
            if (b == '\n'.code) return String(out.toByteArray(), Charsets.US_ASCII).trim()
            if (b != '\r'.code) {
                if (out.size() >= 256) return null
                out.write(b)
            }
        }
    }
}
