package fr.sakemaer.relais.features.messaging.domain.usecase

import fr.sakemaer.relais.features.messaging.domain.model.TypingKind
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.features.privacy.domain.model.GroupMembershipVerdict
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.features.privacy.domain.model.TrustVerdict

data class InboundAttachmentData(
    val kind: String, // IMAGE | VIDEO | AUDIO | FILE
    val extension: String,
    val fileName: String,
    val mimeType: String,
    val bytes: ByteArray,
    val durationMs: Long = 0L,
    val spooledFilePath: String? = null,
    val byteSize: Long = bytes.size.toLong(),
)

data class InboundMessageToPersist(
    val messageHash: String,
    val conversationId: String,
    val isGroup: Boolean,
    val senderDestHash: String,
    val senderNameHint: String,
    val body: String,
    val kind: String, // TEXT | IMAGE | VIDEO | AUDIO | FILE | LOCATION | CONTACT_CARD | GROUP_EVENT
    val attachment: InboundAttachmentData? = null,
    val metadataJson: String = "",
    val replyToHash: String = "",
    val replyQuote: String = "",
    val timestampMs: Long,
    val maskMediaForRequest: Boolean = false,
)

data class InboundTelemetrySample(
    val sampleId: String,
    val senderDestHash: String,
    val metadataJson: String,
    val timestampMs: Long,
)

data class InboundNotificationEvent(
    val conversationId: String,
    val title: String,
    val preview: String,
    val messageHash: String = "",
    val timestampMs: Long = 0L,
)

interface InboundStoragePort {
    fun getPrivacySettings(): PrivacySettings
    fun getContactTrust(destHash: String): Pair<TrustVerdict?, String?>
    fun createPendingRequestContact(destHash: String, displayName: String)
    fun getGroupState(groupIdHex: String, senderDestHash: String): Pair<GroupMembershipVerdict?, Boolean>
    fun upsertGroupInvite(
        groupIdHex: String,
        groupName: String,
        invitedByHash: String,
        members: List<LxmfGroupCodec.GroupMemberDescriptor>,
    )
    fun applyGroupMutation(envelope: LxmfGroupCodec.GroupEnvelope, senderDestHash: String)
    fun storeInboundReaction(targetHash: String, conversationId: String, senderHash: String, emoji: String, tsMs: Long)
    fun removeInboundReaction(targetHash: String, conversationId: String, senderHash: String, emoji: String) {}
    fun hasStoredMessage(messageHash: String): Boolean = false
    fun upsertGroupInviteIfNew(
        groupIdHex: String,
        groupName: String,
        invitedByHash: String,
        members: List<LxmfGroupCodec.GroupMemberDescriptor>,
    ): Boolean {
        upsertGroupInvite(groupIdHex, groupName, invitedByHash, members)
        return true
    }
    fun storeInboundReactionIfNew(
        targetHash: String,
        conversationId: String,
        senderHash: String,
        emoji: String,
        tsMs: Long,
    ): Boolean {
        storeInboundReaction(targetHash, conversationId, senderHash, emoji, tsMs)
        return true
    }
    fun storeInboundMessageIfNew(msg: InboundMessageToPersist): Boolean {
        if (hasStoredMessage(msg.messageHash)) return false
        storeInboundMessage(msg)
        return true
    }
    fun storeInboundTelemetrySample(sample: InboundTelemetrySample) {}
    fun rememberContactPublicKeyIfVerified(destHash: String, publicKeyHex: String)
    fun getGroupDisplayName(groupIdHex: String): String?
    fun storeInboundMessage(msg: InboundMessageToPersist)
    fun markPeerSupportsReadReceipts(destHash: String) {}
    fun markPeerCapabilities(destHash: String, mask: Int) {
        if ((mask and 1) != 0) markPeerSupportsReadReceipts(destHash)
    }
    fun recordInboundReadReceipt(senderDestHash: String, targetMessageHashes: List<String>, readAtMs: Long) {}
    fun recordInboundTyping(conversationId: String, senderDestHash: String, kind: TypingKind?, ttlMs: Long) {}
    fun clearInboundTyping(conversationId: String, senderDestHash: String) {}
}
