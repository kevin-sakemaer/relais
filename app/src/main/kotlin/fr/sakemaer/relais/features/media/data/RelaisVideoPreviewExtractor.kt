package fr.sakemaer.relais.features.media.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import fr.sakemaer.relais.data.db.RelaisDatabase
import fr.sakemaer.relais.features.media.domain.MediaPreviewMetadata
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

data class ExtractedVideoPreview(
    val durationMs: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val thumbJpegBytes: ByteArray? = null,
)

internal object RelaisVideoPreviewExtractor {

    private val backfilledOnce = AtomicBoolean(false)

    fun extractFromFile(file: File): ExtractedVideoPreview {
        if (!file.isFile) return ExtractedVideoPreview()
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(file.absolutePath)
            extractFromRetriever(mmr)
        } catch (_: Exception) {
            ExtractedVideoPreview()
        } finally {
            runCatching { mmr.release() }
        }
    }

    fun extractFromUri(context: Context, uri: Uri): ExtractedVideoPreview {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(context, uri)
            extractFromRetriever(mmr)
        } catch (_: Exception) {
            ExtractedVideoPreview()
        } finally {
            runCatching { mmr.release() }
        }
    }

    private fun extractFromRetriever(mmr: MediaMetadataRetriever): ExtractedVideoPreview {
        val durMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        val rawW = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val rawH = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        val rot = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        val rotated = (rot % 180) != 0
        var metaW = if (rotated) rawH else rawW
        var metaH = if (rotated) rawW else rawH

        val frame: Bitmap? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            mmr.getScaledFrameAtTime(
                0L,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                MediaPreviewMetadata.THUMB_MAX_DIM_PX,
                MediaPreviewMetadata.THUMB_MAX_DIM_PX,
            )
        } else {
            val full = mmr.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            full?.let { bmp ->
                val (tw, th) = MediaPreviewMetadata.resolveScaledThumbSize(bmp.width, bmp.height)
                if (tw > 0 && th > 0 && (tw != bmp.width || th != bmp.height)) {
                    Bitmap.createScaledBitmap(bmp, tw, th, true).also { bmp.recycle() }
                } else {
                    bmp
                }
            }
        }
        val thumbBytes = frame?.let { bmp ->
            if (bmp.width > 0 && bmp.height > 0) {
                metaW = bmp.width
                metaH = bmp.height
            }
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, MediaPreviewMetadata.THUMB_JPEG_QUALITY, out)
            bmp.recycle()
            out.toByteArray()
        }
        return ExtractedVideoPreview(
            durationMs = durMs,
            width = metaW,
            height = metaH,
            thumbJpegBytes = thumbBytes,
        )
    }

    fun readImageDimensions(bytes: ByteArray): Pair<Int, Int> {
        if (bytes.isEmpty()) return 0 to 0
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }
        val w = opts.outWidth
        val h = opts.outHeight
        if (w <= 0 || h <= 0) return 0 to 0
        val orientation = runCatching {
            ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val rotated = orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            orientation == ExifInterface.ORIENTATION_TRANSVERSE
        return if (rotated) h to w else w to h
    }

    fun backfillMissingVideoPreviews(context: Context, db: RelaisDatabase): Int {
        if (!backfilledOnce.compareAndSet(false, true)) return 0
        if (!db.vault.isUserUnlocked()) {
            backfilledOnce.set(false)
            return 0
        }
        val pending = ArrayList<Triple<String, String, Long>>()
        db.readableDatabase.rawQuery(
            "SELECT message_hash, attachment_path, media_duration_ms FROM messages WHERE message_kind = 'VIDEO' AND attachment_path != '' AND (enc_metadata_json IS NULL OR enc_metadata_json = '') LIMIT 64",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                pending += Triple(c.getString(0), c.getString(1), c.getLong(2))
            }
        }
        if (pending.isEmpty()) return 0
        var updatedCount = 0
        for ((hash, attPath, curDur) in pending) {
            val tmp = runCatching { File.createTempFile("relais_bf_", ".mp4", context.cacheDir) }.getOrNull() ?: continue
            try {
                if (!db.vault.attachments.exportDecryptedToTempFile(attPath, tmp)) continue
                val preview = extractFromFile(tmp)
                preview.thumbJpegBytes?.let { bytes ->
                    if (db.vault.attachments.readThumbnailBytes(attPath) == null) {
                        db.vault.attachments.storeThumbnailBytes(attPath, bytes)
                    }
                }
                val encodedMeta = MediaPreviewMetadata.encode(preview.width, preview.height)
                if (encodedMeta.isNotEmpty()) {
                    val encMeta = db.vault.encryptText(encodedMeta) ?: continue
                    val cv = ContentValues().apply {
                        put("enc_metadata_json", encMeta)
                        if (curDur <= 0L && preview.durationMs > 0L) put("media_duration_ms", preview.durationMs)
                    }
                    updatedCount += db.writableDatabase.update("messages", cv, "message_hash = ?", arrayOf(hash))
                }
            } finally {
                runCatching { tmp.delete() }
            }
        }
        if (updatedCount > 0) db.notifyChanged("messages")
        return updatedCount
    }
}
