package fr.sakemaer.relais.desktop.engine

import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.data.PendingOutboundEntry
import fr.sakemaer.relais.features.messaging.domain.usecase.NodeMaintenancePolicy
import fr.sakemaer.relais.features.messaging.domain.usecase.ReadReceiptDeliveryPolicy
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfReadReceiptCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import kotlinx.coroutines.CancellationException

/**
 * Handles batching, trailing catch-up, immediate dispatch, piggyback reconciliation, and
 * persistent retry/direct-confirmation queuing for outbound Desktop LXMF read receipts.
 */
internal object DesktopReadReceiptDispatcher {

    fun enqueuePendingReadReceipts(
        messagesDao: DesktopMessagesDao,
        peerDestHash: String,
        hashes: List<String>,
        readAtMs: Long,
        attempts: Int,
        nextRetryMs: Long,
        reason: String = ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT,
    ) {
        val cleanPeer = LxmaUriCodec.normalizeDestHashHex(peerDestHash) ?: return
        val created = readAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        for (h in ReadReceiptDeliveryPolicy.normalizeValidTargetHashes(hashes)) {
            messagesDao.enqueueOutbound(
                queueId = ReadReceiptDeliveryPolicy.buildQueueId(cleanPeer, h),
                messageHash = h,
                targetDest = cleanPeer,
                groupId = "",
                reason = reason,
                attempts = attempts,
                nextRetryMs = nextRetryMs,
                createdAtMs = created,
            )
        }
    }

    fun reconcilePiggybackedReceipts(
        messagesDao: DesktopMessagesDao,
        targetHex: String,
        fields: Map<Int, Any?>,
        outcome: LxmfRouter.DeliveryOutcome,
    ) {
        if (!fields.containsKey(LxmfConstants.FIELD_READ_RECEIPT)) return
        val hashes = LxmfReadReceiptCodec.decodeReadReceipt(fields)?.targetMessageHashes.orEmpty()
        if (hashes.isEmpty()) return
        if (ReadReceiptDeliveryPolicy.isDirectDeliveryOutcome(outcome)) {
            messagesDao.clearPendingReadReceipts(targetHex, hashes)
        } else if (outcome == LxmfRouter.DeliveryOutcome.DELIVERED_PROPAGATED) {
            messagesDao.transitionPendingReadReceiptsToDirectConfirm(
                peerDestHash = targetHex,
                hashes = hashes,
                nextRetryMs = System.currentTimeMillis() + NodeMaintenancePolicy.outboundRetryBackoffMs(1),
            )
        }
    }

    suspend fun sendReadReceipts(
        messagesDao: DesktopMessagesDao,
        peerDestHash: String,
        targetMessageHashes: List<String>,
        readAtMs: Long,
        dispatchChunk: suspend (targetHex: String, fields: Map<Int, Any?>, allowPropagatedFallback: Boolean) -> LxmfRouter.DeliveryOutcome,
    ) {
        val cleanPeer = LxmaUriCodec.normalizeDestHashHex(peerDestHash) ?: return
        val primary = ReadReceiptDeliveryPolicy.normalizeValidTargetHashes(targetMessageHashes)
        if (primary.isEmpty()) return
        val primarySet = primary.toHashSet()
        val effectiveReadAt = readAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        val catchUp = messagesDao.listRecentReadReceiptCandidates(cleanPeer, nowMs = effectiveReadAt).hashes
        val targets = ReadReceiptDeliveryPolicy.buildReceiptTargetsWithCatchUp(primary, catchUp)
        for (chunk in ReadReceiptDeliveryPolicy.chunkForTransmission(targets)) {
            val fields = LxmfReadReceiptCodec.encodeReadReceiptFields(chunk, effectiveReadAt)
            if (fields.isEmpty()) continue
            val now = System.currentTimeMillis()
            val outcome = runCatching { dispatchChunk(cleanPeer, fields, true) }
                .onFailure { if (it is CancellationException) throw it }
                .getOrElse { LxmfRouter.DeliveryOutcome.FAILED_NO_PATH }
            val primaryInChunk = chunk.filter { it in primarySet }
            val catchUpInChunk = chunk.filter { it !in primarySet }
            when {
                ReadReceiptDeliveryPolicy.isDirectDeliveryOutcome(outcome) -> {
                    messagesDao.clearPendingReadReceipts(cleanPeer, chunk)
                }
                ReadReceiptDeliveryPolicy.shouldEnqueueDirectConfirmAfterPropagation(outcome, attempts = 1, createdAtMs = effectiveReadAt, nowMs = now) -> {
                    val nextRetry = now + NodeMaintenancePolicy.outboundRetryBackoffMs(1)
                    if (primaryInChunk.isNotEmpty()) {
                        enqueuePendingReadReceipts(
                            messagesDao = messagesDao,
                            peerDestHash = cleanPeer,
                            hashes = primaryInChunk,
                            readAtMs = effectiveReadAt,
                            attempts = 1,
                            nextRetryMs = nextRetry,
                            reason = ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT_DIRECT_CONFIRM,
                        )
                    }
                    messagesDao.transitionPendingReadReceiptsToDirectConfirm(cleanPeer, catchUpInChunk, nextRetry)
                }
                ReadReceiptDeliveryPolicy.shouldRetryFailedReceipt(outcome, attempts = 1, createdAtMs = effectiveReadAt, nowMs = now) -> {
                    if (primaryInChunk.isNotEmpty()) {
                        enqueuePendingReadReceipts(
                            messagesDao = messagesDao,
                            peerDestHash = cleanPeer,
                            hashes = primaryInChunk,
                            readAtMs = effectiveReadAt,
                            attempts = 1,
                            nextRetryMs = now + NodeMaintenancePolicy.outboundRetryBackoffMs(0),
                        )
                    }
                }
            }
        }
    }

