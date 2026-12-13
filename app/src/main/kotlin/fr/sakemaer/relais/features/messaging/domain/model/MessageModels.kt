package fr.sakemaer.relais.features.messaging.domain.model

import fr.sakemaer.relais.features.contacts.domain.model.ContactModel

enum class MessageConversationType {
    DIRECT,
    GROUP,
}

enum class MessageContentKind {
    TEXT,
    IMAGE,
    VIDEO,
    AUDIO,
    FILE,
    LOCATION,
    CONTACT_CARD,
    GROUP_EVENT,
}

enum class MessageDeliveryStatus {
    SENDING,
    QUEUED_WAITING_ONLINE,
    SENT_DIRECT,
    SENT_RELAY,
    DELIVERED,
    RECEIVED,
    FAILED,
}

data class MessageModel(
    val messageHash: String,
    val conversationId: String,
    val conversationType: MessageConversationType,
    val senderDestHash: String,
    val outgoing: Boolean,
    val body: String,
    val messageKind: MessageContentKind,
    val deliveryStatus: MessageDeliveryStatus,
    val attachmentPath: String,
    val attachmentMime: String,
    val attachmentName: String,
    val attachmentSizeBytes: Long,
    val mediaDurationMs: Long,
    val metadataJson: String,
    val replyToHash: String,
    val replyQuote: String,
    val timestampMs: Long,
    val readAtMs: Long,
    val deliveredAtMs: Long,
    val peerReadAtMs: Long,
)

data class MessageReactionModel(
    val targetHash: String,
    val conversationId: String,
    val senderHash: String,
    val emoji: String,
    val timestampMs: Long,
)

data class ConversationSettings(
    val conversationId: String,
    val archived: Boolean,
    val pinned: Boolean,
    val muted: Boolean,
    val updatedAtMs: Long,
)

data class ConversationPreview(
    val conversationId: String,
    val conversationType: MessageConversationType,
    val lastMessage: MessageModel?,
    val unreadCount: Int,
)

data class MessageRequestPreview(
    val contact: ContactModel,
    val previewText: String,
    val hadHiddenMedia: Boolean,
)
