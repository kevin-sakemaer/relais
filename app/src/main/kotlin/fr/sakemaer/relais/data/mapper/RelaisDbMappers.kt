package fr.sakemaer.relais.data.mapper

import fr.sakemaer.relais.data.db.AnnounceRow
import fr.sakemaer.relais.data.db.CallHistoryRow
import fr.sakemaer.relais.data.db.ContactRow
import fr.sakemaer.relais.data.db.ContactTrustState
import fr.sakemaer.relais.data.db.ConversationPrefsRow
import fr.sakemaer.relais.data.db.ConversationType
import fr.sakemaer.relais.data.db.DeliveryState
import fr.sakemaer.relais.data.db.GroupMemberRow
import fr.sakemaer.relais.data.db.GroupMembershipState
import fr.sakemaer.relais.data.db.GroupRow
import fr.sakemaer.relais.data.db.InterfaceConfigRow
import fr.sakemaer.relais.data.db.MessageKind
import fr.sakemaer.relais.data.db.MessageRow
import fr.sakemaer.relais.data.db.MessagesAndQueueDao
import fr.sakemaer.relais.data.db.NomadBookmarkRow
import fr.sakemaer.relais.data.db.ReactionRow
import fr.sakemaer.relais.features.advanced.domain.model.AnnounceModel
import fr.sakemaer.relais.features.advanced.domain.model.InterfaceConfigModel
import fr.sakemaer.relais.features.advanced.domain.model.InterfaceStatusModel
import fr.sakemaer.relais.features.advanced.domain.model.NomadBookmarkModel
import fr.sakemaer.relais.features.calls.domain.model.CallHistoryModel
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.features.contacts.domain.model.ContactTrustLevel
import fr.sakemaer.relais.features.groups.domain.model.GroupMemberModel
import fr.sakemaer.relais.features.groups.domain.model.GroupMembershipStatus
import fr.sakemaer.relais.features.groups.domain.model.GroupModel
import fr.sakemaer.relais.features.messaging.domain.model.ConversationPreview
import fr.sakemaer.relais.features.messaging.domain.model.ConversationSettings
import fr.sakemaer.relais.features.messaging.domain.model.MessageContentKind
import fr.sakemaer.relais.features.messaging.domain.model.MessageConversationType
import fr.sakemaer.relais.features.messaging.domain.model.MessageDeliveryStatus
import fr.sakemaer.relais.features.messaging.domain.model.MessageModel
import fr.sakemaer.relais.features.messaging.domain.model.MessageReactionModel
import fr.sakemaer.relais.service.RelaisRuntimeState

fun ContactTrustState.toDomain(): ContactTrustLevel = when (this) {
    ContactTrustState.TRUSTED -> ContactTrustLevel.TRUSTED
    ContactTrustState.REQUEST_PENDING -> ContactTrustLevel.REQUEST_PENDING
    ContactTrustState.BLOCKED -> ContactTrustLevel.BLOCKED
}

fun ContactTrustLevel.toDb(): ContactTrustState = when (this) {
    ContactTrustLevel.TRUSTED -> ContactTrustState.TRUSTED
    ContactTrustLevel.REQUEST_PENDING -> ContactTrustState.REQUEST_PENDING
    ContactTrustLevel.BLOCKED -> ContactTrustState.BLOCKED
}

fun ContactRow.toDomain(): ContactModel = ContactModel(
    destHash = destHash,
    displayName = displayName,
    avatarPath = avatarPath,
    identityHash = identityHash,
    publicKeyHex = publicKeyHex,
    trustLevel = trustState.toDomain(),
    verifiedAtMs = verifiedAtMs,
    createdAtMs = createdAtMs,
    updatedAtMs = updatedAtMs,
    supportsReadReceipts = supportsReadReceipts,
    announcedName = announcedName,
    customName = customName,
    supportsTypingIndicators = supportsTypingIndicators,
)

fun GroupMembershipState.toDomain(): GroupMembershipStatus = when (this) {
    GroupMembershipState.INVITED -> GroupMembershipStatus.INVITED
    GroupMembershipState.JOINED -> GroupMembershipStatus.JOINED
    GroupMembershipState.LEFT -> GroupMembershipStatus.LEFT
}

fun GroupRow.toDomain(): GroupModel = GroupModel(
    groupId = groupId,
    name = name,
    avatarPath = avatarPath,
    membershipStatus = membershipState.toDomain(),
    invitedByHash = invitedByHash,
    createdAtMs = createdAtMs,
    updatedAtMs = updatedAtMs,
    supportsReadReceipts = supportsReadReceipts,
)

fun GroupMemberRow.toDomain(): GroupMemberModel = GroupMemberModel(
    groupId = groupId,
    memberDestHash = memberDestHash,
    displayName = displayName,
    publicKeyHex = publicKeyHex,
    active = active,
)

fun ConversationType.toDomain(): MessageConversationType = when (this) {
    ConversationType.DIRECT -> MessageConversationType.DIRECT
    ConversationType.GROUP -> MessageConversationType.GROUP
}

