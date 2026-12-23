package fr.sakemaer.relais.desktop.engine

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.features.media.domain.MediaPreviewMetadata
import fr.sakemaer.relais.features.media.domain.MediaQualityPolicy
import fr.sakemaer.relais.features.media.domain.MediaQualityTier
import fr.sakemaer.relais.features.messaging.domain.TypingIndicatorPolicy
import fr.sakemaer.relais.features.messaging.domain.model.TypingKind
import fr.sakemaer.relais.features.messaging.domain.usecase.OutboundDeliveryPolicy
import fr.sakemaer.relais.features.messaging.domain.usecase.ReadReceiptDeliveryPolicy
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.lxmf.LxmfTypingCodec
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import fr.sakemaer.relais.shared.core.OutboundTransferRegistry
import fr.sakemaer.relais.shared.core.SharedConstants
import fr.sakemaer.relais.shared.core.UploadCancelledException
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.core.toSharedDeliveryStateOrNull
import fr.sakemaer.relais.shared.ui.components.formatSharedReplyPreview
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileInputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Serializes small outbound LXMF sends per peer, distinguishes direct vs propagated delivery states,
 * preseeds recipient identities, links wire hashes on queued retries, and dispatches typing ephemerally.
 */
internal class DesktopOutboundDispatcher(
    private val identityDao: DesktopIdentityNetworkDao,
    private val contactsDao: DesktopContactsGroupsDao,
    private val messagesDao: DesktopMessagesDao,
    private val vault: DesktopVault,
    private val propagationSelector: DesktopPropagationSelector = DesktopPropagationSelector(identityDao),
    private val routeTracker: DesktopRouteTracker = DesktopRouteTracker(),
) {
    private val peerSendMutexes = ConcurrentHashMap<String, Mutex>()
    private val inFlightMessages = ConcurrentHashMap.newKeySet<String>()
    private val lastTypingSentByConv = ConcurrentHashMap<String, Pair<TypingKind?, Long>>()
    private val transferRegistry = OutboundTransferRegistry()

    fun currentUploadProgress(): Map<String, Float?> = transferRegistry.snapshotProgress()

    fun cancelUpload(messageHash: String, onStateUpdated: (() -> Unit)? = null) {
        transferRegistry.cancel(messageHash)
        messagesDao.removeQueueEntriesForMessage(messageHash)
        val cur = messagesDao.getMessage(messageHash)?.deliveryState
        if (cur == SharedDeliveryState.SENDING) {
            messagesDao.updateDeliveryState(messageHash, SharedDeliveryState.FAILED, 0L)
        }
        onStateUpdated?.invoke()
    }

    fun resolveRecipientIdentity(targetHex: String, transport: RnsTransport): RnsIdentity? {
        val clean = LxmaUriCodec.normalizeDestHashHex(targetHex) ?: return null
        val destBytes = RelaisCryptoPrimitives.hexToBytes(clean)
        transport.pathTable.recallIdentity(destBytes)?.let { return it }
        val pkHex = contactsDao.getContact(clean)?.publicKeyHex?.takeIf { it.length == 128 }
            ?: identityDao.listAnnounces().firstOrNull { it.destHash.equals(clean, ignoreCase = true) }
                ?.publicKeyHex?.takeIf { it.length == 128 }
            ?: return null
        return runCatching {
            val id = RnsIdentity.fromPublicKey(RelaisCryptoPrimitives.hexToBytes(pkHex))
            transport.pathTable.rememberIdentity(destBytes, id)
            id
        }.getOrNull()
    }

    private suspend fun <T> withPeerLockIfSmall(
        targetHex: String,
        serialize: Boolean,
        block: suspend () -> T,
    ): T {
        if (!serialize) return block()
        val mutex = peerSendMutexes.getOrPut(targetHex.lowercase()) { Mutex() }
        return mutex.withLock { block() }
    }

    suspend fun sendPreparedAttachment(
        router: LxmfRouter,
        transport: RnsTransport,
        convId: String,
        isGroup: Boolean,
        att: DesktopMediaSendHelper.PreparedDesktopAttachment,
        onStateUpdated: (() -> Unit)? = null,
        caption: String = "",
        replyTo: SharedMessage? = null,
    ) {
        val vaultPath = try {
            when {
                att.sourceFile != null -> FileInputStream(att.sourceFile).use { vault.saveAttachmentStream(it) }
                att.bytes != null -> vault.saveAttachmentBytes(att.bytes)
                else -> ""
            }
        } finally {
            if (att.isTempFile) runCatching { att.sourceFile?.delete() }
        }
        if (vaultPath.isNotBlank() && att.thumbJpegBytes != null) {
            vault.saveThumbnailBytes(vaultPath, att.thumbJpegBytes)
        }
        val metaJson = MediaPreviewMetadata.encode(att.width, att.height)
        sendVaultedMessage(router, transport, convId, isGroup, caption.trim(), att.kind, vaultPath, att.fileName, att.mimeType, att.sizeBytes, att.durationMs, replyTo, onStateUpdated, metaJson)
    }

    suspend fun sendTextOrMedia(
        router: LxmfRouter, transport: RnsTransport, convId: String, isGroup: Boolean, body: String,
        kind: SharedMessageKind = SharedMessageKind.TEXT, plainBytes: ByteArray? = null, attName: String = "",
        attMime: String = "", mediaDurationMs: Long = 0L, replyTo: SharedMessage? = null, onStateUpdated: (() -> Unit)? = null,
    ) {
        val vaultPath = if (plainBytes != null) vault.saveAttachmentBytes(plainBytes) else ""
        sendVaultedMessage(router, transport, convId, isGroup, body, kind, vaultPath, attName, attMime, plainBytes?.size?.toLong() ?: 0L, mediaDurationMs, replyTo, onStateUpdated)
    }

    private suspend fun sendVaultedMessage(
        router: LxmfRouter, transport: RnsTransport, convId: String, isGroup: Boolean, body: String, kind: SharedMessageKind,
        vaultPath: String, attName: String, attMime: String, attSizeBytes: Long, mediaDurationMs: Long, replyTo: SharedMessage?, onStateUpdated: (() -> Unit)?,
        metadataJson: String = "",
    ) {
        val msgHash = RelaisCryptoPrimitives.sha256Hex("${router.deliveryDestHex}:$convId:${System.nanoTime()}".toByteArray())
        val isSelf = convId == SharedConstants.SELF_NOTE_ID
        val computedReplyQuote = replyTo?.let { formatSharedReplyPreview(it.kind.name, it.body, it.attachmentName) }.orEmpty()
        val now = System.currentTimeMillis()
        val localMsg = SharedMessage(
            messageHash = msgHash, conversationId = convId, isGroup = isGroup, senderDestHash = router.deliveryDestHex.lowercase(),
            outgoing = true, body = body, kind = kind, deliveryState = if (isSelf) SharedDeliveryState.DELIVERED else SharedDeliveryState.SENDING,
            attachmentPath = vaultPath, attachmentMime = attMime, attachmentName = attName, attachmentSizeBytes = attSizeBytes,
            mediaDurationMs = mediaDurationMs, metadataJson = metadataJson, replyToHash = replyTo?.messageHash.orEmpty(), replyQuote = computedReplyQuote,
            timestampMs = now, deliveredAtMs = if (isSelf) now else 0L, peerReadAtMs = if (isSelf) now else 0L,
        )
        messagesDao.upsertMessage(localMsg)
        onStateUpdated?.invoke()
        if (isSelf) return
        dispatchExistingMessage(router, transport, localMsg, onStateUpdated)
    }

    suspend fun retryFailedMessage(
        router: LxmfRouter,
        transport: RnsTransport,
        messageHash: String,
        onStateUpdated: (() -> Unit)? = null,
    ) {
        val m = messagesDao.getMessage(messageHash) ?: return
        if (!m.outgoing || m.deliveryState != SharedDeliveryState.FAILED || m.conversationId == SharedConstants.SELF_NOTE_ID) return
        transferRegistry.clearCancelled(messageHash)
        messagesDao.removeQueueEntriesForMessage(messageHash)
        messagesDao.updateDeliveryState(messageHash, SharedDeliveryState.SENDING, 0L)
        onStateUpdated?.invoke()
        dispatchExistingMessage(router, transport, m.copy(deliveryState = SharedDeliveryState.SENDING), onStateUpdated)
    }

    private suspend fun withTrackedUpload(
        msgHash: String,
        trackUpload: Boolean,
        onStateUpdated: (() -> Unit)?,
        block: suspend (progressCb: ((Float) -> Unit)?) -> Unit,
    ) {
        if (trackUpload) {
            transferRegistry.setProgress(msgHash, null)
            onStateUpdated?.invoke()
        }
        try {
            val cb: ((Float) -> Unit)? = if (trackUpload) {
                { p -> transferRegistry.setProgress(msgHash, p); onStateUpdated?.invoke() }
            } else null
            transferRegistry.runCancellable(msgHash) { block(cb) }
        } catch (_: UploadCancelledException) {
            messagesDao.removeQueueEntriesForMessage(msgHash)
            if (messagesDao.getMessage(msgHash)?.deliveryState == SharedDeliveryState.SENDING) {
                messagesDao.updateDeliveryState(msgHash, SharedDeliveryState.FAILED, 0L)
            }
        } finally {
            if (trackUpload) transferRegistry.clearProgress(msgHash)
            onStateUpdated?.invoke()
        }
    }

    private fun estimatePayloadBytes(msg: SharedMessage): Int {
        val bodyBytes = msg.body.toByteArray(Charsets.UTF_8).size.toLong()
        val attBytes = msg.attachmentSizeBytes.coerceAtLeast(0L)
        return (bodyBytes + attBytes + 1024L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    suspend fun dispatchExistingMessage(
        router: LxmfRouter,
        transport: RnsTransport,
        msg: SharedMessage,
        onStateUpdated: (() -> Unit)?,
    ) {
        val prepared = DesktopStreamingOutboundHelper.buildPreparedWire(contactsDao, vault, msg, router.deliveryDestHex, messagesDao)
        val hasAttachment = msg.attachmentPath.isNotBlank()
        val propLimitKb = propagationSelector.activePropagationLimitKb(router, transport)
        val plan = OutboundDeliveryPolicy.choosePlan(estimatePayloadBytes(msg), propLimitKb)
        val allowProp = plan == OutboundDeliveryPolicy.Plan.DIRECT_OR_PROPAGATED
        val serializeSmall = !hasAttachment || msg.attachmentSizeBytes <= SMALL_SERIALIZE_LIMIT_BYTES
        var anyDelivered = false
        var anyPropagated = false
        val variantCache = HashMap<MediaQualityTier, LinkedHashMap<Int, Any?>>()
        try {
            withTrackedUpload(msg.messageHash, hasAttachment, onStateUpdated) { progressCb ->
                for (target in prepared.targets) {
                    val destBytes = runCatching { RelaisCryptoPrimitives.hexToBytes(target) }.getOrNull() ?: continue
                    val targetProfile = DesktopGroupMediaAdapter.resolveTargetProfile(target, identityDao, transport, routeTracker)
                    if (msg.isGroup && MediaQualityPolicy.shouldDeferTargetOnLora(msg.kind.name, msg.attachmentSizeBytes, targetProfile)) {
                        messagesDao.enqueueOutbound(UUID.randomUUID().toString(), msg.messageHash, target, msg.conversationId)
                        continue
                    }
                    val targetFields = if (msg.isGroup) {
                        DesktopGroupMediaAdapter.buildAdaptedFieldsForTarget(msg, targetProfile, prepared.fields, vault, variantCache, prepared.tempFiles)
                    } else prepared.fields
                    val res = withPeerLockIfSmall(target, serializeSmall) {
                        DesktopStreamingOutboundHelper.dispatchWire(
                            router, destBytes, msg.body, targetFields, resolveRecipientIdentity(target, transport),
                            !allowProp || hasAttachment, allowProp, prepared.useStreaming,
                            { wire -> messagesDao.linkWireHash(wire, msg.messageHash, target) }, progressCb,
                        )
                    }
                    if (!msg.isGroup) DesktopReadReceiptDispatcher.reconcilePiggybackedReceipts(messagesDao, target, targetFields, res.outcome)
                    when (res.outcome) {
                        LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT,
                        LxmfRouter.DeliveryOutcome.DELIVERED_OPPORTUNISTIC -> anyDelivered = true
                        LxmfRouter.DeliveryOutcome.DELIVERED_PROPAGATED -> anyPropagated = true
                        LxmfRouter.DeliveryOutcome.FAILED_NO_PATH,
                        LxmfRouter.DeliveryOutcome.FAILED_REJECTED -> {
                            val alreadyRead = !msg.isGroup && (messagesDao.getMessage(msg.messageHash)?.peerReadAtMs ?: 0L) > 0L
                            if (alreadyRead) anyDelivered = true
                            else messagesDao.enqueueOutbound(UUID.randomUUID().toString(), msg.messageHash, target, if (msg.isGroup) msg.conversationId else "")
                        }
                    }
                }
                if (anyDelivered) {
                    messagesDao.updateDeliveryState(msg.messageHash, SharedDeliveryState.DELIVERED, System.currentTimeMillis())
                } else if (anyPropagated) {
                    messagesDao.updateDeliveryState(msg.messageHash, SharedDeliveryState.SENT, 0L)
                }
            }
        } finally {
            prepared.tempFiles.forEach { runCatching { it.delete() } }
        }
    }

    suspend fun flushOutboundQueue(router: LxmfRouter, transport: RnsTransport, onStateUpdated: (() -> Unit)? = null, targetDestHash: String? = null) {
        val (receiptItems, msgItems) = messagesDao.listDueQueueEntries(targetDestHash = targetDestHash)
            .partition { ReadReceiptDeliveryPolicy.isReadReceiptQueueReason(it.reason) }
        if (receiptItems.isNotEmpty()) {
            val hasPath: (String) -> Boolean = { hex -> runCatching { transport.pathTable.hasPath(RelaisCryptoPrimitives.hexToBytes(hex)) }.getOrDefault(false) }
            DesktopReadReceiptDispatcher.flushPendingReadReceipts(contactsDao, messagesDao, receiptItems, inFlightMessages, hasPath, targetDestHash != null) { targetHex, fields, allowProp ->
                val destBytes = RelaisCryptoPrimitives.hexToBytes(targetHex)
                withPeerLockIfSmall(targetHex, serialize = true) {
                    router.sendMessage(destBytes, fields = fields, recipientIdentityHint = resolveRecipientIdentity(targetHex, transport), allowPropagatedFallback = allowProp).outcome
                }
            }
        }
        for (entry in msgItems) {
            if (transferRegistry.isCancelled(entry.messageHash)) {
                messagesDao.removeQueueEntriesForMessage(entry.messageHash)
                continue
            }
            if (!inFlightMessages.add(entry.messageHash)) continue
            try {
                val m = messagesDao.getMessage(entry.messageHash)
                if (m == null || (!m.isGroup && m.peerReadAtMs > 0L)) {
                    messagesDao.removeQueueEntry(entry.queueId)
                    continue
                }
                val targetProfile = DesktopGroupMediaAdapter.resolveTargetProfile(entry.targetDestHash, identityDao, transport, routeTracker)
                if (MediaQualityPolicy.shouldDeferTargetOnLora(m.kind.name, m.attachmentSizeBytes, targetProfile)) {
                    messagesDao.bumpQueueRetry(entry.queueId, entry.attempts)
                    continue
                }
                val hasAtt = m.attachmentPath.isNotBlank()
                val propLimitKb = propagationSelector.activePropagationLimitKb(router, transport)
                val plan = OutboundDeliveryPolicy.choosePlan(estimatePayloadBytes(m), propLimitKb)
                val allowProp = plan == OutboundDeliveryPolicy.Plan.DIRECT_OR_PROPAGATED
                val prepared = DesktopStreamingOutboundHelper.buildPreparedWire(contactsDao, vault, m, router.deliveryDestHex, messagesDao)
                try {
                    val fields = if (m.isGroup) {
                        DesktopGroupMediaAdapter.buildAdaptedFieldsForTarget(m, targetProfile, prepared.fields, vault, HashMap(), prepared.tempFiles)
                    } else prepared.fields
                    val destBytes = runCatching { RelaisCryptoPrimitives.hexToBytes(entry.targetDestHash) }.getOrNull() ?: continue
                    withTrackedUpload(m.messageHash, hasAtt, onStateUpdated) { progressCb ->
                        val res = withPeerLockIfSmall(entry.targetDestHash, !hasAtt || m.attachmentSizeBytes <= SMALL_SERIALIZE_LIMIT_BYTES) {
                            DesktopStreamingOutboundHelper.dispatchWire(
                                router, destBytes, m.body, fields, resolveRecipientIdentity(entry.targetDestHash, transport),
                                !allowProp || hasAtt, allowProp, prepared.useStreaming,
                                { wire -> messagesDao.linkWireHash(wire, m.messageHash, entry.targetDestHash) }, progressCb,
                            )
                        }
                        if (!m.isGroup) DesktopReadReceiptDispatcher.reconcilePiggybackedReceipts(messagesDao, entry.targetDestHash, fields, res.outcome)
                        val mappedState = res.outcome.toSharedDeliveryStateOrNull()
                        if (mappedState != null) {
                            messagesDao.removeQueueEntry(entry.queueId)
                            if (mappedState == SharedDeliveryState.DELIVERED) {
                                messagesDao.updateDeliveryState(m.messageHash, SharedDeliveryState.DELIVERED, System.currentTimeMillis())
                            } else if (m.deliveryState != SharedDeliveryState.DELIVERED) {
                                messagesDao.updateDeliveryState(m.messageHash, SharedDeliveryState.SENT, 0L)
                            }
                        } else {
                            messagesDao.bumpQueueRetry(entry.queueId, entry.attempts)
                        }
                    }
                } finally {
                    prepared.tempFiles.forEach { runCatching { it.delete() } }
                }
            } finally {
                inFlightMessages.remove(entry.messageHash)
            }
        }
    }

    fun sendTyping(
        scope: CoroutineScope,
        router: LxmfRouter,
        transport: RnsTransport,
        convId: String,
        active: Boolean,
    ) {
        if (identityDao.getSetting("typing_indicators_enabled") == "0") return
        val cleanConv = convId.trim().lowercase()
        if (cleanConv.isEmpty() || cleanConv == SharedConstants.SELF_NOTE_ID) return
        val c = contactsDao.getContact(cleanConv) ?: return
        val kind = if (active) TypingKind.TEXT else null
        val now = System.currentTimeMillis()
        val prev = lastTypingSentByConv[cleanConv]
        if (!TypingIndicatorPolicy.shouldTransmitActivity(kind, prev?.first, prev?.second ?: 0L, now)) return
        if (kind == null) lastTypingSentByConv.remove(cleanConv) else lastTypingSentByConv[cleanConv] = kind to now

        scope.launch {
            val act = if (active) LxmfTypingCodec.TypingActivity.TEXT else LxmfTypingCodec.TypingActivity.STOP
            val destBytes = runCatching { RelaisCryptoPrimitives.hexToBytes(c.destHash) }.getOrNull() ?: return@launch
            val fields = LxmfTypingCodec.encodeTypingFields(act, TypingIndicatorPolicy.DEFAULT_DISPLAY_TTL_MS)
            router.sendOpportunisticEphemeral(destBytes, fields, resolveRecipientIdentity(c.destHash, transport))
        }
    }

    fun flushPendingReadReceiptsIfAny(scope: CoroutineScope, router: LxmfRouter, transport: RnsTransport, peerDestHex: String) {
        if (!messagesDao.hasPendingReadReceiptsForPeer(peerDestHex)) return
        scope.launch { flushOutboundQueue(router, transport, null, peerDestHex) }
    }

    fun sendReadReceipts(scope: CoroutineScope, router: LxmfRouter?, transport: RnsTransport?, convId: String, hashes: List<String>) {
        if (hashes.isEmpty() || convId == SharedConstants.SELF_NOTE_ID) return
        val cleanPeer = LxmaUriCodec.normalizeDestHashHex(convId) ?: return
        val validHashes = ReadReceiptDeliveryPolicy.normalizeValidTargetHashes(hashes)
        if (validHashes.isEmpty()) return
        val nowMs = System.currentTimeMillis()
        if (router == null || transport == null) {
            DesktopReadReceiptDispatcher.enqueuePendingReadReceipts(messagesDao, cleanPeer, validHashes, nowMs, attempts = 0, nextRetryMs = nowMs)
            return
        }
        scope.launch {
            val destBytes = runCatching { RelaisCryptoPrimitives.hexToBytes(cleanPeer) }.getOrNull() ?: return@launch
            val hint = resolveRecipientIdentity(cleanPeer, transport)
            withPeerLockIfSmall(cleanPeer, serialize = true) {
                DesktopReadReceiptDispatcher.sendReadReceipts(messagesDao, cleanPeer, validHashes, nowMs) { _, fields, allowProp ->
                    router.sendMessage(destBytes, fields = fields, recipientIdentityHint = hint, allowPropagatedFallback = allowProp).outcome
                }
            }
        }
    }

    companion object {
        private const val SMALL_SERIALIZE_LIMIT_BYTES = 65_536
    }
}
