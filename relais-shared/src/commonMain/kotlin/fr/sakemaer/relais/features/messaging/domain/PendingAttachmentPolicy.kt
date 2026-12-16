package fr.sakemaer.relais.features.messaging.domain

enum class PendingAttachmentKind {
    IMAGE,
    VIDEO,
    FILE,
}

data class PendingAttachmentDisplay(
    val kind: PendingAttachmentKind,
    val fileName: String,
    val sizeBytes: Long = 0L,
    val durationMs: Long = 0L,
)

/**
 * Pure domain policy governing staged non-voice attachments with optional text captions.
 */
object PendingAttachmentPolicy {

    private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp")
    private val videoExtensions = setOf("mp4", "mov", "mkv", "webm", "m4v", "3gp", "avi")

    fun supportsCaption(messageKindName: String): Boolean =
        when (messageKindName.trim().uppercase()) {
            "IMAGE", "VIDEO", "FILE" -> true
            else -> false
        }

    fun classifyKind(
        mimeType: String,
        fileName: String,
        isImageHint: Boolean = false,
        isVideoHint: Boolean = false,
    ): PendingAttachmentKind {
        val normMime = mimeType.trim().lowercase()
        val ext = fileName.substringAfterLast('.', "").trim().lowercase()
        return when {
            isImageHint || normMime.startsWith("image/") || ext in imageExtensions -> PendingAttachmentKind.IMAGE
            isVideoHint || normMime.startsWith("video/") || ext in videoExtensions -> PendingAttachmentKind.VIDEO
            else -> PendingAttachmentKind.FILE
        }
    }

    fun canSendComposer(draft: String, hasPendingAttachment: Boolean): Boolean =
        hasPendingAttachment || draft.isNotBlank()

    fun resolveCaptionToSend(draft: String): String = draft.trim()

    fun formatDurationBadge(durationMs: Long): String? {
        if (durationMs <= 0L) return null
        val totalSec = (durationMs / 1000L).coerceAtLeast(1L)
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        return "$mins:${secs.toString().padStart(2, '0')}"
    }
}
