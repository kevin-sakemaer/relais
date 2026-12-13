package fr.sakemaer.relais.features.messaging.domain.model

enum class TypingKind {
    TEXT,
    VOICE,
}

data class PeerTypingState(
    val conversationId: String,
    val senderDestHash: String,
    val kind: TypingKind,
    val expiresAtMs: Long,
)

data class GroupTypingCandidate(
    val destHash: String,
    val supportsTyping: Boolean,
    val route: PeerRouteInfo?,
)

data class ConversationTypingSummary(
    val activeCount: Int,
    val primaryName: String?,
    val secondaryName: String?,
    val allVoice: Boolean,
)
