package fr.sakemaer.relais.features.media.domain.model

import fr.sakemaer.relais.features.messaging.domain.MessageAttachmentPolicy
import fr.sakemaer.relais.features.messaging.domain.model.MessageContentKind

enum class SharedMediaFilter {
    ALL,
    PHOTOS,
    VIDEOS,
    VOICE,
    FILES,
    LOCATIONS,
}

/**
 * Pure domain filter policy for the Contact Shared Media gallery.
 */
object SharedMediaFilterPolicy {

    val SUPPORTED_MEDIA_KINDS = setOf("IMAGE", "VIDEO", "AUDIO", "FILE", "LOCATION")

    fun effectiveKindCode(kindCode: String, fileName: String, mimeType: String): String {
        val clean = kindCode.trim().uppercase()
        if (clean == "FILE" &&
            MessageAttachmentPolicy.isDisplayableImage(MessageContentKind.FILE, fileName, mimeType)
        ) {
            return "IMAGE"
        }
        return clean
    }

    fun matches(kindCode: String, fileName: String, mimeType: String, filter: SharedMediaFilter): Boolean =
        matches(effectiveKindCode(kindCode, fileName, mimeType), filter)

    fun matches(kindCode: String, filter: SharedMediaFilter): Boolean {
        val clean = kindCode.trim().uppercase()
        if (clean !in SUPPORTED_MEDIA_KINDS) return false
        return when (filter) {
            SharedMediaFilter.ALL -> true
            SharedMediaFilter.PHOTOS -> clean == "IMAGE"
            SharedMediaFilter.VIDEOS -> clean == "VIDEO"
            SharedMediaFilter.VOICE -> clean == "AUDIO"
            SharedMediaFilter.FILES -> clean == "FILE"
            SharedMediaFilter.LOCATIONS -> clean == "LOCATION"
        }
    }
}
