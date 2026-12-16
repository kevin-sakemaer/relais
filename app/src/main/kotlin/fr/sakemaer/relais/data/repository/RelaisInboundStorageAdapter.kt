package fr.sakemaer.relais.data.repository

import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.media.OggOpusContainer
import fr.sakemaer.relais.reticulum.media.OpusVoiceNoteCodec
import fr.sakemaer.relais.data.db.ContactTelemetryDao
import fr.sakemaer.relais.data.db.ContactTrustState
import fr.sakemaer.relais.data.db.ContactsAndGroupsDao
import fr.sakemaer.relais.data.db.ConversationType
import fr.sakemaer.relais.data.db.DeliveryState
import fr.sakemaer.relais.data.db.GroupMemberRow
import fr.sakemaer.relais.data.db.GroupMembershipState
import fr.sakemaer.relais.data.db.IdentityAndSettingsDao
import fr.sakemaer.relais.data.db.MessageKind
import fr.sakemaer.relais.data.db.MessageRow
import fr.sakemaer.relais.data.db.MessagesAndQueueDao
import fr.sakemaer.relais.data.db.RelaisDatabase
import fr.sakemaer.relais.features.messaging.domain.model.TypingKind
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundMessageToPersist
import fr.sakemaer.relais.service.RelaisTypingStateStore
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundStoragePort
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundTelemetrySample
import fr.sakemaer.relais.features.privacy.domain.model.GroupMembershipVerdict
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.features.privacy.domain.model.TrustVerdict