fun MessageKind.toDomain(): MessageContentKind = when (this) {
    MessageKind.TEXT -> MessageContentKind.TEXT
    MessageKind.IMAGE -> MessageContentKind.IMAGE
    MessageKind.VIDEO -> MessageContentKind.VIDEO
    MessageKind.AUDIO -> MessageContentKind.AUDIO
    MessageKind.FILE -> MessageContentKind.FILE
    MessageKind.LOCATION -> MessageContentKind.LOCATION
    MessageKind.CONTACT_CARD -> MessageContentKind.CONTACT_CARD
    MessageKind.GROUP_EVENT -> MessageContentKind.GROUP_EVENT
}

fun DeliveryState.toDomain(): MessageDeliveryStatus = when (this) {
    DeliveryState.SENDING -> MessageDeliveryStatus.SENDING
    DeliveryState.QUEUED_WAITING_ONLINE -> MessageDeliveryStatus.QUEUED_WAITING_ONLINE
    DeliveryState.SENT_DIRECT -> MessageDeliveryStatus.SENT_DIRECT
    DeliveryState.SENT_RELAY -> MessageDeliveryStatus.SENT_RELAY
    DeliveryState.DELIVERED -> MessageDeliveryStatus.DELIVERED
    DeliveryState.RECEIVED -> MessageDeliveryStatus.RECEIVED
    DeliveryState.FAILED -> MessageDeliveryStatus.FAILED
}

fun MessageRow.toDomain(): MessageModel = MessageModel(
    messageHash = messageHash,
    conversationId = conversationId,
    conversationType = conversationType.toDomain(),
    senderDestHash = senderDestHash,
    outgoing = outgoing,
    body = body,
    messageKind = messageKind.toDomain(),
    deliveryStatus = deliveryState.toDomain(),
    attachmentPath = attachmentPath,
    attachmentMime = attachmentMime,
    attachmentName = attachmentName,
    attachmentSizeBytes = attachmentSizeBytes,
    mediaDurationMs = mediaDurationMs,
    metadataJson = metadataJson,
    replyToHash = replyToHash,
    replyQuote = replyQuote,
    timestampMs = timestampMs,
    readAtMs = readAtMs,
    deliveredAtMs = deliveredAtMs,
    peerReadAtMs = peerReadAtMs,
)

fun ReactionRow.toDomain(): MessageReactionModel = MessageReactionModel(
    targetHash = targetHash,
    conversationId = conversationId,
    senderHash = senderHash,
    emoji = emoji,
    timestampMs = timestampMs,
)

fun ConversationPrefsRow.toDomain(): ConversationSettings = ConversationSettings(
    conversationId = conversationId,
    archived = archived,
    pinned = pinned,
    muted = muted,
    updatedAtMs = updatedAtMs,
)

fun MessagesAndQueueDao.ConversationSummary.toDomain(): ConversationPreview = ConversationPreview(
    conversationId = conversationId,
    conversationType = conversationType.toDomain(),
    lastMessage = lastMessage?.toDomain(),
    unreadCount = unreadCount,
)

fun CallHistoryRow.toDomain(): CallHistoryModel = CallHistoryModel(
    id = id,
    peerDestHash = peerDestHash,
    peerIdentityHash = peerIdentityHash,
    contactLabel = contactLabel,
    direction = direction,
    startedAtMs = startedAtMs,
    durationSec = durationSec,
    statusReason = statusReason,
    isRead = isRead,
    hasVideo = hasVideo,
)

fun InterfaceConfigRow.toDomain(): InterfaceConfigModel = InterfaceConfigModel(
    id = id,
    type = type,
    name = name,
    enabled = enabled,
    host = host,
    port = port,
    groupId = groupId,
    btAddress = btAddress,
    freqHz = freqHz,
    bandwidthHz = bandwidthHz,
    txPowerDbm = txPowerDbm,
    spreadingFactor = spreadingFactor,
    codingRate = codingRate,
    ifacNetName = ifacNetName,
    ifacPassphrase = ifacPassphrase,
)

fun InterfaceConfigModel.toDb(): InterfaceConfigRow = InterfaceConfigRow(
    id = id,
    type = type,
    name = name,
    enabled = enabled,
    host = host,
    port = port,
    groupId = groupId,
    btAddress = btAddress,
    freqHz = freqHz,
    bandwidthHz = bandwidthHz,
    txPowerDbm = txPowerDbm,
    spreadingFactor = spreadingFactor,
    codingRate = codingRate,
    ifacNetName = ifacNetName,
    ifacPassphrase = ifacPassphrase,
)

fun RelaisRuntimeState.InterfaceStatus.toDomain(): InterfaceStatusModel = InterfaceStatusModel(
    id = id,
    name = name,
    type = type,
    online = online,
    txBytes = txBytes,
    rxBytes = rxBytes,
    warning = warning,
)

fun AnnounceRow.toDomain(): AnnounceModel = AnnounceModel(
    destHash = destHash,
    identityHash = identityHash,
    publicKeyHex = publicKeyHex,
    displayName = displayName,
    aspect = aspect,
    hops = hops,
    viaInterface = viaInterface,
    lastSeenMs = lastSeenMs,
)

fun NomadBookmarkRow.toDomain(): NomadBookmarkModel = NomadBookmarkModel(
    nodeHash = nodeHash,
    path = path,
    title = title,
    addedAtMs = addedAtMs,
)
