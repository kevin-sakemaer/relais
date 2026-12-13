package fr.sakemaer.relais.features.messaging.domain

/**
 * Pure cross-platform formatter for reply quotes and composer reply previews so replying to
 * photos, videos, voice notes, files, locations, or contact cards always yields a visible label.
 */
object ReplyQuotePolicy {

    const val MAX_PREVIEW_CHARS = 180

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
