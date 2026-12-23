package fr.sakemaer.relais.desktop.engine

import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.platform.DesktopMediaPreviewExtractor
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.features.media.domain.MediaPreviewMetadata
import fr.sakemaer.relais.features.messaging.domain.TypingIndicatorPolicy
import fr.sakemaer.relais.features.messaging.domain.model.PeerTypingState
import fr.sakemaer.relais.features.messaging.domain.model.TypingKind
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundMessageToPersist
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundStoragePort
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundTelemetrySample
import fr.sakemaer.relais.features.privacy.domain.model.GroupMembershipVerdict
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.features.privacy.domain.model.TrustVerdict
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.core.sanitizeLocalFileName
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.ConcurrentHashMap

class DesktopInboundStorageAdapter(
    private val identityDao: DesktopIdentityNetworkDao,
    private val contactsDao: DesktopContactsGroupsDao,
    private val messagesDao: DesktopMessagesDao,
    private val vault: DesktopVault,
    private val typingStates: ConcurrentHashMap<String, MutableMap<String, PeerTypingState>>,
    private val onInboundMessageStored: () -> Unit,
) : InboundStoragePort {

    override fun getPrivacySettings(): PrivacySettings = identityDao.loadAppSettings().privacy

    override fun getContactTrust(destHash: String): Pair<TrustVerdict?, String?> {
        val c = contactsDao.getContact(destHash) ?: return null to null
        val verdict = when {
            c.isBlocked -> TrustVerdict.BLOCKED
            c.isTrusted -> TrustVerdict.TRUSTED
            else -> TrustVerdict.REQUEST_PENDING
        }
        return verdict to c.displayName
    }

    override fun createPendingRequestContact(destHash: String, displayName: String) {
        val ann = identityDao.listAnnounces().firstOrNull { it.destHash.equals(destHash, ignoreCase = true) }
        contactsDao.upsertContact(
            destHash = destHash,
            displayName = ann?.displayName?.ifBlank { displayName } ?: displayName,
            identityHash = ann?.identityHash.orEmpty(),
            publicKeyHex = ann?.publicKeyHex.orEmpty(),
            trustState = "REQUEST_PENDING",
        )
    }

    override fun getGroupState(groupIdHex: String, senderDestHash: String): Pair<GroupMembershipVerdict?, Boolean> {
        val group = contactsDao.getGroup(groupIdHex) ?: return null to false
        val verdict = when (group.membershipState) {
            "ACTIVE" -> GroupMembershipVerdict.JOINED
            "PENDING_INVITE" -> GroupMembershipVerdict.INVITED
            else -> GroupMembershipVerdict.LEFT
        }
        val isMember = contactsDao.listGroupMembers(groupIdHex).any {
            it.memberDestHash.equals(senderDestHash, ignoreCase = true)
        }
        return verdict to isMember
    }

    override fun upsertGroupInviteIfNew(
        groupIdHex: String,
        groupName: String,
        invitedByHash: String,
        members: List<LxmfGroupCodec.GroupMemberDescriptor>,
    ): Boolean {
        val existing = contactsDao.getGroup(groupIdHex)
        val targetState = if (existing?.membershipState == "ACTIVE") "ACTIVE" else "PENDING_INVITE"
        contactsDao.upsertGroup(groupIdHex, groupName.ifBlank { existing?.name ?: "Group" }, targetState, invitedByHash)
        members.forEach { m ->
            contactsDao.addGroupMember(groupIdHex, m.destHashHex, m.displayName, m.publicKeyHex.orEmpty())
        }
        return existing == null
    }

    override fun upsertGroupInvite(
        groupIdHex: String,
        groupName: String,
        invitedByHash: String,
        members: List<LxmfGroupCodec.GroupMemberDescriptor>,
    ) {
        upsertGroupInviteIfNew(groupIdHex, groupName, invitedByHash, members)
    }

    override fun applyGroupMutation(envelope: LxmfGroupCodec.GroupEnvelope, senderDestHash: String) {
        when (envelope.action) {
            LxmfGroupCodec.GroupAction.RENAME -> {
                if (envelope.groupName.isNotBlank()) {
                    contactsDao.upsertGroup(envelope.groupIdHex, envelope.groupName, "ACTIVE")
                }
            }
            LxmfGroupCodec.GroupAction.MEMBER_ADD -> {
                envelope.members.forEach { m ->
                    contactsDao.addGroupMember(envelope.groupIdHex, m.destHashHex, m.displayName, m.publicKeyHex.orEmpty())
                }
            }
            LxmfGroupCodec.GroupAction.MEMBER_LEAVE -> {
                contactsDao.deactivateGroupMember(envelope.groupIdHex, senderDestHash)
            }
            LxmfGroupCodec.GroupAction.INVITE,
            LxmfGroupCodec.GroupAction.MESSAGE,
            -> Unit
        }
    }

    override fun storeInboundReactionIfNew(
        targetHash: String,
        conversationId: String,
        senderHash: String,
        emoji: String,
        tsMs: Long,
    ): Boolean = messagesDao.toggleReaction(targetHash, conversationId, senderHash, emoji, remove = false)

    override fun storeInboundReaction(
        targetHash: String,
        conversationId: String,
        senderHash: String,
        emoji: String,
        tsMs: Long,
    ) {
        messagesDao.toggleReaction(targetHash, conversationId, senderHash, emoji, remove = false)
    }

    override fun removeInboundReaction(targetHash: String, conversationId: String, senderHash: String, emoji: String) {
        messagesDao.toggleReaction(targetHash, conversationId, senderHash, emoji, remove = true)
    }

    override fun hasStoredMessage(messageHash: String): Boolean = messagesDao.hasMessage(messageHash)

    override fun storeInboundMessageIfNew(msg: InboundMessageToPersist): Boolean {
        if (messagesDao.hasMessage(msg.messageHash)) return false
        storeInboundMessage(msg)
        return true
    }

    override fun storeInboundMessage(msg: InboundMessageToPersist) {
        val att = msg.attachment
        var durMs = att?.durationMs ?: 0L
        var metaJson = msg.metadataJson
        val kind = runCatching { SharedMessageKind.valueOf(msg.kind) }.getOrDefault(SharedMessageKind.TEXT)
        val attPath = when {
            msg.maskMediaForRequest || att == null -> ""
            att.spooledFilePath != null -> {
                val spoolFile = File(att.spooledFilePath)
                try {
                    if (spoolFile.isFile) {
                        val preview = if (kind == SharedMessageKind.VIDEO) {
                            DesktopMediaPreviewExtractor.extractVideoPreview(spoolFile, vault.dirs.exportCacheDir)
                        } else null
                        val saved = FileInputStream(spoolFile).use { vault.saveAttachmentStream(it) }
                        if (preview != null) {
                            if (durMs <= 0L) durMs = preview.durationMs
                            if (saved.isNotBlank() && preview.thumbJpegBytes != null) {
                                vault.saveThumbnailBytes(saved, preview.thumbJpegBytes)
                            }
                            if (metaJson.isBlank()) {
                                metaJson = MediaPreviewMetadata.encode(preview.width, preview.height)
                            }
                        }
                        saved
                    } else ""
                } finally {
                    runCatching { spoolFile.delete() }
                }
            }
            att.bytes.isNotEmpty() -> {
                val saved = vault.saveAttachmentBytes(att.bytes)
                if (kind == SharedMessageKind.IMAGE && metaJson.isBlank()) {
                    val (w, h) = DesktopMediaPreviewExtractor.readImageDimensions(att.bytes)
                    metaJson = MediaPreviewMetadata.encode(w, h)
                } else if (kind == SharedMessageKind.VIDEO && saved.isNotBlank()) {
                    DesktopOsPaths.ensurePrivateDir(vault.dirs.exportCacheDir, vault.dirs.os)
                    val tmp = File(vault.dirs.exportCacheDir, "vin_${System.nanoTime()}.mp4")
                    try {
                        if (vault.exportAttachmentToFile(saved, tmp)) {
                            val preview = DesktopMediaPreviewExtractor.extractVideoPreview(tmp, vault.dirs.exportCacheDir)
                            if (durMs <= 0L) durMs = preview.durationMs
                            preview.thumbJpegBytes?.let { vault.saveThumbnailBytes(saved, it) }
                            if (metaJson.isBlank()) {
                                metaJson = MediaPreviewMetadata.encode(preview.width, preview.height)
                            }
                        }
                    } finally {
                        runCatching { tmp.delete() }
                    }
                }
                saved
            }
            else -> ""
        }
        messagesDao.upsertMessage(
            SharedMessage(
                messageHash = msg.messageHash,
                conversationId = msg.conversationId,
                isGroup = msg.isGroup,
                senderDestHash = msg.senderDestHash,
                outgoing = false,
                body = msg.body,
                kind = kind,
                deliveryState = SharedDeliveryState.DELIVERED,
                attachmentPath = attPath,
                attachmentMime = att?.mimeType.orEmpty(),
                attachmentName = att?.fileName?.let { sanitizeLocalFileName(it) }.orEmpty(),
                attachmentSizeBytes = att?.byteSize ?: 0L,
                mediaDurationMs = durMs,
                metadataJson = metaJson,
                replyToHash = if (msg.replyToHash.isNotBlank()) messagesDao.resolveLocalMessageHash(msg.replyToHash) else "",
                replyQuote = msg.replyQuote,
                timestampMs = msg.timestampMs,
            ),
            readAtMs = 0L,
        )
        onInboundMessageStored()
    }

    override fun storeInboundTelemetrySample(sample: InboundTelemetrySample) {
        contactsDao.insertTelemetrySample(sample.sampleId, sample.senderDestHash, sample.metadataJson, sample.timestampMs)
    }

    override fun rememberContactPublicKeyIfVerified(destHash: String, publicKeyHex: String) {
        val cleanPk = publicKeyHex.trim().lowercase()
        if (cleanPk.length != 128) return
        val existing = contactsDao.getContact(destHash) ?: return
        if (existing.isTrusted && existing.publicKeyHex.isBlank()) {
            contactsDao.upsertContact(
                destHash = existing.destHash,
                displayName = existing.displayName,
                identityHash = existing.identityHash,
                publicKeyHex = cleanPk,
                trustState = "TRUSTED",
                customName = existing.customName,
            )
        }
    }

    override fun getGroupDisplayName(groupIdHex: String): String? =
        contactsDao.getGroup(groupIdHex)?.name

    override fun markPeerCapabilities(destHash: String, mask: Int) {
        if (mask == 0) return
        val existing = contactsDao.getContact(destHash) ?: return
        val merged = existing.capabilitiesMask or mask
        if (merged != existing.capabilitiesMask) {
            contactsDao.updateCapabilities(destHash, merged)
        }
    }

    override fun recordInboundReadReceipt(senderDestHash: String, targetMessageHashes: List<String>, readAtMs: Long) {
        messagesDao.markOutgoingMessagesReadByPeer(senderDestHash, targetMessageHashes, readAtMs)
    }

    override fun recordInboundTyping(conversationId: String, senderDestHash: String, kind: TypingKind?, ttlMs: Long) {
        val convKey = conversationId.trim().lowercase()
        val senderKey = senderDestHash.trim().lowercase()
        if (kind == null) {
            typingStates[convKey]?.remove(senderKey)
            return
        }
        val effectiveTtl = ttlMs.coerceIn(1_500L, 15_000L).takeIf { it > 0L } ?: TypingIndicatorPolicy.DEFAULT_DISPLAY_TTL_MS
        val map = typingStates.getOrPut(convKey) { ConcurrentHashMap() }
        map[senderKey] = PeerTypingState(convKey, senderKey, kind, System.currentTimeMillis() + effectiveTtl)
    }

    override fun clearInboundTyping(conversationId: String, senderDestHash: String) {
        typingStates[conversationId.trim().lowercase()]?.remove(senderDestHash.trim().lowercase())
    }
}
