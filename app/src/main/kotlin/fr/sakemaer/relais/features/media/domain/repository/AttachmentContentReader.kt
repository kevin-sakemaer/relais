package fr.sakemaer.relais.features.media.domain.repository

interface AttachmentContentReader {
    fun readBytes(attachmentPath: String): ByteArray?
    fun exportToTempFile(attachmentPath: String, targetPath: String): Boolean
    fun extractVideoThumbnailBytes(attachmentPath: String): ByteArray?
    suspend fun saveToDevice(
        attachmentPath: String,
        fileName: String,
        mimeType: String,
        isImageOrVideo: Boolean,
    ): Boolean
    suspend fun openAttachment(
        attachmentPath: String,
        fileName: String,
        mimeType: String,
    ): Boolean
}
