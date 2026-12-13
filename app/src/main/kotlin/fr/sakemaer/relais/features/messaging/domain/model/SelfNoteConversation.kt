package fr.sakemaer.relais.features.messaging.domain.model

/**
 * Dedicated encrypted local-only conversation for personal notes, media, and pins ("Notes à moi-même").
 */
object SelfNoteConversation {
    const val CONVERSATION_ID = "relais_self_notes"

    fun isSelfNote(conversationId: String?): Boolean =
        conversationId != null && conversationId.trim().equals(CONVERSATION_ID, ignoreCase = true)

    fun initialPeerReadAtMs(conversationId: String?, isGroup: Boolean, nowMs: Long): Long =
        if (!isGroup && isSelfNote(conversationId)) nowMs else 0L
}
