package fr.sakemaer.relais.features.media.data

import android.content.Context
import fr.sakemaer.relais.data.db.RelaisVault
import fr.sakemaer.relais.features.media.domain.repository.AttachmentContentReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class RelaisAttachmentMediaAdapter(
    private val context: Context,
    private val vault: RelaisVault,
) : AttachmentContentReader {

    override fun readBytes(attachmentPath: String): ByteArray? =
        vault.attachments.readBytes(attachmentPath)

    override fun exportToTempFile(attachmentPath: String, targetPath: String): Boolean =
        vault.attachments.exportDecryptedToTempFile(attachmentPath, File(targetPath))

    override fun extractVideoThumbnailBytes(attachmentPath: String): ByteArray? {
        if (attachmentPath.isBlank()) return null
        vault.attachments.readThumbnailBytes(attachmentPath)?.let { return it }
        val tmp = File.createTempFile("relais_vid_", ".mp4", context.cacheDir)
        return try {
            if (!vault.attachments.exportDecryptedToTempFile(attachmentPath, tmp)) return null
            val bytes = RelaisVideoPreviewExtractor.extractFromFile(tmp).thumbJpegBytes
            if (bytes != null && bytes.isNotEmpty()) {
                vault.attachments.storeThumbnailBytes(attachmentPath, bytes)
            }
            bytes
        } catch (_: Exception) {
            null
        } finally {
            tmp.delete()
        }
    }

    override suspend fun saveToDevice(
        attachmentPath: String,
        fileName: String,
        mimeType: String,
        isImageOrVideo: Boolean,
    ): Boolean = withContext(Dispatchers.IO) {
        val bytes = vault.attachments.readBytes(attachmentPath) ?: return@withContext false
        RelaisMediaHelper.saveBytesToDownloadsOrGallery(
            context = context,
            bytes = bytes,
            fileName = fileName.ifBlank { "relais_file" },
            mimeType = mimeType.ifBlank { "application/octet-stream" },
            isImageOrVideo = isImageOrVideo,
        )
    }

    override suspend fun openAttachment(
        attachmentPath: String,
        fileName: String,
        mimeType: String,
    ): Boolean = RelaisMediaHelper.openVaultFile(context, vault, attachmentPath, fileName, mimeType)
}
