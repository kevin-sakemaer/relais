package fr.sakemaer.relais.features.media.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.UUID
import kotlin.coroutines.resume

/**
 * Compresses user-selected videos into H.264/AAC MP4 (up to 64 MiB, 1080p for <= 30s) via Media3 Transformer.
 */
object VideoTranscoder {

    const val MAX_VIDEO_MEDIA_BYTES = 64 * 1024 * 1024
    const val FAST_PATH_MAX_BYTES = 16L * 1024L * 1024L

    fun chooseTargetHeight(durationMs: Long): Int = when {
        durationMs <= 30_000L -> 1080
        durationMs <= 120_000L -> 720
        else -> 480
    }

    suspend fun transcodeToCompactMp4(
        context: Context,
        inputUri: Uri,
    ): PreparedMediaResult? {
        val appContext = context.applicationContext
        val origName = RelaisMediaHelper.readFileName(appContext, inputUri, "video.mp4")
            .substringBeforeLast('.') + ".mp4"

        // If already MP4 and <= FAST_PATH_MAX_BYTES (16 MiB), fast-path without re-encoding
        val directSize = querySize(appContext, inputUri)
        val mime = appContext.contentResolver.getType(inputUri).orEmpty()
        if (directSize in 1..FAST_PATH_MAX_BYTES && mime.equals("video/mp4", ignoreCase = true)) {
            val raw = appContext.contentResolver.openInputStream(inputUri)?.use { it.readBytes() }
            if (raw != null && raw.size <= FAST_PATH_MAX_BYTES) {
                val tmp = File(appContext.cacheDir, "tmp_${UUID.randomUUID()}.mp4").apply { writeBytes(raw) }
                val (dur, _) = RelaisMediaHelper.extractVideoDurationAndThumb(tmp)
                tmp.delete()
                return PreparedMediaResult(raw, origName, "video/mp4", dur)
            }
        }

        val outFile = File(appContext.cacheDir, "tx_${UUID.randomUUID()}.mp4")
        val durationMs = queryDurationMs(appContext, inputUri).coerceAtLeast(3_000L)
        val initialHeight = chooseTargetHeight(durationMs)

        var ok = runTranscode(appContext, inputUri, outFile, initialHeight)
        val tooBig = outFile.isFile && outFile.length() > MAX_VIDEO_MEDIA_BYTES
        if ((!ok || tooBig) && initialHeight > 480) {
            outFile.delete()
            ok = runTranscode(appContext, inputUri, outFile, 480)
        }

        if (!ok || !outFile.isFile || outFile.length() !in 1L..MAX_VIDEO_MEDIA_BYTES) {
            outFile.delete()
            return null
        }

        return try {
            val bytes = outFile.readBytes()
            val (dur, _) = RelaisMediaHelper.extractVideoDurationAndThumb(outFile)
            PreparedMediaResult(bytes, origName, "video/mp4", dur)
        } finally {
            outFile.delete()
        }
    }

    @OptIn(UnstableApi::class)
    private suspend fun runTranscode(
        appContext: Context,
        inputUri: Uri,
        outFile: File,
        maxHeight: Int,
    ): Boolean = suspendCancellableCoroutine { cont ->
        val mainHandler = Handler(Looper.getMainLooper())
        mainHandler.post {
            val transformer = Transformer.Builder(appContext)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(
                    object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            if (cont.isActive) cont.resume(true)
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException,
                        ) {
                            if (cont.isActive) cont.resume(false)
                        }
                    },
                )
                .build()

            val edited = EditedMediaItem.Builder(MediaItem.fromUri(inputUri))
                .setEffects(
                    Effects(
                        emptyList(),
                        listOf(Presentation.createForHeight(maxHeight)),
                    ),
                )
                .build()

            runCatching {
                transformer.start(edited, outFile.absolutePath)
            }.onFailure {
                if (cont.isActive) cont.resume(false)
            }

            cont.invokeOnCancellation {
                mainHandler.post { runCatching { transformer.cancel() } }
            }
        }
    }

    private fun querySize(context: Context, uri: Uri): Long {
        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
            if (afd.length > 0) return afd.length
        }
        return -1L
    }

    private fun queryDurationMs(context: Context, uri: Uri): Long {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(context, uri)
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { mmr.release() }
        }
    }
}