    suspend fun flushPendingReadReceipts(
        contactsDao: DesktopContactsGroupsDao,
        messagesDao: DesktopMessagesDao,
        items: List<PendingOutboundEntry>,
        inFlightKeys: MutableSet<String>,
        hasLivePath: (String) -> Boolean,
        forceDirectConfirm: Boolean,
        dispatchChunk: suspend (targetHex: String, fields: Map<Int, Any?>, allowPropagatedFallback: Boolean) -> LxmfRouter.DeliveryOutcome,
    ) {
        for ((rawPeer, peerItems) in items.groupBy { it.targetDestHash.trim().lowercase() }) {
            val flightKey = "rr:$rawPeer"
            if (!inFlightKeys.add(flightKey)) continue
            try {
                val cleanPeer = LxmaUriCodec.normalizeDestHashHex(rawPeer)
                val contact = cleanPeer?.let { contactsDao.getContact(it) }
                if (cleanPeer == null || contact == null || contact.isBlocked) {
                    peerItems.forEach { messagesDao.removeQueueEntry(it.queueId) }
                    continue
                }
                val now = System.currentTimeMillis()
                val validItems = ArrayList<PendingOutboundEntry>(peerItems.size)
                for (item in peerItems) {
                    val cleanHash = ReadReceiptDeliveryPolicy.normalizeValidTargetHashes(listOf(item.messageHash)).firstOrNull()
                    val exists = cleanHash != null && messagesDao.getMessage(item.messageHash) != null
                    val createdAt = item.createdAtMs.takeIf { it > 0L } ?: now
                    val maxAttempts = if (ReadReceiptDeliveryPolicy.isDirectConfirmQueueReason(item.reason)) {
                        ReadReceiptDeliveryPolicy.MAX_DIRECT_CONFIRM_ATTEMPTS
                    } else {
                        ReadReceiptDeliveryPolicy.MAX_READ_RECEIPT_ATTEMPTS
                    }
                    val expired = item.attempts >= maxAttempts ||
                        now - createdAt > ReadReceiptDeliveryPolicy.MAX_READ_RECEIPT_AGE_MS
                    if (!exists || expired) {
                        messagesDao.removeQueueEntry(item.queueId)
                    } else {
                        validItems.add(item.copy(createdAtMs = createdAt))
                    }
                }
                val (directConfirmItems, standardItems) = validItems.partition {
                    ReadReceiptDeliveryPolicy.isDirectConfirmQueueReason(it.reason)
                }
                flushStandardItems(messagesDao, cleanPeer, standardItems, now, dispatchChunk)
                flushDirectConfirmItems(messagesDao, cleanPeer, directConfirmItems, now, hasLivePath, forceDirectConfirm, dispatchChunk)
            } finally {
                inFlightKeys.remove(flightKey)
            }
        }
    }

