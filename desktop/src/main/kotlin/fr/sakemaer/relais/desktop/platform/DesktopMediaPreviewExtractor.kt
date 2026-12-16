package fr.sakemaer.relais.desktop.platform

import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.features.media.domain.MediaPreviewMetadata
import java.io.ByteArrayInputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

internal data class ExtractedDesktopMediaPreview(
    val durationMs: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val thumbJpegBytes: ByteArray? = null,
)

internal object DesktopMediaPreviewExtractor {

    fun extractVideoPreview(videoFile: File, tempDir: File): ExtractedDesktopMediaPreview {
        if (!videoFile.isFile || videoFile.length() <= 0L) return ExtractedDesktopMediaPreview()
        tempDir.mkdirs()
        val tmpFrame = File(tempDir, "vthumb_out_${UUID.randomUUID().toString().take(8)}.jpg")
        try {
            val durMs = probeVideoDurationMs(videoFile)
            val ok = runCatching {
                val maxDim = MediaPreviewMetadata.THUMB_MAX_DIM_PX
                val proc = ProcessBuilder(
                    "ffmpeg", "-y", "-loglevel", "error",
                    "-i", videoFile.absolutePath,
                    "-vf", "scale='min($maxDim,iw)':'min($maxDim,ih)':force_original_aspect_ratio=decrease",
                    "-frames:v", "1", "-q:v", "4",
                    tmpFrame.absolutePath,
                ).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
                val finished = proc.waitFor(4, TimeUnit.SECONDS)
                if (!finished) {
                    proc.destroyForcibly()
                    false
                } else {
                    proc.exitValue() == 0 && tmpFrame.isFile && tmpFrame.length() > 0L
                }
            }.getOrDefault(false)
            if (!ok) return ExtractedDesktopMediaPreview(durationMs = durMs)
            val jpegBytes = runCatching { tmpFrame.readBytes() }.getOrNull() ?: return ExtractedDesktopMediaPreview(durationMs = durMs)
            val (w, h) = readImageDimensions(jpegBytes)
            return ExtractedDesktopMediaPreview(
                durationMs = durMs,
                width = w,
                height = h,
                thumbJpegBytes = jpegBytes,
            )
        } finally {
            runCatching { tmpFrame.delete() }
        }
    }

    private fun probeVideoDurationMs(videoFile: File): Long = runCatching {
        val proc = ProcessBuilder(
            "ffprobe", "-v", "error",
            "-show_entries", "format=duration",
            "-of", "default=noprint_wrappers=1:nokey=1",
            videoFile.absolutePath,
        ).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val finished = proc.waitFor(2, TimeUnit.SECONDS)
        if (!finished) {
            proc.destroyForcibly()
            return@runCatching 0L
        }
        if (proc.exitValue() != 0) return@runCatching 0L
        val raw = proc.inputStream.bufferedReader().readText().trim().toDoubleOrNull() ?: return@runCatching 0L
        (raw * 1000.0).toLong().coerceAtLeast(0L)
    }.getOrDefault(0L)

    fun readImageDimensions(imageBytes: ByteArray): Pair<Int, Int> {
        if (imageBytes.isEmpty()) return 0 to 0
        return runCatching {
            ImageIO.createImageInputStream(ByteArrayInputStream(imageBytes))?.use { iis ->
                val readers = ImageIO.getImageReaders(iis)
                if (!readers.hasNext()) return@runCatching 0 to 0
                val reader = readers.next()
                try {
                    reader.setInput(iis, true, true)
                    val w = reader.getWidth(0)
                    val h = reader.getHeight(0)
                    if (w > 0 && h > 0) w to h else 0 to 0
                } finally {
                    reader.dispose()
                }
            } ?: (0 to 0)
        }.getOrDefault(0 to 0)
    }

    fun backfillMissingVideoPreviews(messagesDao: DesktopMessagesDao, vault: DesktopVault): Int {
        val pending = messagesDao.listVideosMissingPreview()
        if (pending.isEmpty()) return 0
        DesktopOsPaths.ensurePrivateDir(vault.dirs.exportCacheDir, vault.dirs.os)
        var updatedCount = 0
        for ((hash, vaultName, curDur) in pending) {
            val tmpVideo = File(vault.dirs.exportCacheDir, "vbf_${UUID.randomUUID().toString().take(8)}.mp4")
            try {
                if (!vault.exportAttachmentToFile(vaultName, tmpVideo)) continue
                val preview = extractVideoPreview(tmpVideo, vault.dirs.exportCacheDir)
                preview.thumbJpegBytes?.let { bytes ->
                    if (vault.readThumbnailBytes(vaultName) == null) {
                        vault.saveThumbnailBytes(vaultName, bytes)
                    }
                }
                val metaJson = MediaPreviewMetadata.encode(preview.width, preview.height)
                if (metaJson.isNotEmpty() || (curDur <= 0L && preview.durationMs > 0L)) {
                    messagesDao.updateMediaPreviewMetadata(
                        messageHash = hash,
                        metadataJson = metaJson,
                        durationMs = if (curDur <= 0L) preview.durationMs else curDur,
                    )
                    updatedCount++
                }
            } finally {
                runCatching { tmpVideo.delete() }
            }
        }
        return updatedCount
    }
}