class RelaisInboundStorageAdapter(
    private val db: RelaisDatabase,
    private val identityDao: IdentityAndSettingsDao,
    private val contactsDao: ContactsAndGroupsDao,
    private val messagesDao: MessagesAndQueueDao,
    private val telemetryDao: ContactTelemetryDao,
) : InboundStoragePort {

    override fun getPrivacySettings(): PrivacySettings = identityDao.getPrivacySettings()

    override fun getContactTrust(destHash: String): Pair<TrustVerdict?, String?> {
        val row = contactsDao.getContact(destHash) ?: return null to null
        val verdict = when (row.trustState) {
            ContactTrustState.TRUSTED -> TrustVerdict.TRUSTED
            ContactTrustState.REQUEST_PENDING -> TrustVerdict.REQUEST_PENDING
            ContactTrustState.BLOCKED -> TrustVerdict.BLOCKED
        }
        return verdict to row.displayName
    }

    override fun createPendingRequestContact(destHash: String, displayName: String) {
        val clean = destHash.trim().lowercase()
        var annName = ""
        var annId = ""
        var annPk = ""
        db.readableDatabase.rawQuery(
            "SELECT display_name, identity_hash, public_key_hex FROM announces WHERE dest_hash = ? LIMIT 1",
            arrayOf(clean),
        ).use { c ->
            if (c.moveToFirst()) {
                annName = c.getString(0).orEmpty().trim()
                annId = c.getString(1).orEmpty().trim()
                annPk = c.getString(2).orEmpty().trim()
            }
        }
        contactsDao.upsertContact(
            destHash = clean,
            displayName = annName.ifBlank { displayName },
            identityHash = annId,
            publicKeyHex = annPk,
            trustState = ContactTrustState.REQUEST_PENDING,
        )
    }

    override fun getGroupState(groupIdHex: String, senderDestHash: String): Pair<GroupMembershipVerdict?, Boolean> {
        val group = contactsDao.getGroup(groupIdHex) ?: return null to false
        val verdict = when (group.membershipState) {
            GroupMembershipState.INVITED -> GroupMembershipVerdict.INVITED
            GroupMembershipState.JOINED -> GroupMembershipVerdict.JOINED
            GroupMembershipState.LEFT -> GroupMembershipVerdict.LEFT
        }
        val members = contactsDao.listGroupMembers(groupIdHex, activeOnly = true)
        val isMember = members.any { it.memberDestHash.equals(senderDestHash, ignoreCase = true) }
        return verdict to isMember
    }

    override fun hasStoredMessage(messageHash: String): Boolean =
        messagesDao.getMessage(messageHash) != null

    override fun upsertGroupInviteIfNew(
        groupIdHex: String,
        groupName: String,
        invitedByHash: String,
        members: List<LxmfGroupCodec.GroupMemberDescriptor>,
    ): Boolean {
        val existed = contactsDao.getGroup(groupIdHex) != null
        upsertGroupInvite(groupIdHex, groupName, invitedByHash, members)
        return !existed
    }

    override fun upsertGroupInvite(
        groupIdHex: String,
        groupName: String,
        invitedByHash: String,
        members: List<LxmfGroupCodec.GroupMemberDescriptor>,
    ) {
        val existing = contactsDao.getGroup(groupIdHex)
        val targetState = if (existing?.membershipState == GroupMembershipState.JOINED) {
            GroupMembershipState.JOINED
        } else {
            GroupMembershipState.INVITED
        }
        contactsDao.upsertGroup(
            groupId = groupIdHex,
            name = groupName,
            membershipState = targetState,
            invitedByHash = invitedByHash,
        )
        contactsDao.upsertGroupMembers(
            groupId = groupIdHex,
            members = members.map {
                GroupMemberRow(
                    groupId = groupIdHex,
                    memberDestHash = it.destHashHex,
                    displayName = it.displayName,
                    publicKeyHex = it.publicKeyHex.orEmpty(),
                    active = true,
                )
            },
        )
    }

    override fun applyGroupMutation(envelope: LxmfGroupCodec.GroupEnvelope, senderDestHash: String) {
        when (envelope.action) {
            LxmfGroupCodec.GroupAction.RENAME -> {
                if (envelope.groupName.isNotBlank()) {
                    contactsDao.upsertGroup(envelope.groupIdHex, envelope.groupName, GroupMembershipState.JOINED)
                }
            }
            LxmfGroupCodec.GroupAction.MEMBER_ADD -> {
                contactsDao.upsertGroupMembers(
                    groupId = envelope.groupIdHex,
                    members = envelope.members.map {
                        GroupMemberRow(envelope.groupIdHex, it.destHashHex, it.displayName, it.publicKeyHex.orEmpty(), true)
                    },
                )
            }
            LxmfGroupCodec.GroupAction.MEMBER_LEAVE -> {
                contactsDao.setGroupMemberInactive(envelope.groupIdHex, envelope.actorDestHashHex ?: senderDestHash)
            }
            else -> Unit
        }
    }

    override fun storeInboundReactionIfNew(
        targetHash: String,
        conversationId: String,
        senderHash: String,
        emoji: String,
        tsMs: Long,
    ): Boolean {
        val resolved = messagesDao.resolveLocalMessageHash(targetHash)
        if (resolved.isBlank() || messagesDao.getMessage(resolved) == null) return false
        val already = messagesDao.listReactionsForConversation(conversationId)[resolved].orEmpty()
            .any { it.senderHash.equals(senderHash, ignoreCase = true) && it.emoji == emoji }
        if (already) return false
        messagesDao.upsertReaction(resolved, conversationId, senderHash, emoji, tsMs)
        return true
    }

    override fun storeInboundReaction(
        targetHash: String,
        conversationId: String,
        senderHash: String,
        emoji: String,
        tsMs: Long,
    ) {
        storeInboundReactionIfNew(targetHash, conversationId, senderHash, emoji, tsMs)
    }

    override fun removeInboundReaction(
        targetHash: String,
        conversationId: String,
        senderHash: String,
        emoji: String,
    ) {
        messagesDao.deleteReaction(targetHash, senderHash, emoji)
    }

    override fun storeInboundMessageIfNew(msg: InboundMessageToPersist): Boolean {
        if (messagesDao.getMessage(msg.messageHash) != null) return false
        storeInboundMessage(msg)
        return true
    }

    override fun storeInboundMessage(msg: InboundMessageToPersist) {
        var attPath = ""
        var attMime = ""
        var attName = ""
        var attSize = 0L
        var durMs = 0L
        var metaJson = msg.metadataJson
        val attachment = msg.attachment
        if (!msg.maskMediaForRequest && attachment != null) {
            val spooledPath = attachment.spooledFilePath
            if (spooledPath != null) {
                val spoolFile = java.io.File(spooledPath)
                try {
                    if (spoolFile.isFile) {
                        val preview = if (msg.kind == "VIDEO") {
                            fr.sakemaer.relais.features.media.data.RelaisVideoPreviewExtractor.extractFromFile(spoolFile)
                        } else null
                        attPath = java.io.FileInputStream(spoolFile).use { db.vault.attachments.storeStream(attachment.extension, it) }.orEmpty()
                        attSize = attachment.byteSize
                        if (preview != null) {
                            durMs = preview.durationMs
                            if (attPath.isNotBlank() && preview.thumbJpegBytes != null) {
                                db.vault.attachments.storeThumbnailBytes(attPath, preview.thumbJpegBytes)
                            }
                            if (metaJson.isBlank()) {
                                metaJson = fr.sakemaer.relais.features.media.domain.MediaPreviewMetadata.encode(preview.width, preview.height)
                            }
                        }
                    }
                } finally {
                    runCatching { spoolFile.delete() }
                }
            } else {
                attPath = db.vault.attachments.storeBytes(attachment.extension, attachment.bytes).orEmpty()
                attSize = attachment.bytes.size.toLong()
                durMs = attachment.durationMs
                if (durMs <= 0L && msg.kind == "AUDIO" && OggOpusContainer.isOggContainer(attachment.bytes)) {
                    durMs = OpusVoiceNoteCodec.estimateDurationMs(LxmfAttachmentsCodec.AUDIO_MODE_OPUS, attachment.bytes)
                } else if (msg.kind == "IMAGE" && metaJson.isBlank()) {
                    val (w, h) = fr.sakemaer.relais.features.media.data.RelaisVideoPreviewExtractor.readImageDimensions(attachment.bytes)
                    metaJson = fr.sakemaer.relais.features.media.domain.MediaPreviewMetadata.encode(w, h)
                } else if (msg.kind == "VIDEO" && attPath.isNotBlank()) {
                    val tmp = java.io.File.createTempFile("relais_in_vid_", ".${attachment.extension.ifBlank { "mp4" }}")
                    try {
                        if (db.vault.attachments.exportDecryptedToTempFile(attPath, tmp)) {
                            val preview = fr.sakemaer.relais.features.media.data.RelaisVideoPreviewExtractor.extractFromFile(tmp)
                            if (durMs <= 0L) durMs = preview.durationMs
                            preview.thumbJpegBytes?.let { db.vault.attachments.storeThumbnailBytes(attPath, it) }
                            if (metaJson.isBlank()) {
                                metaJson = fr.sakemaer.relais.features.media.domain.MediaPreviewMetadata.encode(preview.width, preview.height)
                            }
                        }
                    } finally {
                        tmp.delete()
                    }
                }
            }
            attMime = attachment.mimeType
            attName = attachment.fileName
            if (durMs <= 0L) durMs = attachment.durationMs
        }
        messagesDao.upsertMessage(
            MessageRow(
                messageHash = msg.messageHash,
                conversationId = msg.conversationId,
                conversationType = if (msg.isGroup) ConversationType.GROUP else ConversationType.DIRECT,
                senderDestHash = msg.senderDestHash,
                outgoing = false,
                body = msg.body,
                messageKind = MessageKind.fromCode(msg.kind),
                deliveryState = DeliveryState.RECEIVED,
                attachmentPath = attPath,
                attachmentMime = attMime,
                attachmentName = attName,
                attachmentSizeBytes = attSize,
                mediaDurationMs = durMs,
                metadataJson = metaJson,
                replyToHash = if (msg.replyToHash.isNotBlank()) messagesDao.resolveLocalMessageHash(msg.replyToHash) else "",
                replyQuote = msg.replyQuote,
                timestampMs = msg.timestampMs,
                readAtMs = 0L,
            ),
        )
    }

    override fun storeInboundTelemetrySample(sample: InboundTelemetrySample) {
        telemetryDao.upsertSample(
            sampleId = sample.sampleId,
            senderDestHash = sample.senderDestHash,
            metadataJson = sample.metadataJson,
            timestampMs = sample.timestampMs,
        )
    }

    override fun rememberContactPublicKeyIfVerified(destHash: String, publicKeyHex: String) {
        val existing = contactsDao.getContact(destHash) ?: return
        if (existing.publicKeyHex.length == 128) return
        if (!LxmaUriCodec.isPublicKeyMatchingLxmfDest(publicKeyHex, destHash)) return
        contactsDao.upsertContact(
            destHash = existing.destHash,
            displayName = existing.displayName,
            identityHash = existing.identityHash,
            publicKeyHex = publicKeyHex,
            trustState = existing.trustState,
            avatarPath = existing.avatarPath,
            verifiedAtMs = existing.verifiedAtMs,
        )
    }

    override fun getGroupDisplayName(groupIdHex: String): String? =
        contactsDao.getGroup(groupIdHex)?.name

    override fun markPeerSupportsReadReceipts(destHash: String) {
        contactsDao.markSupportsReadReceipts(destHash)
    }

    override fun markPeerCapabilities(destHash: String, mask: Int) {
        contactsDao.markPeerCapabilities(destHash, mask)
    }

    override fun recordInboundReadReceipt(senderDestHash: String, targetMessageHashes: List<String>, readAtMs: Long) {
        messagesDao.markOutgoingMessagesReadByPeer(senderDestHash, targetMessageHashes, readAtMs)
    }

    override fun recordInboundTyping(conversationId: String, senderDestHash: String, kind: TypingKind?, ttlMs: Long) {
        RelaisTypingStateStore.recordTyping(conversationId, senderDestHash, kind, ttlMs)
    }

    override fun clearInboundTyping(conversationId: String, senderDestHash: String) {
        RelaisTypingStateStore.clearSenderInConversation(conversationId, senderDestHash)
    }
}