    private suspend fun flushStandardItems(
        messagesDao: DesktopMessagesDao,
        cleanPeer: String,
        items: List<PendingOutboundEntry>,
        now: Long,
        dispatchChunk: suspend (targetHex: String, fields: Map<Int, Any?>, allowPropagatedFallback: Boolean) -> LxmfRouter.DeliveryOutcome,
    ) {
        for (chunk in items.chunked(ReadReceiptDeliveryPolicy.OPPORTUNISTIC_SAFE_BATCH_SIZE)) {
            val hashes = chunk.map { it.messageHash }
            val batchReadAt = chunk.maxOf { it.createdAtMs }.takeIf { it > 0L } ?: now
            val fields = LxmfReadReceiptCodec.encodeReadReceiptFields(hashes, batchReadAt)
            if (fields.isEmpty()) {
                chunk.forEach { messagesDao.removeQueueEntry(it.queueId) }
                continue
            }
            val outcome = runCatching { dispatchChunk(cleanPeer, fields, true) }
                .onFailure { if (it is CancellationException) throw it }
                .getOrElse { LxmfRouter.DeliveryOutcome.FAILED_NO_PATH }
            val retryAt = System.currentTimeMillis()
            when {
                ReadReceiptDeliveryPolicy.isDirectDeliveryOutcome(outcome) -> {
                    chunk.forEach { messagesDao.removeQueueEntry(it.queueId) }
                }
                outcome == LxmfRouter.DeliveryOutcome.DELIVERED_PROPAGATED -> {
                    for (item in chunk) {
                        if (ReadReceiptDeliveryPolicy.shouldEnqueueDirectConfirmAfterPropagation(outcome, attempts = 1, createdAtMs = item.createdAtMs, nowMs = retryAt)) {
                            messagesDao.enqueueOutbound(
                                queueId = item.queueId,
                                messageHash = item.messageHash,
                                targetDest = cleanPeer,
                                groupId = "",
                                reason = ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT_DIRECT_CONFIRM,
                                attempts = 1,
                                nextRetryMs = retryAt + NodeMaintenancePolicy.outboundRetryBackoffMs(1),
                                createdAtMs = item.createdAtMs,
                            )
                        } else {
                            messagesDao.removeQueueEntry(item.queueId)
                        }
                    }
                }
                else -> {
                    for (item in chunk) {
                        val nextAttempts = item.attempts + 1
                        if (ReadReceiptDeliveryPolicy.shouldRetryFailedReceipt(outcome, nextAttempts, item.createdAtMs, retryAt)) {
                            val backoff = NodeMaintenancePolicy.outboundRetryBackoffMs(item.attempts)
                            messagesDao.enqueueOutbound(
                                queueId = item.queueId,
                                messageHash = item.messageHash,
                                targetDest = cleanPeer,
                                groupId = "",
                                reason = ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT,
                                attempts = nextAttempts,
                                nextRetryMs = retryAt + backoff,
                                createdAtMs = item.createdAtMs,
                            )
                        } else {
                            messagesDao.removeQueueEntry(item.queueId)
                        }
                    }
                }
            }
        }
    }

    private suspend fun flushDirectConfirmItems(
        messagesDao: DesktopMessagesDao,
        cleanPeer: String,
        items: List<PendingOutboundEntry>,
        now: Long,
        hasLivePath: (String) -> Boolean,
        forceDirectConfirm: Boolean,
        dispatchChunk: suspend (targetHex: String, fields: Map<Int, Any?>, allowPropagatedFallback: Boolean) -> LxmfRouter.DeliveryOutcome,
    ) {
        if (items.isEmpty()) return
        if (!forceDirectConfirm && !hasLivePath(cleanPeer)) {
            val deferUntil = now + ReadReceiptDeliveryPolicy.DIRECT_CONFIRM_OFFLINE_DEFER_MS
            items.forEach { item ->
                messagesDao.enqueueOutbound(
                    queueId = item.queueId,
                    messageHash = item.messageHash,
                    targetDest = cleanPeer,
                    groupId = "",
                    reason = item.reason,
                    attempts = item.attempts,
                    nextRetryMs = deferUntil,
                    createdAtMs = item.createdAtMs,
                )
            }
            return
        }
        for (chunk in items.chunked(ReadReceiptDeliveryPolicy.OPPORTUNISTIC_SAFE_BATCH_SIZE)) {
            val hashes = chunk.map { it.messageHash }
            val batchReadAt = chunk.maxOf { it.createdAtMs }.takeIf { it > 0L } ?: now
            val fields = LxmfReadReceiptCodec.encodeReadReceiptFields(hashes, batchReadAt)
            if (fields.isEmpty()) {
                chunk.forEach { messagesDao.removeQueueEntry(it.queueId) }
                continue
            }
            val outcome = runCatching { dispatchChunk(cleanPeer, fields, false) }
                .onFailure { if (it is CancellationException) throw it }
                .getOrElse { LxmfRouter.DeliveryOutcome.FAILED_NO_PATH }
            if (ReadReceiptDeliveryPolicy.isDirectDeliveryOutcome(outcome)) {
                chunk.forEach { messagesDao.removeQueueEntry(it.queueId) }
            } else {
                val retryAt = System.currentTimeMillis()
                for (item in chunk) {
                    val nextAttempts = item.attempts + 1
                    if (ReadReceiptDeliveryPolicy.shouldRetryDirectConfirm(outcome, nextAttempts, item.createdAtMs, retryAt)) {
                        val backoff = NodeMaintenancePolicy.outboundRetryBackoffMs(item.attempts)
                        messagesDao.enqueueOutbound(
                            queueId = item.queueId,
                            messageHash = item.messageHash,
                            targetDest = cleanPeer,
                            groupId = "",
                            reason = ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT_DIRECT_CONFIRM,
                            attempts = nextAttempts,
                            nextRetryMs = retryAt + backoff,
                            createdAtMs = item.createdAtMs,
                        )
                    } else {
                        messagesDao.removeQueueEntry(item.queueId)
                    }
                }
            }
        }
    }
}
