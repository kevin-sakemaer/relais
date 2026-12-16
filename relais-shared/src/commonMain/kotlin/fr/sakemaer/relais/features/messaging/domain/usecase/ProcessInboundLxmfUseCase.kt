package fr.sakemaer.relais.features.messaging.domain.usecase

import fr.sakemaer.relais.core.time.WallClock
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfContactCardCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfInteractionCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.lxmf.LxmfReadReceiptCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfTelemetryCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfTypingCodec
import fr.sakemaer.relais.reticulum.lxmf.TelemetryFullStreamEntry
import fr.sakemaer.relais.features.messaging.domain.model.TypingKind
import fr.sakemaer.relais.features.privacy.domain.model.InboundGroupDecision
import fr.sakemaer.relais.features.privacy.domain.model.InboundMessageDecision
import fr.sakemaer.relais.features.privacy.domain.model.TrustVerdict
import fr.sakemaer.relais.features.privacy.domain.policy.InboundTrustPolicy
import java.util.UUID

/**
 * Pure Kotlin inbound LXMF processor handling trust firewall, groups, reactions, replies,
 * contact cards, locations, telemetry, voice notes, images, videos, and files.
 */
class ProcessInboundLxmfUseCase(
    private val storage: InboundStoragePort,
    private val wallClock: WallClock,
) {
    fun execute(msg: LxmfMessage): InboundNotificationEvent? {
        val srcHex = msg.sourceHex.lowercase()
        val settings = storage.getPrivacySettings()
        val (trust, knownName) = storage.getContactTrust(srcHex)
        val groupEnv = LxmfGroupCodec.decode(msg.fields)
        val tsMs = (msg.timestampSeconds * 1000.0).toLong().takeIf { it > 0L } ?: wallClock.currentTimeMillis()
        val msgId = msg.messageHashHex.ifBlank { UUID.randomUUID().toString() }

        if (groupEnv != null) {
            return handleGroupMessage(msg, srcHex, trust, knownName, groupEnv, tsMs, msgId)
        }

        val decision = InboundTrustPolicy.evaluateDirectMessage(trust, settings)
        if (decision == InboundMessageDecision.DROP_SILENTLY) {
            return null
        }

        val capMask = LxmfReadReceiptCodec.decodeCapabilitiesMask(msg.fields)
        val decodedReceipt = LxmfReadReceiptCodec.decodeReadReceipt(msg.fields)
        val decodedTyping = LxmfTypingCodec.decodeTypingIndicator(msg.fields)

        if (isPureTypingSignal(msg, decodedTyping)) {
            if (decision == InboundMessageDecision.ACCEPT_INBOX) {
                storage.markPeerCapabilities(srcHex, capMask or LxmfConstants.CAP_TYPING_INDICATOR)
                if (settings.typingIndicatorsEnabled) {
                    storage.recordInboundTyping(srcHex, srcHex, decodedTyping!!.toTypingKindOrNull(), decodedTyping.ttlMs)
                }
            }
            return null
        }

        val isPureReadReceipt = decodedReceipt != null &&
            msg.content.isBlank() &&
            msg.fields[LxmfConstants.FIELD_IMAGE] == null &&
            msg.fields[LxmfConstants.FIELD_AUDIO] == null &&
            msg.fields[LxmfConstants.FIELD_FILE_ATTACHMENTS] == null &&
            msg.fields[LxmfConstants.FIELD_TELEMETRY] == null &&
            LxmfInteractionCodec.decodeReaction(msg.fields) == null &&
            LxmfContactCardCodec.decode(msg.fields, msg.content) == null

        val effectiveCaps = capMask or (if (decodedReceipt != null) LxmfConstants.CAP_READ_RECEIPTS else 0)
        if (decodedReceipt != null) {
            if (decision == InboundMessageDecision.ACCEPT_INBOX) {
                storage.markPeerCapabilities(srcHex, effectiveCaps)
                val nowMs = wallClock.currentTimeMillis()
                val effectiveReadAtMs = decodedReceipt.readAtMs.takeIf { it in 1L..(nowMs + 300_000L) } ?: nowMs
                storage.recordInboundReadReceipt(srcHex, decodedReceipt.targetMessageHashes, effectiveReadAtMs)
            }
            if (isPureReadReceipt) return null
        }

        val ownTelemetry = LxmfTelemetryCodec.decodeFullTelemetryFromFields(msg.fields)
            .filter { it.peerHash == null || it.peerHash!!.contentEquals(msg.sourceHash) }
        val isPureSilentTelemetry = ownTelemetry.isNotEmpty() &&
            !LxmfTelemetryCodec.isExplicitLocationPin(msg.fields) &&
            msg.content.isBlank() &&
            msg.fields[LxmfConstants.FIELD_IMAGE] == null &&
            msg.fields[LxmfConstants.FIELD_AUDIO] == null &&
            msg.fields[LxmfConstants.FIELD_FILE_ATTACHMENTS] == null &&
            LxmfInteractionCodec.decodeReaction(msg.fields) == null &&
            LxmfContactCardCodec.decode(msg.fields, msg.content) == null
        if (isPureSilentTelemetry) {
            if (decision == InboundMessageDecision.ACCEPT_INBOX) {
                if (effectiveCaps != 0) storage.markPeerCapabilities(srcHex, effectiveCaps)
                persistTelemetrySamples(
                    entries = InboundTelemetrySerializer.dedupeAndSort(ownTelemetry),
                    msgId = msgId,
                    senderDestHash = srcHex,
                    fallbackTsMs = tsMs,
                    isLive = true,
                )
            }
            return null
        }

        val senderName = knownName?.takeIf { it.isNotBlank() } ?: srcHex.take(8)
        if (effectiveCaps != 0 && decision == InboundMessageDecision.ACCEPT_INBOX) {
            storage.markPeerCapabilities(srcHex, effectiveCaps)
        }
        val maskMedia = decision != InboundMessageDecision.ACCEPT_INBOX
        val createPendingRequest = decision == InboundMessageDecision.CREATE_REQUEST_INBOX

        return processConversationPayload(
            msg = msg,
            conversationId = srcHex,
            isGroup = false,
            senderDestHash = srcHex,
            senderName = senderName,
            notificationTitle = senderName,
            tsMs = tsMs,
            msgId = msgId,
            maskMedia = maskMedia,
            createPendingRequest = createPendingRequest,
        )
    }

    private fun handleGroupMessage(
        msg: LxmfMessage,
        srcHex: String,
        trust: TrustVerdict?,
        knownName: String?,
        env: LxmfGroupCodec.GroupEnvelope,
        tsMs: Long,
        msgId: String,
    ): InboundNotificationEvent? {
        val (groupState, isMember) = storage.getGroupState(env.groupIdHex, srcHex)
        val decision = InboundTrustPolicy.evaluateGroupEnvelope(
            senderTrust = trust,
            existingGroupState = groupState,
            senderIsMemberOfGroup = isMember,
            action = env.action,
        )
        if (decision == InboundGroupDecision.DROP_SILENTLY) return null
        val capMask = LxmfReadReceiptCodec.decodeCapabilitiesMask(msg.fields)
        val decodedTyping = LxmfTypingCodec.decodeTypingIndicator(msg.fields)
        if (trust == TrustVerdict.TRUSTED) {
            val groupCap = capMask or (if (decodedTyping != null) LxmfConstants.CAP_TYPING_INDICATOR else 0)
            if (groupCap != 0) storage.markPeerCapabilities(srcHex, groupCap)
        }
        if (env.action == LxmfGroupCodec.GroupAction.MESSAGE && isPureTypingSignal(msg, decodedTyping)) {
            if (storage.getPrivacySettings().typingIndicatorsEnabled) {
                storage.recordInboundTyping(env.groupIdHex, srcHex, decodedTyping!!.toTypingKindOrNull(), decodedTyping.ttlMs)
            }
            return null
        }

        val senderName = knownName?.takeIf { it.isNotBlank() }
            ?: env.members.firstOrNull { it.destHashHex == srcHex }?.displayName
            ?: srcHex.take(8)

        if (decision == InboundGroupDecision.CREATE_OR_UPDATE_INVITE) {
            val isNewInvite = storage.upsertGroupInviteIfNew(env.groupIdHex, env.groupName, srcHex, env.members)
            return if (isNewInvite) {
                InboundNotificationEvent(
                    conversationId = env.groupIdHex,
                    title = env.groupName.ifBlank { "Group" },
                    preview = senderName,
                    messageHash = msgId,
                    timestampMs = tsMs,
                )
            } else null
        }

        if (env.action != LxmfGroupCodec.GroupAction.MESSAGE) {
            storage.applyGroupMutation(env, srcHex)
            if (msg.content.isBlank()) return null
        }

        val groupTitle = storage.getGroupDisplayName(env.groupIdHex) ?: env.groupName.ifBlank { "Group" }
        return processConversationPayload(
            msg = msg,
            conversationId = env.groupIdHex,
            isGroup = true,
            senderDestHash = srcHex,
            senderName = senderName,
            notificationTitle = "$groupTitle · $senderName",
            tsMs = tsMs,
            msgId = msgId,
            maskMedia = false,
        )
    }

    private fun processConversationPayload(
        msg: LxmfMessage,
        conversationId: String,
        isGroup: Boolean,
        senderDestHash: String,
        senderName: String,
        notificationTitle: String,
        tsMs: Long,
        msgId: String,
        maskMedia: Boolean,
        createPendingRequest: Boolean = false,
    ): InboundNotificationEvent? {
        val decodedReaction = LxmfInteractionCodec.decodeReaction(msg.fields)
        val decodedReply = LxmfInteractionCodec.decodeReply(msg.fields)
        val decodedAtt = if (maskMedia) LxmfAttachmentsCodec.DecodedAttachments() else LxmfAttachmentsCodec.decodeFields(msg.fields)
        val decodedCard = LxmfContactCardCodec.decode(msg.fields, msg.content)
        val ownTelemetry = LxmfTelemetryCodec.decodeFullTelemetryFromFields(msg.fields)
            .filter { it.peerHash == null || it.peerHash!!.contentEquals(msg.sourceHash) }
        val hasAttachments = decodedAtt.image != null || decodedAtt.audio != null || decodedAtt.files.isNotEmpty()

        if (decodedReaction != null) {
            var reactionInserted = false
            if (!maskMedia) {
                if (decodedReaction.isRemoval) {
                    storage.removeInboundReaction(decodedReaction.targetHashHex, conversationId, senderDestHash, decodedReaction.emoji)
                } else {
                    reactionInserted = storage.storeInboundReactionIfNew(decodedReaction.targetHashHex, conversationId, senderDestHash, decodedReaction.emoji, tsMs)
                }
            }
            val isPureReaction = (msg.content.isBlank() || msg.content.trim() == decodedReaction.emoji) &&
                !hasAttachments && decodedCard == null && ownTelemetry.isEmpty()
            if (isPureReaction) {
                return if (!maskMedia && !decodedReaction.isRemoval && reactionInserted) {
                    InboundNotificationEvent(conversationId, notificationTitle, decodedReaction.emoji, msgId, tsMs)
                } else null
            }
        }

        if (decodedCard != null) {
            decodedCard.publicKeyHex?.let { storage.rememberContactPublicKeyIfVerified(decodedCard.destHashHex, it) }
            val meta = """{"dest":"${decodedCard.destHashHex}","name":"${InboundTelemetrySerializer.escapeJson(decodedCard.displayName)}","pk":"${decodedCard.publicKeyHex.orEmpty()}","note":"${InboundTelemetrySerializer.escapeJson(decodedCard.introNote)}"}"""
            val bodyText = decodedCard.introNote.ifBlank { decodedCard.displayName }
            if (createPendingRequest) storage.createPendingRequestContact(senderDestHash, senderName)
            storage.clearInboundTyping(conversationId, senderDestHash)
            val storedNew = storage.storeInboundMessageIfNew(
                InboundMessageToPersist(
                    messageHash = msgId,
                    conversationId = conversationId,
                    isGroup = isGroup,
                    senderDestHash = senderDestHash,
                    senderNameHint = senderName,
                    body = bodyText,
                    kind = "CONTACT_CARD",
                    metadataJson = meta,
                    replyToHash = decodedReply?.replyToHashHex.orEmpty(),
                    replyQuote = decodedReply?.replyQuote.orEmpty(),
                    timestampMs = tsMs,
                    maskMediaForRequest = maskMedia,
                ),
            )
            return if (storedNew) InboundNotificationEvent(conversationId, notificationTitle, decodedCard.displayName, msgId, tsMs) else null
        }

        if (ownTelemetry.isNotEmpty()) {
            val entries = InboundTelemetrySerializer.dedupeAndSort(ownTelemetry)
            val isExplicitPinField = LxmfTelemetryCodec.isExplicitLocationPin(msg.fields)
            val isLegacyLiveLiteral = !hasAttachments && msg.content.trim().equals("LIVE", ignoreCase = true)
            val isExplicitLocationBubble = !hasAttachments && (isExplicitPinField || isLegacyLiveLiteral)
            val isLiveSample = !isExplicitPinField && (
                msg.fields[LxmfConstants.FIELD_COMMANDS] != null ||
                    isLegacyLiveLiteral ||
                    msg.content.isBlank() ||
                    msg.fields[LxmfConstants.FIELD_TELEMETRY_STREAM] != null
                )

            if (!maskMedia) {
                persistTelemetrySamples(
                    entries = entries,
                    msgId = msgId,
                    senderDestHash = senderDestHash,
                    fallbackTsMs = tsMs,
                    isLive = isLiveSample,
                )
            }

            if (isExplicitLocationBubble) {
                val primary = entries.last().snapshot
                if (primary.location != null) {
                    val primaryFixTsMs = InboundTelemetrySerializer.resolveFixTsMs(primary, tsMs)
                    val primaryMeta = InboundTelemetrySerializer.buildMetaJson(primary, isLive = isLegacyLiveLiteral)
                    if (createPendingRequest) storage.createPendingRequestContact(senderDestHash, senderName)
                    storage.clearInboundTyping(conversationId, senderDestHash)
                    val storedNew = storage.storeInboundMessageIfNew(
                        InboundMessageToPersist(
                            messageHash = msgId,
                            conversationId = conversationId,
                            isGroup = isGroup,
                            senderDestHash = senderDestHash,
                            senderNameHint = senderName,
                            body = msg.content.trim(),
                            kind = "LOCATION",
                            metadataJson = primaryMeta,
                            replyToHash = decodedReply?.replyToHashHex.orEmpty(),
                            replyQuote = decodedReply?.replyQuote.orEmpty(),
                            timestampMs = primaryFixTsMs,
                            maskMediaForRequest = maskMedia,
                        ),
                    )
                    return if (storedNew) {
                        InboundNotificationEvent(conversationId, notificationTitle, "📍 ${msg.content.ifBlank { "Location" }}", msgId, tsMs)
                    } else null
                }
            }
        }

        val attData: InboundAttachmentData? = InboundAttachmentClassifier.buildAttachmentData(decodedAtt)
        val kind = when (attData?.kind) {
            "IMAGE" -> "IMAGE"
            "VIDEO" -> "VIDEO"
            "AUDIO" -> "AUDIO"
            "FILE" -> "FILE"
            else -> "TEXT"
        }
        val effectiveBody = msg.content.trim()
        if (effectiveBody.isBlank() && attData == null) return null

        if (createPendingRequest) storage.createPendingRequestContact(senderDestHash, senderName)
        storage.clearInboundTyping(conversationId, senderDestHash)
        val storedNew = storage.storeInboundMessageIfNew(
            InboundMessageToPersist(
                messageHash = msgId,
                conversationId = conversationId,
                isGroup = isGroup,
                senderDestHash = senderDestHash,
                senderNameHint = senderName,
                body = effectiveBody,
                kind = kind,
                attachment = attData,
                replyToHash = decodedReply?.replyToHashHex.orEmpty(),
                replyQuote = decodedReply?.replyQuote.orEmpty(),
                timestampMs = tsMs,
                maskMediaForRequest = maskMedia,
            ),
        )
        val preview = effectiveBody.ifBlank { attData?.fileName ?: kind }
        return if (storedNew) InboundNotificationEvent(conversationId, notificationTitle, preview, msgId, tsMs) else null
    }

    private fun isPureTypingSignal(
        msg: LxmfMessage,
        decodedTyping: LxmfTypingCodec.DecodedTypingIndicator?,
    ): Boolean = decodedTyping != null &&
        msg.content.isBlank() &&
        msg.fields[LxmfConstants.FIELD_IMAGE] == null &&
        msg.fields[LxmfConstants.FIELD_AUDIO] == null &&
        msg.fields[LxmfConstants.FIELD_FILE_ATTACHMENTS] == null &&
        msg.fields[LxmfConstants.FIELD_TELEMETRY] == null &&
        LxmfReadReceiptCodec.decodeReadReceipt(msg.fields) == null &&
        LxmfInteractionCodec.decodeReaction(msg.fields) == null &&
        LxmfContactCardCodec.decode(msg.fields, msg.content) == null

    private fun LxmfTypingCodec.DecodedTypingIndicator.toTypingKindOrNull(): TypingKind? = when (activity) {
        LxmfTypingCodec.TypingActivity.STOP -> null
        LxmfTypingCodec.TypingActivity.TEXT -> TypingKind.TEXT
        LxmfTypingCodec.TypingActivity.VOICE -> TypingKind.VOICE
    }

    private fun persistTelemetrySamples(
        entries: List<TelemetryFullStreamEntry>,
        msgId: String,
        senderDestHash: String,
        fallbackTsMs: Long,
        isLive: Boolean,
    ) {
        entries.forEachIndexed { idx, entry ->
            val snap = entry.snapshot
            val sampleId = if (entries.size == 1) msgId else "$msgId#t$idx"
            val meta = InboundTelemetrySerializer.buildMetaJson(snap, isLive)
            val ts = InboundTelemetrySerializer.resolveFixTsMs(snap, fallbackTsMs)
            storage.storeInboundTelemetrySample(InboundTelemetrySample(sampleId, senderDestHash, meta, ts))
        }
    }
}
