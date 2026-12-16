package fr.sakemaer.relais.features.privacy.domain.model

/**
 * Consumer privacy preferences.
 * Both unknown-sender gates default to OFF (`false`) for safety.
 */
data class PrivacySettings(
    val allowUnknownMessages: Boolean = false,
    val allowUnknownCalls: Boolean = false,
    val typingIndicatorsEnabled: Boolean = true,
)

enum class TrustVerdict {
    TRUSTED,
    REQUEST_PENDING,
    BLOCKED,
}

enum class InboundMessageDecision {
    ACCEPT_INBOX,
    ACCEPT_UNKNOWN_INBOX,
    ACCEPT_REQUEST_INBOX,
    CREATE_REQUEST_INBOX,
    DROP_SILENTLY,
}

enum class InboundCallDecision {
    RING_CONTACT,
    RING_UNKNOWN,
    DROP_SILENTLY,
}

enum class GroupMembershipVerdict {
    INVITED,
    JOINED,
    LEFT,
}

enum class InboundGroupDecision {
    CREATE_OR_UPDATE_INVITE,
    ACCEPT_GROUP_MESSAGE,
    DROP_SILENTLY,
}
