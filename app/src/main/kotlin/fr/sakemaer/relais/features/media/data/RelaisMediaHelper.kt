package fr.sakemaer.relais.features.media.data

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.media.ExifStripper
import fr.sakemaer.relais.R
import fr.sakemaer.relais.data.db.RelaisVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

data class PreparedMediaResult(
    val bytes: ByteArray,
    val fileName: String,
    val mimeType: String,
    val durationMs: Long = 0L,
)

data class PreparedStreamedMedia(
    val vaultPath: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val headerSniff: ByteArray,
    val durationMs: Long = 0L,
)

object RelaisMediaHelper {

    const val MAX_MESH_MEDIA_BYTES = 8 * 1024 * 1024
    const val MAX_ARBITRARY_FILE_BYTES = LxmfAttachmentsCodec.MAX_FILE_ATTACHMENT_BYTES
    private const val MIN_FREE_DISK_HEADROOM = 64L * 1024L * 1024L

    fun hasSufficientSpace(dir: File, requiredBytes: Long, minHeadroomBytes: Long = MIN_FREE_DISK_HEADROOM): Boolean =
        dir.usableSpace >= requiredBytes.coerceAtLeast(0L) + minHeadroomBytes

    fun readFileName(context: Context, uri: Uri, fallback: String): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val n = c.getString(0)?.trim()
                if (!n.isNullOrEmpty()) return n
            }
        }
        return fallback
    }

    fun prepareImage(
        context: Context,
        uri: Uri,
        maxDimPx: Int = 1600,
        quality: Int = 82,
    ): PreparedMediaResult? {
        val raw = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        val stripped = ExifStripper.stripAndResize(raw, maxDimPx = maxDimPx, quality = quality) ?: return null
        val origName = readFileName(context, uri, "photo.jpg").substringBeforeLast('.')
        return PreparedMediaResult(
            bytes = stripped.bytes,
            fileName = "$origName.${stripped.formatExt}",
            mimeType = "image/${stripped.formatExt}",
        )
    }

    fun readFileSize(context: Context, uri: Uri): Long? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }
    }.getOrNull()

    fun prepareArbitraryFile(
        context: Context,
        uri: Uri,
        maxBytes: Long = MAX_ARBITRARY_FILE_BYTES.toLong(),
    ): PreparedMediaResult? {
        val declaredSize = readFileSize(context, uri)
        if (declaredSize != null && declaredSize > maxBytes) return null
        val name = readFileName(context, uri, "file.bin")
        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
        val initialCap = declaredSize?.toInt()?.coerceIn(4096, 1024 * 1024) ?: 8192
        val raw = context.contentResolver.openInputStream(uri)?.use { input ->
            val chunk = ByteArray(8192)
            val out = ByteArrayOutputStream(initialCap)
            var total = 0L
            while (true) {
                val n = input.read(chunk)
                if (n <= 0) break
                total += n
                if (total > maxBytes) return null
                out.write(chunk, 0, n)
            }
            out.toByteArray()
        } ?: return null
        return PreparedMediaResult(bytes = raw, fileName = name, mimeType = mime)
    }

    fun prepareFileStreamToVault(
        context: Context,
        uri: Uri,
        vault: RelaisVault,
        maxBytes: Long = MAX_ARBITRARY_FILE_BYTES.toLong(),
    ): PreparedStreamedMedia? {
        val declaredSize = readFileSize(context, uri)
        if (declaredSize != null && declaredSize > maxBytes) return null
        if (!hasSufficientSpace(context.filesDir, declaredSize ?: 0L)) return null
        val name = readFileName(context, uri, "file.bin")
        val mime = context.contentResolver.getType(uri) ?: LxmfAttachmentsCodec.guessMimeForFileName(name)
        val ext = name.substringAfterLast('.', "bin").lowercase()
        val sniff = ByteArrayOutputStream(32)
        var totalRead = 0L
        var storedPath: String? = null
        val ok = runCatching {
            context.contentResolver.openInputStream(uri)?.use { rawIn ->
                val bounded = object : java.io.FilterInputStream(rawIn) {
                    override fun read(): Int {
                        val b = super.read()
                        if (b >= 0) {
                            totalRead++
                            if (totalRead > maxBytes) throw java.io.IOException("Size exceeds limit")
                            if (sniff.size() < 32) sniff.write(b)
                        }
                        return b
                    }

                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        val n = super.read(b, off, len)
                        if (n > 0) {
                            totalRead += n
                            if (totalRead > maxBytes) throw java.io.IOException("Size exceeds limit")
                            val rem = 32 - sniff.size()
                            if (rem > 0) sniff.write(b, off, minOf(n, rem))
                        }
                        return n
                    }
                }
                storedPath = vault.attachments.storeStream(ext, bounded)
            }
            !storedPath.isNullOrBlank() && totalRead in 1L..maxBytes
        }.getOrDefault(false)
        if (!ok) {
            storedPath?.let { path -> runCatching { vault.attachments.deleteFile(path) } }
            return null
        }
        val durMs = if (mime.lowercase().startsWith("video/") || LxmfAttachmentsCodec.isVideoFileName(name)) {
            runCatching {
                val mmr = MediaMetadataRetriever()
                try {
                    mmr.setDataSource(context, uri)
                    mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                } finally {
                    runCatching { mmr.release() }
                }
            }.getOrDefault(0L)
        } else 0L
        return PreparedStreamedMedia(storedPath!!, name, mime, totalRead, sniff.toByteArray(), durMs)
    }

    fun extractVideoDurationAndThumb(file: File): Pair<Long, ByteArray?> {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(file.absolutePath)
            val durMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val frame = mmr.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            val thumbBytes = frame?.let { bmp ->
                val out = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, 70, out)
                bmp.recycle()
                out.toByteArray()
            }
            durMs to thumbBytes
        } catch (_: Exception) {
            0L to null
        } finally {
            runCatching { mmr.release() }
        }
    }

    fun resolveOpenMimeType(fileName: String, storedMime: String): String {
        val cleanStored = storedMime.trim()
        if (cleanStored.isNotEmpty() &&
            !cleanStored.equals("application/octet-stream", ignoreCase = true) &&
            cleanStored != "*/*"
        ) {
            return cleanStored
        }
        val ext = fileName.trim().substringAfterLast('.', "").lowercase()
        val extra = when (ext) {
            "zip" -> "application/zip"
            "gz", "tgz" -> "application/gzip"
            "tar" -> "application/x-tar"
            "7z" -> "application/x-7z-compressed"
            "apk" -> "application/vnd.android.package-archive"
            "json" -> "application/json"
            "xml" -> "application/xml"
            "html", "htm" -> "text/html"
            "csv" -> "text/csv"
            "md" -> "text/markdown"
            "doc" -> "application/msword"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xls" -> "application/vnd.ms-excel"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "ppt" -> "application/vnd.ms-powerpoint"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            else -> runCatching { MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) }.getOrNull()
        }
        val guessed = extra ?: LxmfAttachmentsCodec.guessMimeForFileName(fileName)
        return if (guessed == "application/octet-stream") "*/*" else guessed
    }

    fun buildOpenExportFileName(fileName: String, nonce: String): String {
        val safeLeaf = fileName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace("..", "")
            .filter { !it.isISOControl() }
            .trim()
            .trimStart('.')
            .ifBlank { "file.bin" }
            .take(96)
        return "open_${nonce}_$safeLeaf"
    }

    suspend fun openVaultFile(
        context: Context,
        vault: RelaisVault,
        attachmentPath: String,
        fileName: String,
        mimeType: String,
    ): Boolean {
        if (attachmentPath.isBlank()) return false
        val prepared = withContext(Dispatchers.IO) {
            val exportDir = File(context.cacheDir, "relais_export").apply { mkdirs() }
            val cutoff = System.currentTimeMillis() - 3_600_000L
            exportDir.listFiles()?.filter { it.name.startsWith("open_") && it.lastModified() < cutoff }
                ?.forEach { runCatching { it.delete() } }

            val outName = buildOpenExportFileName(fileName, UUID.randomUUID().toString().take(8))
            val outFile = File(exportDir, outName)
            if (!vault.attachments.exportDecryptedToTempFile(attachmentPath, outFile)) {
                outFile.delete()
                return@withContext null
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
            uri to resolveOpenMimeType(fileName, mimeType)
        }
        if (prepared == null) {
            withContext(Dispatchers.Main) {
                Toast.makeText(context, context.getString(R.string.media_open_no_app), Toast.LENGTH_SHORT).show()
            }
            return false
        }
        val (uri, resolvedMime) = prepared
        return withContext(Dispatchers.Main) {
            fun tryStart(mime: String, chooser: Boolean): Boolean {
                val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val launch = if (chooser) {
                    Intent.createChooser(viewIntent, fileName.ifBlank { null }).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                } else {
                    viewIntent
                }
                return try {
                    context.startActivity(launch)
                    true
                } catch (_: ActivityNotFoundException) {
                    false
                }
            }
            val opened = tryStart(resolvedMime, chooser = false) ||
                (resolvedMime != "*/*" && tryStart("*/*", chooser = true))
            if (!opened) {
                Toast.makeText(context, context.getString(R.string.media_open_no_app), Toast.LENGTH_SHORT).show()
            }
            opened
        }
    }

    fun saveBytesToDownloadsOrGallery(
        context: Context,
        bytes: ByteArray,
        fileName: String,
        mimeType: String,
        isImageOrVideo: Boolean,
    ): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val collection = when {
                    mimeType.startsWith("image/") -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    mimeType.startsWith("video/") -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    else -> MediaStore.Downloads.EXTERNAL_CONTENT_URI
                }
                val relDir = when {
                    mimeType.startsWith("image/") -> "${Environment.DIRECTORY_PICTURES}/Relais"
                    mimeType.startsWith("video/") -> "${Environment.DIRECTORY_MOVIES}/Relais"
                    else -> "${Environment.DIRECTORY_DOWNLOADS}/Relais"
                }
                val cv = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relDir)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val itemUri = context.contentResolver.insert(collection, cv) ?: return@runCatching false
                context.contentResolver.openOutputStream(itemUri)?.use { it.write(bytes) } ?: return@runCatching false
                cv.clear()
                cv.put(MediaStore.MediaColumns.IS_PENDING, 0)
                context.contentResolver.update(itemUri, cv, null, null)
                true
            } else {
                val dir = Environment.getExternalStoragePublicDirectory(
                    if (isImageOrVideo) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_DOWNLOADS,
                ).apply { mkdirs() }
                File(dir, fileName).writeBytes(bytes)
                true
            }
        }.getOrDefault(false)
    }
}
