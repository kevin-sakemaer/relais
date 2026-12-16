package fr.sakemaer.relais.features.messaging.domain

/**
 * Resolves the conversation header title without flashing a truncated address
 * before initial contact/group metadata finishes loading.
 */
object ConversationHeaderTitlePolicy {
    fun resolveTitle(
        conversationId: String,
        isSelfNote: Boolean,
        selfNoteLabel: String,
        resolvedName: String?,
        initialTitle: String?,
        isLoaded: Boolean,
    ): String {
        if (isSelfNote) return selfNoteLabel
        resolvedName?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        initialTitle?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        if (!isLoaded) return ""
        return conversationId.trim().take(8)
    }
}
