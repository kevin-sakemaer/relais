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
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import fr.sakemaer.relais.features.media.domain.EffectiveMediaProfile
import fr.sakemaer.relais.features.media.domain.MediaQualityMode
import fr.sakemaer.relais.features.media.domain.MediaQualityPolicy
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.UUID
import kotlin.coroutines.resume

/**
 * Compresses user-selected videos into H.264/AAC MP4 according to [EffectiveMediaProfile] via Media3 Transformer.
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
        profile: EffectiveMediaProfile = MediaQualityPolicy.resolveProfile(MediaQualityMode.AUTO, null, emptyList()),
    ): PreparedMediaResult? {
        if (!profile.videoEnabled) return null
        val appContext = context.applicationContext
        val origName = RelaisMediaHelper.readFileName(appContext, inputUri, "video.mp4")
            .substringBeforeLast('.') + ".mp4"

        val fastPathCap = profile.videoFastPathMaxBytes.coerceAtMost(profile.videoMaxBytes)
        val directSize = querySize(appContext, inputUri)
        val mime = appContext.contentResolver.getType(inputUri).orEmpty()
        if (fastPathCap > 0L && directSize in 1..fastPathCap && mime.equals("video/mp4", ignoreCase = true)) {
            val raw = appContext.contentResolver.openInputStream(inputUri)?.use { it.readBytes() }
            if (raw != null && raw.size.toLong() <= fastPathCap) {
                val tmp = File(appContext.cacheDir, "tmp_${UUID.randomUUID()}.mp4").apply { writeBytes(raw) }
                val (dur, _) = RelaisMediaHelper.extractVideoDurationAndThumb(tmp)
                tmp.delete()
                return PreparedMediaResult(raw, origName, "video/mp4", dur)
            }
        }

        val outFile = File(appContext.cacheDir, "tx_${UUID.randomUUID()}.mp4")
        val (durationMs, sourceHeight) = queryVideoMetadata(appContext, inputUri)
        return transcodeSourceToFile(
            appContext = appContext,
            inputUri = inputUri,
            origName = origName,
            durationMs = durationMs,
            sourceHeight = sourceHeight,
            outFile = outFile,
            profile = profile,
        )
    }

    suspend fun transcodeFileToProfile(
        context: Context,
        inputFile: File,
        origName: String,
        profile: EffectiveMediaProfile,
    ): PreparedMediaResult? {
        if (!profile.videoEnabled || !inputFile.isFile) return null
        val appContext = context.applicationContext
        val inputUri = Uri.fromFile(inputFile)
        val outFile = File(appContext.cacheDir, "tx_grp_${UUID.randomUUID()}.mp4")
        val (durationMs, sourceHeight) = queryVideoMetadata(appContext, inputUri)
        return transcodeSourceToFile(
            appContext = appContext,
            inputUri = inputUri,
            origName = origName.substringBeforeLast('.') + ".mp4",
            durationMs = durationMs,
            sourceHeight = sourceHeight,
            outFile = outFile,
            profile = profile,
        )
    }

    private suspend fun transcodeSourceToFile(
        appContext: Context,
        inputUri: Uri,
        origName: String,
        durationMs: Long,
        sourceHeight: Int,
        outFile: File,
        profile: EffectiveMediaProfile,
    ): PreparedMediaResult? {
        val initialHeight = MediaQualityPolicy.resolveVideoTargetHeight(
            profile = profile,
            sourceHeightPx = sourceHeight,
            durationMs = durationMs.coerceAtLeast(3_000L),
        ).coerceAtLeast(240)

        var ok = runTranscode(appContext, inputUri, outFile, initialHeight, profile.videoBitrateBps)
        val tooBig = outFile.isFile && outFile.length() > profile.videoMaxBytes
        if ((!ok || tooBig) && initialHeight > 480) {
            outFile.delete()
            ok = runTranscode(appContext, inputUri, outFile, 480, minOf(profile.videoBitrateBps, 1_500_000))
        }

        if (!ok || !outFile.isFile || outFile.length() !in 1L..profile.videoMaxBytes) {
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
        targetBitrateBps: Int,
    ): Boolean = suspendCancellableCoroutine { cont ->
        val mainHandler = Handler(Looper.getMainLooper())
        mainHandler.post {
            val encoderFactory = DefaultEncoderFactory.Builder(appContext)
                .setRequestedVideoEncoderSettings(
                    VideoEncoderSettings.Builder().setBitrate(targetBitrateBps).build(),
                )
                .setEnableFallback(true)
                .build()
            val transformer = Transformer.Builder(appContext)
                .setEncoderFactory(encoderFactory)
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

    private fun queryVideoMetadata(context: Context, uri: Uri): Pair<Long, Int> {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(context, uri)
            val dur = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val w = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val visualHeight = if (rot == 90 || rot == 270) w else h
            dur to visualHeight
        } catch (_: Exception) {
            0L to 0
        } finally {
            runCatching { mmr.release() }
        }
    }
}
