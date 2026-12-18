package fr.sakemaer.relais.data.db

enum class ContactTrustState(val code: String) {
    TRUSTED("TRUSTED"),
    REQUEST_PENDING("REQUEST_PENDING"),
    BLOCKED("BLOCKED");

    companion object {
        fun fromCode(code: String?): ContactTrustState = entries.firstOrNull { it.code == code } ?: REQUEST_PENDING
    }
}

enum class ConversationType(val code: String) {
    DIRECT("DIRECT"),
    GROUP("GROUP");

    companion object {
        fun fromCode(code: String?): ConversationType = entries.firstOrNull { it.code == code } ?: DIRECT
    }
}

enum class GroupMembershipState(val code: String) {
    INVITED("INVITED"),
    JOINED("JOINED"),
    LEFT("LEFT");

    companion object {
        fun fromCode(code: String?): GroupMembershipState = entries.firstOrNull { it.code == code } ?: INVITED
    }
}

enum class MessageKind(val code: String) {
    TEXT("TEXT"),
    IMAGE("IMAGE"),
    VIDEO("VIDEO"),
    AUDIO("AUDIO"),
    FILE("FILE"),
    LOCATION("LOCATION"),
    CONTACT_CARD("CONTACT_CARD"),
    GROUP_EVENT("GROUP_EVENT");

    companion object {
        fun fromCode(code: String?): MessageKind = entries.firstOrNull { it.code == code } ?: TEXT
    }
}

enum class DeliveryState(val code: String) {
    SENDING("SENDING"),
    QUEUED_WAITING_ONLINE("QUEUED_WAITING_ONLINE"),
    SENT_DIRECT("SENT_DIRECT"),
    SENT_RELAY("SENT_RELAY"),
    DELIVERED("DELIVERED"),
    RECEIVED("RECEIVED"),
    FAILED("FAILED");

    companion object {
        fun fromCode(code: String?): DeliveryState = entries.firstOrNull { it.code == code } ?: SENDING
    }
}

data class LocalIdentityRow(
    val displayName: String,
    val avatarPath: String,
    val identityHash: String,
    val lxmfDestHash: String,
    val publicKeyHex: String,
    val encPrivKey: String,
    val onboardingDone: Boolean,
    val createdAtMs: Long,
)

data class ContactRow(
    val destHash: String,
    val displayName: String,
    val avatarPath: String,
    val identityHash: String,
    val publicKeyHex: String,
    val trustState: ContactTrustState,
    val verifiedAtMs: Long,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val supportsReadReceipts: Boolean = false,
    val announcedName: String = displayName,
    val customName: String = "",
    val capabilitiesMask: Int = if (supportsReadReceipts) 1 else 0,
) {
    val supportsTypingIndicators: Boolean get() = (capabilitiesMask and 2) != 0
}

data class GroupRow(
    val groupId: String,
    val name: String,
    val avatarPath: String,
    val membershipState: GroupMembershipState,
    val invitedByHash: String,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val supportsReadReceipts: Boolean = false,
)

data class GroupMemberRow(
    val groupId: String,
    val memberDestHash: String,
    val displayName: String,
    val publicKeyHex: String,
    val active: Boolean,
)

data class MessageRow(
    val messageHash: String,
    val conversationId: String,
    val conversationType: ConversationType,
    val senderDestHash: String,
    val outgoing: Boolean,
    val body: String,
    val messageKind: MessageKind,
    val deliveryState: DeliveryState,
    val attachmentPath: String = "",
    val attachmentMime: String = "",
    val attachmentName: String = "",
    val attachmentSizeBytes: Long = 0L,
    val mediaDurationMs: Long = 0L,
    val metadataJson: String = "",
    val replyToHash: String = "",
    val replyQuote: String = "",
    val timestampMs: Long,
    val readAtMs: Long = 0L,
    val deliveredAtMs: Long = 0L,
    val peerReadAtMs: Long = 0L,
)

data class ReactionRow(
    val targetHash: String,
    val conversationId: String,
    val senderHash: String,
    val emoji: String,
    val timestampMs: Long,
)

data class PendingOutboundRow(
    val queueId: String,
    val messageHash: String,
    val targetDestHash: String,
    val groupId: String,
    val reason: String,
    val attempts: Int,
    val nextRetryMs: Long,
    val createdAtMs: Long,
)

data class LiveLocationSessionRow(
    val conversationId: String,
    val conversationType: ConversationType,
    val startedAtMs: Long,
    val expiresAtMs: Long?,
    val lastSentMs: Long,
    val active: Boolean,
)

data class CallHistoryRow(
    val id: Long,
    val peerDestHash: String,
    val peerIdentityHash: String,
    val contactLabel: String,
    val direction: String,
    val startedAtMs: Long,
    val durationSec: Int,
    val statusReason: String,
    val isRead: Boolean,
    val hasVideo: Boolean = false,
)

data class InterfaceConfigRow(
    val id: String,
    val type: String,
    val name: String,
    val enabled: Boolean,
    val host: String = "",
    val port: Int = 4242,
    val groupId: String = "reticulum",
    val btAddress: String = "",
    val freqHz: Long = 868_000_000L,
    val bandwidthHz: Long = 125_000L,
    val txPowerDbm: Int = 14,
    val spreadingFactor: Int = 8,
    val codingRate: Int = 5,
    val ifacNetName: String = "",
    val ifacPassphrase: String = "",
)

data class AnnounceRow(
    val destHash: String,
    val identityHash: String,
    val publicKeyHex: String,
    val displayName: String,
    val aspect: String,
    val hops: Int,
    val viaInterface: String,
    val lastSeenMs: Long,
)

data class NomadBookmarkRow(
    val nodeHash: String,
    val path: String,
    val title: String,
    val addedAtMs: Long,
)

data class ConversationPrefsRow(
    val conversationId: String,
    val archived: Boolean = false,
    val pinned: Boolean = false,
    val muted: Boolean = false,
    val updatedAtMs: Long = 0L,
)
