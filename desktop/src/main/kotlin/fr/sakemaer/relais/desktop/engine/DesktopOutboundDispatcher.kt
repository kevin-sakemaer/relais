package fr.sakemaer.relais.desktop.engine

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.features.messaging.domain.TypingIndicatorPolicy
import fr.sakemaer.relais.features.messaging.domain.model.TypingKind
import fr.sakemaer.relais.features.messaging.domain.usecase.ReadReceiptDeliveryPolicy
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfInteractionCodec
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

    private fun buildAttachmentFields(
        fields: MutableMap<Int, Any?>,
        kind: SharedMessageKind,
        attName: String,
        bytes: ByteArray,
    ) {
        when (kind) {
            SharedMessageKind.IMAGE -> fields.putAll(
                LxmfAttachmentsCodec.encodeFields(image = LxmfAttachmentsCodec.ImageAttachment(attName.substringAfterLast('.', "jpg"), bytes)),
            )
            SharedMessageKind.AUDIO -> fields.putAll(
                LxmfAttachmentsCodec.encodeFields(audio = LxmfAttachmentsCodec.AudioAttachment(LxmfAttachmentsCodec.AUDIO_MODE_OPUS, bytes)),
            )
            else -> fields.putAll(
                LxmfAttachmentsCodec.encodeFields(files = listOf(LxmfAttachmentsCodec.FileAttachment(attName.ifBlank { "file.bin" }, bytes))),
            )
        }
    }

    private fun buildGroupEnvelope(convId: String, localDestHex: String): Pair<Map<Int, Any?>, List<String>> {
        val g = contactsDao.getGroup(convId)
        val members = contactsDao.listGroupMembers(convId).map {
            LxmfGroupCodec.GroupMemberDescriptor(it.memberDestHash, it.displayName, it.publicKeyHex.takeIf { p -> p.length == 128 })
        }
        val fields = LxmfGroupCodec.encodeFields(
            LxmfGroupCodec.GroupEnvelope(convId, LxmfGroupCodec.GroupAction.MESSAGE, g?.name.orEmpty(), members, localDestHex),
        )
        val targets = members.map { it.destHashHex }.filter { !it.equals(localDestHex, ignoreCase = true) }
        return fields to targets
    }

    suspend fun sendTextOrMedia(
        router: LxmfRouter,
        transport: RnsTransport,
        convId: String,
        isGroup: Boolean,
        body: String,
        kind: SharedMessageKind = SharedMessageKind.TEXT,
        plainBytes: ByteArray? = null,
        attName: String = "",
        attMime: String = "",
        mediaDurationMs: Long = 0L,
        replyTo: SharedMessage? = null,
        onStateUpdated: (() -> Unit)? = null,
    ) {
        val vaultPath = if (plainBytes != null) vault.saveAttachmentBytes(plainBytes) else ""
        val msgHash = RelaisCryptoPrimitives.sha256Hex("${router.deliveryDestHex}:$convId:${System.nanoTime()}".toByteArray())
        val isSelf = convId == SharedConstants.SELF_NOTE_ID
        val computedReplyQuote = replyTo?.let { formatSharedReplyPreview(it.kind.name, it.body, it.attachmentName) }.orEmpty()
        val localMsg = SharedMessage(
            messageHash = msgHash,
            conversationId = convId,
            isGroup = isGroup,
            senderDestHash = router.deliveryDestHex.lowercase(),
            outgoing = true,
            body = body,
            kind = kind,
            deliveryState = if (isSelf) SharedDeliveryState.DELIVERED else SharedDeliveryState.SENDING,
            attachmentPath = vaultPath,
            attachmentMime = attMime,
            attachmentName = attName,
            attachmentSizeBytes = plainBytes?.size?.toLong() ?: 0L,
            mediaDurationMs = mediaDurationMs,
            replyToHash = replyTo?.messageHash.orEmpty(),
            replyQuote = computedReplyQuote,
            timestampMs = System.currentTimeMillis(),
            deliveredAtMs = if (isSelf) System.currentTimeMillis() else 0L,
            peerReadAtMs = if (isSelf) System.currentTimeMillis() else 0L,
        )
        messagesDao.upsertMessage(localMsg)
        onStateUpdated?.invoke()
        if (isSelf) return
        dispatchPreparedMessage(router, transport, msgHash, convId, isGroup, body, kind, plainBytes, attName, replyTo?.messageHash.orEmpty(), computedReplyQuote, onStateUpdated)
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
        val bytes = if (m.attachmentPath.isNotBlank()) vault.readAttachmentBytes(m.attachmentPath) else null
        dispatchPreparedMessage(router, transport, m.messageHash, m.conversationId, m.isGroup, m.body, m.kind, bytes, m.attachmentName, m.replyToHash, m.replyQuote, onStateUpdated)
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

    private suspend fun dispatchPreparedMessage(
        router: LxmfRouter,
        transport: RnsTransport,
        msgHash: String,
        convId: String,
        isGroup: Boolean,
        body: String,
        kind: SharedMessageKind,
        plainBytes: ByteArray?,
        attName: String,
        replyToHash: String,
        computedReplyQuote: String,
        onStateUpdated: (() -> Unit)?,
    ) {
        val fields = LinkedHashMap<Int, Any?>()
        fields[LxmfConstants.FIELD_CLIENT_CAPABILITIES] = LxmfConstants.CAP_DEFAULT_MASK
        if (replyToHash.isNotBlank()) fields.putAll(LxmfInteractionCodec.encodeReplyFields(replyToHash, computedReplyQuote))
        if (plainBytes != null) buildAttachmentFields(fields, kind, attName, plainBytes)
        val targets = if (isGroup) {
            val (gFields, gTargets) = buildGroupEnvelope(convId, router.deliveryDestHex)
            fields.putAll(gFields)
            gTargets
        } else {
            listOf(convId)
        }

        val serializeSmall = plainBytes == null || plainBytes.size <= SMALL_SERIALIZE_LIMIT_BYTES
        var anyDelivered = false
        var anyPropagated = false
        withTrackedUpload(msgHash, plainBytes != null, onStateUpdated) { progressCb ->
            for (target in targets) {
                val destBytes = runCatching { RelaisCryptoPrimitives.hexToBytes(target) }.getOrNull() ?: continue
                val res = withPeerLockIfSmall(target, serializeSmall) {
                    router.sendMessage(
                        destinationHash16 = destBytes,
                        content = body,
                        fields = fields,
                        recipientIdentityHint = resolveRecipientIdentity(target, transport),
                        preferDirectLink = plainBytes != null,
                        onMessageHashComputed = { wire -> messagesDao.linkWireHash(wire, msgHash, target) },
                        onProgress = progressCb,
                    )
                }
                when (res.outcome) {
                    LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT,
                    LxmfRouter.DeliveryOutcome.DELIVERED_OPPORTUNISTIC -> anyDelivered = true
                    LxmfRouter.DeliveryOutcome.DELIVERED_PROPAGATED -> anyPropagated = true
                    LxmfRouter.DeliveryOutcome.FAILED_NO_PATH,
                    LxmfRouter.DeliveryOutcome.FAILED_REJECTED -> {
                        val alreadyRead = !isGroup && (messagesDao.getMessage(msgHash)?.peerReadAtMs ?: 0L) > 0L
                        if (alreadyRead) anyDelivered = true
                        else messagesDao.enqueueOutbound(UUID.randomUUID().toString(), msgHash, target, if (isGroup) convId else "")
                    }
                }
            }
            if (anyDelivered) {
                messagesDao.updateDeliveryState(msgHash, SharedDeliveryState.DELIVERED, System.currentTimeMillis())
            } else if (anyPropagated) {
                messagesDao.updateDeliveryState(msgHash, SharedDeliveryState.SENT, 0L)
            }
        }
    }

    suspend fun flushOutboundQueue(
        router: LxmfRouter,
        transport: RnsTransport,
        onStateUpdated: (() -> Unit)? = null,
    ) {
        val (receiptItems, msgItems) = messagesDao.listDueQueueEntries()
            .partition { ReadReceiptDeliveryPolicy.isReadReceiptQueueReason(it.reason) }
        if (receiptItems.isNotEmpty()) {
            DesktopReadReceiptDispatcher.flushPendingReadReceipts(contactsDao, messagesDao, receiptItems, inFlightMessages) { targetHex, fields ->
                val destBytes = RelaisCryptoPrimitives.hexToBytes(targetHex)
                withPeerLockIfSmall(targetHex, serialize = true) {
                    router.sendMessage(
                        destinationHash16 = destBytes,
                        fields = fields,
                        recipientIdentityHint = resolveRecipientIdentity(targetHex, transport),
                        allowPropagatedFallback = true,
                    ).outcome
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
                val bytes = if (m.attachmentPath.isNotBlank()) vault.readAttachmentBytes(m.attachmentPath) else null
                val fields = LinkedHashMap<Int, Any?>()
                fields[LxmfConstants.FIELD_CLIENT_CAPABILITIES] = LxmfConstants.CAP_DEFAULT_MASK
                if (m.replyToHash.isNotBlank()) {
                    fields.putAll(LxmfInteractionCodec.encodeReplyFields(m.replyToHash, m.replyQuote))
                }
                if (bytes != null) buildAttachmentFields(fields, m.kind, m.attachmentName, bytes)
                if (entry.groupId.isNotBlank()) {
                    fields.putAll(buildGroupEnvelope(entry.groupId, router.deliveryDestHex).first)
                }
                val destBytes = runCatching { RelaisCryptoPrimitives.hexToBytes(entry.targetDestHash) }.getOrNull() ?: continue
                withTrackedUpload(m.messageHash, bytes != null, onStateUpdated) { progressCb ->
                    val res = withPeerLockIfSmall(entry.targetDestHash, bytes == null || bytes.size <= SMALL_SERIALIZE_LIMIT_BYTES) {
                        router.sendMessage(
                            destinationHash16 = destBytes,
                            content = m.body,
                            fields = fields,
                            recipientIdentityHint = resolveRecipientIdentity(entry.targetDestHash, transport),
                            preferDirectLink = bytes != null,
                            onMessageHashComputed = { wire -> messagesDao.linkWireHash(wire, m.messageHash, entry.targetDestHash) },
                            onProgress = progressCb,
                        )
                    }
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

    fun sendReadReceipts(
        scope: CoroutineScope,
        router: LxmfRouter?,
        transport: RnsTransport?,
        convId: String,
        hashes: List<String>,
    ) {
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
                DesktopReadReceiptDispatcher.sendReadReceipts(messagesDao, cleanPeer, validHashes, nowMs) { _, fields ->
                    router.sendMessage(
                        destinationHash16 = destBytes,
                        fields = fields,
                        recipientIdentityHint = hint,
                        allowPropagatedFallback = true,
                    ).outcome
                }
            }
        }
    }

    companion object {
        private const val SMALL_SERIALIZE_LIMIT_BYTES = 65_536
    }
}
