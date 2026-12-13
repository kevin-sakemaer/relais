package fr.sakemaer.relais.features.messaging.domain

enum class ReplyQuoteVisualKind {
    TEXT,
    IMAGE,
    VIDEO,
    AUDIO,
    FILE,
    LOCATION,
    CONTACT_CARD,
}

data class ReplyQuoteDisplay(
    val visualKind: ReplyQuoteVisualKind,
    val title: String,
    val subtitle: String? = null,
)

/**
 * Pure cross-platform formatter and resolver for reply quotes and composer reply previews so
 * replying to photos, videos, voice notes, files, locations, or contact cards displays rich
 * localized context and visual indicators.
 */
object ReplyQuotePolicy {

    const val MAX_PREVIEW_CHARS = 180

    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp")

    fun formatDurationMs(durationMs: Long): String {
        if (durationMs <= 0L) return ""
        val sec = (durationMs / 1000L).coerceAtLeast(1L)
        return "${sec / 60}:${(sec % 60).toString().padStart(2, '0')}"
    }

    fun isImageAttachment(
        kindCode: String,
        attachmentName: String,
        attachmentMime: String,
    ): Boolean {
        if (kindCode.trim().equals("IMAGE", ignoreCase = true)) return true
        val cleanKind = kindCode.trim().uppercase()
        if (cleanKind == "VIDEO" || cleanKind == "AUDIO" || cleanKind == "LOCATION" || cleanKind == "CONTACT_CARD") {
            return false
        }
        val cleanMime = attachmentMime.trim().lowercase()
        if (cleanMime.startsWith("image/")) return true
        val ext = attachmentName.trim().substringAfterLast('.', "").lowercase()
        return ext in IMAGE_EXTENSIONS
    }

    fun resolveRichDisplay(
        kindCode: String,
        body: String,
        attachmentName: String,
        attachmentMime: String,
        attachmentSizeLabel: String,
        mediaDurationMs: Long,
        photoLabel: String,
        videoLabel: String,
        voiceNoteLabel: String,
        fileLabel: String,
        locationLabel: String,
        contactCardLabel: String,
        fallbackLabel: String,
    ): ReplyQuoteDisplay {
        val cleanBody = body.trim()
        val cleanName = attachmentName.trim()
        val cleanSize = attachmentSizeLabel.trim()
        val dur = formatDurationMs(mediaDurationMs)
        if (isImageAttachment(kindCode, attachmentName, attachmentMime)) {
            return ReplyQuoteDisplay(
                visualKind = ReplyQuoteVisualKind.IMAGE,
                title = cleanBody.ifBlank { photoLabel },
                subtitle = if (cleanBody.isNotEmpty()) photoLabel else null,
            )
        }
        return when (kindCode.trim().uppercase()) {
            "VIDEO" -> ReplyQuoteDisplay(
                visualKind = ReplyQuoteVisualKind.VIDEO,
                title = cleanBody.ifBlank { videoLabel },
                subtitle = dur.ifBlank { cleanSize.ifBlank { if (cleanBody.isNotEmpty()) videoLabel else "" } }.ifBlank { null },
            )
            "AUDIO" -> ReplyQuoteDisplay(
                visualKind = ReplyQuoteVisualKind.AUDIO,
                title = voiceNoteLabel,
                subtitle = dur.ifBlank { "0:01" },
            )
            "FILE" -> ReplyQuoteDisplay(
                visualKind = ReplyQuoteVisualKind.FILE,
                title = cleanName.ifBlank { cleanBody.ifBlank { fileLabel } },
                subtitle = cleanSize.ifBlank { null },
            )
            "LOCATION" -> ReplyQuoteDisplay(
                visualKind = ReplyQuoteVisualKind.LOCATION,
                title = cleanBody.ifBlank { locationLabel },
                subtitle = if (cleanBody.isNotEmpty()) locationLabel else null,
            )
            "CONTACT_CARD" -> ReplyQuoteDisplay(
                visualKind = ReplyQuoteVisualKind.CONTACT_CARD,
                title = cleanBody.ifBlank { contactCardLabel },
                subtitle = if (cleanBody.isNotEmpty()) contactCardLabel else null,
            )
            else -> ReplyQuoteDisplay(
                visualKind = ReplyQuoteVisualKind.TEXT,
                title = cleanBody.ifBlank { cleanName.ifBlank { fallbackLabel } },
                subtitle = null,
            )
        }
    }

    fun formatPreview(
        kindCode: String,
        body: String,
        attachmentName: String,
        photoLabel: String,
        videoLabel: String,
        voiceNoteLabel: String,
        fileLabel: String,
        locationLabel: String,
        contactCardLabel: String,
        fallbackLabel: String,
    ): String {
        val cleanBody = body.trim()
        val cleanName = attachmentName.trim()
        val raw = when (kindCode.trim().uppercase()) {
            "IMAGE" -> if (cleanBody.isNotEmpty()) "📷 $cleanBody" else "📷 $photoLabel"
            "VIDEO" -> if (cleanBody.isNotEmpty()) "🎬 $cleanBody" else "🎬 $videoLabel"
            "AUDIO" -> if (cleanBody.isNotEmpty()) "🎤 $cleanBody" else "🎤 $voiceNoteLabel"
            "FILE" -> "📎 ${cleanName.ifBlank { cleanBody.ifBlank { fileLabel } }}"
            "LOCATION" -> if (cleanBody.isNotEmpty()) "📍 $cleanBody" else "📍 $locationLabel"
            "CONTACT_CARD" -> if (cleanBody.isNotEmpty()) "👤 $cleanBody" else "👤 $contactCardLabel"
            else -> cleanBody.ifBlank { cleanName.ifBlank { fallbackLabel } }
        }
        return raw.take(MAX_PREVIEW_CHARS)
    }
}
