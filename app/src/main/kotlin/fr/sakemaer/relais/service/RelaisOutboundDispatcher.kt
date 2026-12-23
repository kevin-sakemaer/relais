package fr.sakemaer.relais.service

import android.content.Context
import android.util.Log
import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfContactCardCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfInteractionCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfReadReceiptCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.lxmf.LxmfTelemetryCodec
import fr.sakemaer.relais.data.db.ContactsAndGroupsDao
import fr.sakemaer.relais.data.db.ConversationType
import fr.sakemaer.relais.data.db.DeliveryState
import fr.sakemaer.relais.data.db.MessageKind
import fr.sakemaer.relais.data.db.MessageRow
import fr.sakemaer.relais.data.db.MessagesAndQueueDao
import fr.sakemaer.relais.data.db.NetworkAndCallsDao
import fr.sakemaer.relais.data.db.PendingOutboundRow
import fr.sakemaer.relais.data.db.RelaisDatabase
import fr.sakemaer.relais.features.messaging.domain.model.SelfNoteConversation
import fr.sakemaer.relais.features.messaging.domain.usecase.NodeMaintenancePolicy
import fr.sakemaer.relais.features.messaging.domain.usecase.OutboundDeliveryPolicy
import fr.sakemaer.relais.features.messaging.domain.usecase.ReadReceiptDeliveryPolicy
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import fr.sakemaer.relais.shared.core.OutboundTransferRegistry
import fr.sakemaer.relais.shared.core.UploadCancelledException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * Handles outbound LXMF delivery (direct/opportunistic/propagated) and transparent
 * `pending_outbound_queue` deferral & retry for oversized media and group fan-out.
 */
class RelaisOutboundDispatcher(
    private val db: RelaisDatabase,
    private val contactsDao: ContactsAndGroupsDao,
    private val messagesDao: MessagesAndQueueDao,
    private val networkDao: NetworkAndCallsDao,
    private val appContext: Context? = null,
) {
    private val inFlightMessages = ConcurrentHashMap.newKeySet<String>()
    private val peerSendMutexes = ConcurrentHashMap<String, Mutex>()
    private val transferRegistry = OutboundTransferRegistry()

    fun recoverOrphanedSending(localDestHex: String): Int =
        RelaisOutboundRecovery.recoverOrphanedSendingMessages(contactsDao, messagesDao, localDestHex)

    fun cancelOutboundUpload(messageHash: String) {
        transferRegistry.cancel(messageHash)
        RelaisRuntimeState.clearUploadProgress(messageHash)
        RelaisOutboundRecovery.markUploadCancelled(messagesDao, messageHash)
    }

    fun prepareRetry(messageHash: String) = transferRegistry.clearCancelled(messageHash)

    fun preseedTargetIdentity(destHex: String, transport: RnsTransport?): RnsIdentity? {
        val clean = LxmaUriCodec.normalizeDestHashHex(destHex) ?: return null
        val destBytes = RelaisCryptoPrimitives.hexToBytes(clean)
        val cached = transport?.pathTable?.recallIdentity(destBytes)
        if (cached != null) return cached
        val pkHex = resolveKnownPublicKeyHex(
            contactsDao.getContact(clean)?.publicKeyHex,
            networkDao.findAnnounce(clean)?.publicKeyHex,
        ) ?: return null
        return runCatching {
            val id = RnsIdentity.fromPublicKey(RelaisCryptoPrimitives.hexToBytes(pkHex))
            transport?.pathTable?.rememberIdentity(destBytes, id)
            id
        }.getOrNull()
    }

    private suspend fun dispatchToTarget(
        router: LxmfRouter,
        transport: RnsTransport,
        targetHex: String,
        destBytes: ByteArray,
        content: String,
        fields: Map<Int, Any?>,
        preferDirectLink: Boolean,
        allowPropagatedFallback: Boolean,
        onProgress: ((Float) -> Unit)? = null,
        useStreaming: Boolean = false,
        onHash: ((String) -> Unit)? = null,
    ): LxmfRouter.SendResult {
        val runDispatch: suspend () -> LxmfRouter.SendResult = {
            preseedTargetIdentity(targetHex, transport)
            awaitPathAndIdentity(
                hasPath = { transport.pathTable.hasPath(destBytes) },
                hasIdentity = { transport.pathTable.recallIdentity(destBytes) != null },
                requestPath = { transport.requestPath(destBytes) },
            )
            val hint = preseedTargetIdentity(targetHex, transport) ?: transport.pathTable.recallIdentity(destBytes)
            RelaisStreamingOutboundHelper.dispatchWire(
                router, destBytes, content, fields, hint, preferDirectLink, allowPropagatedFallback, useStreaming, onProgress, onHash,
            )
        }
        return if (preferDirectLink) {
            runDispatch()
        } else {
            peerSendMutexes.getOrPut(targetHex.lowercase()) { Mutex() }.withLock { runDispatch() }
        }
    }

    private fun resolveConversationTargets(conversationId: String, isGroup: Boolean, localHex: String): List<String> =
        if (isGroup) {
            contactsDao.listGroupMembers(conversationId, activeOnly = true)
                .map { it.memberDestHash.lowercase() }
                .filter { it != localHex.lowercase() }
        } else {
            listOf(conversationId.lowercase())
        }

    private fun appendGroupMessageFields(fields: MutableMap<Int, Any?>, groupId: String) {
        val group = contactsDao.getGroup(groupId)
        val members = contactsDao.listGroupMembers(groupId, activeOnly = true)
        fields.putAll(
            LxmfGroupCodec.encodeFields(
                LxmfGroupCodec.GroupEnvelope(
                    groupIdHex = groupId,
                    action = LxmfGroupCodec.GroupAction.MESSAGE,
                    groupName = group?.name.orEmpty(),
                    members = members.map {
                        LxmfGroupCodec.GroupMemberDescriptor(it.memberDestHash, it.displayName, it.publicKeyHex.takeIf { pk -> pk.length == 128 })
                    },
                ),
            ),
        )
    }

    suspend fun sendSingleMessage(
        router: LxmfRouter,
        transport: RnsTransport,
        msg: MessageRow,
        propagationLimitKb: Int?,
    ) {
        if (SelfNoteConversation.isSelfNote(msg.conversationId)) {
            messagesDao.updateDeliveryState(msg.messageHash, DeliveryState.DELIVERED)
            return
        }
        if (transferRegistry.isCancelled(msg.messageHash)) { RelaisOutboundRecovery.markUploadCancelled(messagesDao, msg.messageHash); return }
        if (!inFlightMessages.add(msg.messageHash)) return
        val trackUpload = msg.attachmentPath.isNotBlank() || msg.attachmentSizeBytes > 0L
        var prepared: RelaisStreamingOutboundHelper.PreparedAndroidWire? = null
        try {
            if (trackUpload) RelaisRuntimeState.setUploadProgress(msg.messageHash, null)
            prepared = RelaisStreamingOutboundHelper.buildPreparedWire(appContext?.cacheDir, db, contactsDao, msg, messagesDao)
            val estBytes = RelaisOutboundFieldBuilder.estimateBytes(msg)
            val plan = OutboundDeliveryPolicy.choosePlan(estBytes, propagationLimitKb)
            val allowProp = plan == OutboundDeliveryPolicy.Plan.DIRECT_OR_PROPAGATED
            val targets = resolveConversationTargets(
                msg.conversationId,
                msg.conversationType == ConversationType.GROUP,
                router.deliveryDestHex,
            )
            if (targets.isEmpty()) {
                messagesDao.updateDeliveryState(msg.messageHash, DeliveryState.SENT_DIRECT)
                return
            }

            var anyDelivered = false
            var anyPropagated = false
            var anyQueued = false
            val progressCb: ((Float) -> Unit)? = if (trackUpload) {
                { p -> if (!transferRegistry.isCancelled(msg.messageHash)) RelaisRuntimeState.setUploadProgress(msg.messageHash, p) }
            } else null

            val variantCache = HashMap<fr.sakemaer.relais.features.media.domain.MediaQualityTier, Map<Int, Any?>>()
            val isGroupMsg = msg.conversationType == ConversationType.GROUP
            transferRegistry.runCancellable(msg.messageHash) {
                for (targetHex in targets) {
                    val destBytes = runCatching { RelaisCryptoPrimitives.hexToBytes(targetHex) }.getOrNull() ?: continue
                    val targetProfile = RelaisGroupMediaAdapter.resolveProfileForTarget(db, targetHex)
                    if (isGroupMsg && fr.sakemaer.relais.features.media.domain.MediaQualityPolicy.shouldDeferTargetOnLora(
                            msg.messageKind.name, msg.attachmentSizeBytes, targetProfile,
                        )
                    ) {
                        anyQueued = true
                        val nowMs = System.currentTimeMillis()
                        messagesDao.enqueueOutbound(
                            PendingOutboundRow(
                                queueId = "${msg.messageHash}:$targetHex", messageHash = msg.messageHash, targetDestHash = targetHex,
                                groupId = msg.conversationId, reason = "LORA_MEDIA_DEFERRED", attempts = 1,
                                nextRetryMs = nowMs + NodeMaintenancePolicy.outboundRetryBackoffMs(0), createdAtMs = nowMs,
                            ),
                        )
                        continue
                    }
                    val targetFields = if (isGroupMsg) {
                        RelaisGroupMediaAdapter.buildAdaptedFieldsForTarget(appContext, db, msg, targetProfile, prepared.fields, variantCache, prepared.tempFiles)
                    } else prepared.fields
                    val res = dispatchToTarget(router, transport, targetHex, destBytes, msg.body, targetFields, !allowProp, allowProp, progressCb, prepared.useStreaming) { wireHash ->
                        messagesDao.recordWireMessageHash(wireHash, msg.messageHash, targetHex)
                    }
                    if (!isGroupMsg) RelaisReadReceiptDispatcher.reconcilePiggybackedReceipts(messagesDao, targetHex, targetFields, res.outcome)
                    Log.i("RelaisOutbound", "TX msg=${msg.messageHash.take(8)} target=${targetHex.take(8)} kind=${msg.messageKind} est=${estBytes}B allowProp=$allowProp -> ${res.outcome}")
                    when (res.outcome) {
                        LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT,
                        LxmfRouter.DeliveryOutcome.DELIVERED_OPPORTUNISTIC -> anyDelivered = true
                        LxmfRouter.DeliveryOutcome.DELIVERED_PROPAGATED -> anyPropagated = true
                        LxmfRouter.DeliveryOutcome.FAILED_NO_PATH,
                        LxmfRouter.DeliveryOutcome.FAILED_REJECTED -> {
                            val alreadyReadByPeer = msg.conversationType == ConversationType.DIRECT &&
                                (messagesDao.getMessage(msg.messageHash)?.peerReadAtMs ?: 0L) > 0L
                            if (alreadyReadByPeer) anyDelivered = true else {
                                anyQueued = true
                                val nowMs = System.currentTimeMillis()
                                messagesDao.enqueueOutbound(PendingOutboundRow(
                                    queueId = "${msg.messageHash}:$targetHex", messageHash = msg.messageHash, targetDestHash = targetHex,
                                    groupId = if (msg.conversationType == ConversationType.GROUP) msg.conversationId else "",
                                    reason = if (allowProp) "NO_PATH" else "EXCEEDS_PROPAGATION_LIMIT", attempts = 1,
                                    nextRetryMs = nowMs + NodeMaintenancePolicy.outboundRetryBackoffMs(0), createdAtMs = nowMs,
                                ))
                            }
                        }
                    }
                }
            }

            val finalState = when {
                anyQueued && !anyDelivered && !anyPropagated -> DeliveryState.QUEUED_WAITING_ONLINE
                anyDelivered -> DeliveryState.DELIVERED
                anyPropagated -> DeliveryState.SENT_RELAY
                else -> DeliveryState.QUEUED_WAITING_ONLINE
            }
            messagesDao.updateDeliveryState(msg.messageHash, finalState)
        } catch (_: UploadCancelledException) {
            Log.i("RelaisOutbound", "Cancelled TX msg=${msg.messageHash.take(8)}")
            RelaisOutboundRecovery.markUploadCancelled(messagesDao, msg.messageHash)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.e("RelaisOutbound", "TX error msg=${msg.messageHash.take(8)}: ${t.message}", t)
            messagesDao.updateDeliveryState(msg.messageHash, DeliveryState.FAILED)
        } finally {
            prepared?.tempFiles?.forEach { runCatching { it.delete() } }
            if (trackUpload) RelaisRuntimeState.clearUploadProgress(msg.messageHash)
            inFlightMessages.remove(msg.messageHash)
        }
    }

    suspend fun flushQueue(
        router: LxmfRouter,
        transport: RnsTransport,
        propagationLimitKb: Int?,
        targetDestHash: String? = null,
    ) {
        val now = System.currentTimeMillis()
        val (receiptItems, messageItems) = messagesDao.listDueQueueItems(now, targetDestHash)
            .partition { ReadReceiptDeliveryPolicy.isReadReceiptQueueReason(it.reason) }
        if (receiptItems.isNotEmpty()) {
            RelaisReadReceiptDispatcher.flushPendingReadReceipts(contactsDao, messagesDao, receiptItems, inFlightMessages, { transport.pathTable.hasPath(it) }, targetDestHash != null) { targetHex, destBytes, fields, allowProp ->
                dispatchToTarget(router, transport, targetHex, destBytes, content = "", fields = fields, preferDirectLink = false, allowPropagatedFallback = allowProp)
            }
        }
        for (item in messageItems) {
            val msg = messagesDao.getMessage(item.messageHash)
            val destBytes = runCatching { RelaisCryptoPrimitives.hexToBytes(item.targetDestHash) }.getOrNull()
            if (msg == null || destBytes == null || transferRegistry.isCancelled(item.messageHash) || (msg.conversationType == ConversationType.DIRECT && msg.peerReadAtMs > 0L)) {
                messagesDao.removeQueueItem(item.queueId)
                continue
            }
            if (!inFlightMessages.add(item.messageHash)) continue
            val targetProfile = RelaisGroupMediaAdapter.resolveProfileForTarget(db, item.targetDestHash)
            if (fr.sakemaer.relais.features.media.domain.MediaQualityPolicy.shouldDeferTargetOnLora(msg.messageKind.name, msg.attachmentSizeBytes, targetProfile)) {
                inFlightMessages.remove(item.messageHash)
                messagesDao.enqueueOutbound(item.copy(nextRetryMs = now + NodeMaintenancePolicy.outboundRetryBackoffMs(item.attempts)))
                continue
            }
            val trackUpload = msg.attachmentPath.isNotBlank() || msg.attachmentSizeBytes > 0L
            var retryPrepared: RelaisStreamingOutboundHelper.PreparedAndroidWire? = null
            try {
                if (trackUpload) RelaisRuntimeState.setUploadProgress(msg.messageHash, null)
                retryPrepared = RelaisStreamingOutboundHelper.buildPreparedWire(appContext?.cacheDir, db, contactsDao, msg, messagesDao)
                val fields = if (msg.conversationType == ConversationType.GROUP) {
                    RelaisGroupMediaAdapter.buildAdaptedFieldsForTarget(appContext, db, msg, targetProfile, retryPrepared.fields, HashMap(), retryPrepared.tempFiles)
                } else retryPrepared.fields
                val estBytes = RelaisOutboundFieldBuilder.estimateBytes(msg)
                val plan = OutboundDeliveryPolicy.choosePlan(estBytes, propagationLimitKb)
                val allowProp = plan == OutboundDeliveryPolicy.Plan.DIRECT_OR_PROPAGATED
                val progressCb: ((Float) -> Unit)? = if (trackUpload) {
                    { p -> if (!transferRegistry.isCancelled(msg.messageHash)) RelaisRuntimeState.setUploadProgress(msg.messageHash, p) }
                } else null
                val res = transferRegistry.runCancellable(msg.messageHash) {
                    dispatchToTarget(router, transport, item.targetDestHash, destBytes, msg.body, fields, !allowProp, allowProp, progressCb, retryPrepared.useStreaming) { wireHash ->
                        messagesDao.recordWireMessageHash(wireHash, msg.messageHash, item.targetDestHash)
                    }
                }
                if (msg.conversationType == ConversationType.DIRECT) RelaisReadReceiptDispatcher.reconcilePiggybackedReceipts(messagesDao, item.targetDestHash, fields, res.outcome)
                Log.i("RelaisOutbound", "RETRY msg=${msg.messageHash.take(8)} target=${item.targetDestHash.take(8)} attempt=${item.attempts + 1} -> ${res.outcome}")
                if (!OutboundDeliveryPolicy.shouldQueueAfterSendResult(res.outcome, plan)) {
                    messagesDao.removeQueueItem(item.queueId)
                    if (messagesDao.countPendingQueueForMessage(msg.messageHash) == 0) {
                        val state = if (res.outcome == LxmfRouter.DeliveryOutcome.DELIVERED_PROPAGATED) DeliveryState.SENT_RELAY else DeliveryState.DELIVERED
                        messagesDao.updateDeliveryState(msg.messageHash, state)
                    }
                } else {
                    val backoff = NodeMaintenancePolicy.outboundRetryBackoffMs(item.attempts)
                    messagesDao.enqueueOutbound(item.copy(attempts = item.attempts + 1, nextRetryMs = now + backoff))
                }
            } catch (_: UploadCancelledException) {
                Log.i("RelaisOutbound", "Cancelled RETRY msg=${item.messageHash.take(8)}")
                RelaisOutboundRecovery.markUploadCancelled(messagesDao, item.messageHash)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.e("RelaisOutbound", "RETRY error msg=${item.messageHash.take(8)}: ${t.message}", t)
                if (t is IllegalArgumentException) {
                    messagesDao.removeQueueItem(item.queueId)
                    messagesDao.updateDeliveryState(item.messageHash, DeliveryState.FAILED)
                } else {
                    val backoff = NodeMaintenancePolicy.outboundRetryBackoffMs(item.attempts)
                    messagesDao.enqueueOutbound(item.copy(attempts = item.attempts + 1, nextRetryMs = now + backoff))
                }
            } finally {
                retryPrepared?.tempFiles?.forEach { runCatching { it.delete() } }
                if (trackUpload) RelaisRuntimeState.clearUploadProgress(msg.messageHash)
                inFlightMessages.remove(item.messageHash)
            }
        }
    }

    suspend fun sendReaction(
        router: LxmfRouter,
        transport: RnsTransport,
        conversationId: String,
        isGroup: Boolean,
        targetHashHex: String,
        emoji: String,
        remove: Boolean = false,
    ) {
        val reactionFields = LxmfInteractionCodec.encodeReactionFields(targetHashHex, emoji, remove = remove)
        if (reactionFields.isEmpty()) return
        val fields = LinkedHashMap<Int, Any?>(reactionFields)
        fields.putAll(LxmfReadReceiptCodec.encodeCapabilityFields(LxmfConstants.CAP_DEFAULT_MASK))
        if (isGroup) appendGroupMessageFields(fields, conversationId)
        for (tHex in resolveConversationTargets(conversationId, isGroup, router.deliveryDestHex)) {
            val destBytes = runCatching { RelaisCryptoPrimitives.hexToBytes(tHex) }.getOrNull() ?: continue
            router.sendMessage(destBytes, content = "", fields = fields, recipientIdentityHint = preseedTargetIdentity(tHex, transport), allowPropagatedFallback = true)
        }
    }

    suspend fun sendGroupControlEnvelope(
        router: LxmfRouter, transport: RnsTransport, envelope: LxmfGroupCodec.GroupEnvelope, targetDests: List<String>,
    ) {
        val fields = LxmfGroupCodec.encodeFields(envelope)
        for (tHex in targetDests) {
            val destBytes = runCatching { RelaisCryptoPrimitives.hexToBytes(tHex) }.getOrNull() ?: continue
            router.sendMessage(destBytes, content = "", fields = fields, recipientIdentityHint = preseedTargetIdentity(tHex, transport), allowPropagatedFallback = true)
        }
    }

    suspend fun sendContactCardDirect(
        router: LxmfRouter,
        transport: RnsTransport,
        recipientDestHash: String,
        card: LxmfContactCardCodec.ContactCardPayload,
        localSenderHex: String,
    ): Boolean = RelaisOutboundAuxSender.sendContactCardDirect(messagesDao, recipientDestHash, card, localSenderHex) { row ->
        sendSingleMessage(router, transport, row, null)
    }

    fun flushPendingReadReceiptsIfAny(router: LxmfRouter, transport: RnsTransport, peerDestHex: String, scope: CoroutineScope) {
        if (!messagesDao.hasPendingReadReceiptsForPeer(peerDestHex)) return
        scope.launch(Dispatchers.IO) { flushQueue(router, transport, RelaisRuntimeState.snapshot.value.propagationLimitKb, peerDestHex) }
    }

    suspend fun sendReadReceipt(router: LxmfRouter, transport: RnsTransport, peerDestHash: String, targetMessageHashes: List<String>, readAtMs: Long) {
        RelaisReadReceiptDispatcher.sendReadReceipt(messagesDao, peerDestHash, targetMessageHashes, readAtMs) { targetHex, destBytes, fields, allowProp ->
            dispatchToTarget(router, transport, targetHex, destBytes, content = "", fields = fields, preferDirectLink = false, allowPropagatedFallback = allowProp)
        }
    }

    suspend fun sendLiveTelemetry(
        router: LxmfRouter,
        transport: RnsTransport,
        conversationId: String,
        isGroup: Boolean,
        tel: LxmfTelemetryCodec.LocationTelemetry,
    ) = RelaisOutboundAuxSender.sendLiveTelemetry(router, conversationId, isGroup, tel, ::appendGroupMessageFields, ::resolveConversationTargets) { tHex, destBytes, fields, direct ->
        dispatchToTarget(router, transport, tHex, destBytes, content = "", fields = fields, preferDirectLink = direct, allowPropagatedFallback = false)
    }
}
