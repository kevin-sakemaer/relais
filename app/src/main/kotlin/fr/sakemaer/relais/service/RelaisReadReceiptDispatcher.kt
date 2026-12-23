package fr.sakemaer.relais.service

import android.util.Log
import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.data.db.ContactsAndGroupsDao
import fr.sakemaer.relais.data.db.MessagesAndQueueDao
import fr.sakemaer.relais.data.db.PendingOutboundRow
import fr.sakemaer.relais.features.messaging.domain.usecase.NodeMaintenancePolicy
import fr.sakemaer.relais.features.messaging.domain.usecase.ReadReceiptDeliveryPolicy
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfReadReceiptCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import kotlinx.coroutines.CancellationException

/**
 * Handles batching, trailing catch-up, immediate dispatch, piggyback reconciliation, and
 * persistent retry/direct-confirmation queuing for outbound LXMF read receipts (`FIELD_READ_RECEIPT`).
 */
internal object RelaisReadReceiptDispatcher {

    fun enqueuePendingReadReceipts(
        messagesDao: MessagesAndQueueDao,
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
                PendingOutboundRow(
                    queueId = ReadReceiptDeliveryPolicy.buildQueueId(cleanPeer, h),
                    messageHash = h,
                    targetDestHash = cleanPeer,
                    groupId = "",
                    reason = reason,
                    attempts = attempts,
                    nextRetryMs = nextRetryMs,
                    createdAtMs = created,
                ),
            )
        }
    }

    fun reconcilePiggybackedReceipts(
        messagesDao: MessagesAndQueueDao,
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

    suspend fun sendReadReceipt(
        messagesDao: MessagesAndQueueDao,
        peerDestHash: String,
        targetMessageHashes: List<String>,
        readAtMs: Long,
        dispatchToTarget: suspend (targetHex: String, destBytes: ByteArray, fields: Map<Int, Any?>, allowPropagatedFallback: Boolean) -> LxmfRouter.SendResult,
    ) {
        val cleanPeer = LxmaUriCodec.normalizeDestHashHex(peerDestHash) ?: return
        val destBytes = runCatching { RelaisCryptoPrimitives.hexToBytes(cleanPeer) }.getOrNull() ?: return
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
            val outcome = runCatching {
                dispatchToTarget(cleanPeer, destBytes, fields, true).outcome
            }.onFailure { if (it is CancellationException) throw it }
                .getOrElse { LxmfRouter.DeliveryOutcome.FAILED_NO_PATH }
            Log.i("RelaisOutbound", "TX read-receipt target=${cleanPeer.take(8)} count=${chunk.size} -> $outcome")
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
        contactsDao: ContactsAndGroupsDao,
        messagesDao: MessagesAndQueueDao,
        items: List<PendingOutboundRow>,
        inFlightKeys: MutableSet<String>,
        hasLivePath: (ByteArray) -> Boolean,
        forceDirectConfirm: Boolean,
        dispatchToTarget: suspend (targetHex: String, destBytes: ByteArray, fields: Map<Int, Any?>, allowPropagatedFallback: Boolean) -> LxmfRouter.SendResult,
    ) {
        for ((rawPeer, peerItems) in items.groupBy { it.targetDestHash.trim().lowercase() }) {
            val flightKey = "rr:$rawPeer"
            if (!inFlightKeys.add(flightKey)) continue
            try {
                val cleanPeer = LxmaUriCodec.normalizeDestHashHex(rawPeer)
                val destBytes = cleanPeer?.let { runCatching { RelaisCryptoPrimitives.hexToBytes(it) }.getOrNull() }
                val contact = cleanPeer?.let { contactsDao.getContact(it) }
                if (cleanPeer == null || destBytes == null || contact == null || !contact.supportsReadReceipts) {
                    peerItems.forEach { messagesDao.removeQueueItem(it.queueId) }
                    continue
                }
                val now = System.currentTimeMillis()
                val validItems = ArrayList<PendingOutboundRow>(peerItems.size)
                for (item in peerItems) {
                    val cleanHash = ReadReceiptDeliveryPolicy.normalizeValidTargetHashes(listOf(item.messageHash)).firstOrNull()
                    val exists = cleanHash != null && messagesDao.getMessage(item.messageHash) != null
                    val maxAttempts = if (ReadReceiptDeliveryPolicy.isDirectConfirmQueueReason(item.reason)) {
                        ReadReceiptDeliveryPolicy.MAX_DIRECT_CONFIRM_ATTEMPTS
                    } else {
                        ReadReceiptDeliveryPolicy.MAX_READ_RECEIPT_ATTEMPTS
                    }
                    val expired = item.attempts >= maxAttempts ||
                        now - item.createdAtMs > ReadReceiptDeliveryPolicy.MAX_READ_RECEIPT_AGE_MS
                    if (!exists || expired) {
                        messagesDao.removeQueueItem(item.queueId)
                    } else {
                        validItems.add(item)
                    }
                }
                val (directConfirmItems, standardItems) = validItems.partition {
                    ReadReceiptDeliveryPolicy.isDirectConfirmQueueReason(it.reason)
                }
                flushStandardItems(messagesDao, cleanPeer, destBytes, standardItems, now, dispatchToTarget)
                flushDirectConfirmItems(messagesDao, cleanPeer, destBytes, directConfirmItems, now, hasLivePath, forceDirectConfirm, dispatchToTarget)
            } finally {
                inFlightKeys.remove(flightKey)
            }
        }
    }

    private suspend fun flushStandardItems(
        messagesDao: MessagesAndQueueDao,
        cleanPeer: String,
        destBytes: ByteArray,
        items: List<PendingOutboundRow>,
        now: Long,
        dispatchToTarget: suspend (targetHex: String, destBytes: ByteArray, fields: Map<Int, Any?>, allowPropagatedFallback: Boolean) -> LxmfRouter.SendResult,
    ) {
        for (chunk in items.chunked(ReadReceiptDeliveryPolicy.OPPORTUNISTIC_SAFE_BATCH_SIZE)) {
            val hashes = chunk.map { it.messageHash }
            val batchReadAt = chunk.maxOf { it.createdAtMs }.takeIf { it > 0L } ?: now
            val fields = LxmfReadReceiptCodec.encodeReadReceiptFields(hashes, batchReadAt)
            if (fields.isEmpty()) {
                chunk.forEach { messagesDao.removeQueueItem(it.queueId) }
                continue
            }
            val outcome = runCatching {
                dispatchToTarget(cleanPeer, destBytes, fields, true).outcome
            }.onFailure { if (it is CancellationException) throw it }
                .getOrElse { LxmfRouter.DeliveryOutcome.FAILED_NO_PATH }
            Log.i("RelaisOutbound", "RETRY read-receipt target=${cleanPeer.take(8)} count=${chunk.size} -> $outcome")
            val retryAt = System.currentTimeMillis()
            when {
                ReadReceiptDeliveryPolicy.isDirectDeliveryOutcome(outcome) -> {
                    chunk.forEach { messagesDao.removeQueueItem(it.queueId) }
                }
                outcome == LxmfRouter.DeliveryOutcome.DELIVERED_PROPAGATED -> {
                    for (item in chunk) {
                        if (ReadReceiptDeliveryPolicy.shouldEnqueueDirectConfirmAfterPropagation(outcome, attempts = 1, createdAtMs = item.createdAtMs, nowMs = retryAt)) {
                            val nextRetry = retryAt + NodeMaintenancePolicy.outboundRetryBackoffMs(1)
                            messagesDao.enqueueOutbound(
                                item.copy(
                                    reason = ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT_DIRECT_CONFIRM,
                                    attempts = 1,
                                    nextRetryMs = nextRetry,
                                ),
                            )
                        } else {
                            messagesDao.removeQueueItem(item.queueId)
                        }
                    }
                }
                else -> {
                    for (item in chunk) {
                        val nextAttempts = item.attempts + 1
                        if (ReadReceiptDeliveryPolicy.shouldRetryFailedReceipt(outcome, nextAttempts, item.createdAtMs, retryAt)) {
                            val backoff = NodeMaintenancePolicy.outboundRetryBackoffMs(item.attempts)
                            messagesDao.enqueueOutbound(item.copy(attempts = nextAttempts, nextRetryMs = retryAt + backoff))
                        } else {
                            messagesDao.removeQueueItem(item.queueId)
                        }
                    }
                }
            }
        }
    }

    private suspend fun flushDirectConfirmItems(
        messagesDao: MessagesAndQueueDao,
        cleanPeer: String,
        destBytes: ByteArray,
        items: List<PendingOutboundRow>,
        now: Long,
        hasLivePath: (ByteArray) -> Boolean,
        forceDirectConfirm: Boolean,
        dispatchToTarget: suspend (targetHex: String, destBytes: ByteArray, fields: Map<Int, Any?>, allowPropagatedFallback: Boolean) -> LxmfRouter.SendResult,
    ) {
        if (items.isEmpty()) return
        if (!forceDirectConfirm && !hasLivePath(destBytes)) {
            val deferUntil = now + ReadReceiptDeliveryPolicy.DIRECT_CONFIRM_OFFLINE_DEFER_MS
            items.forEach { messagesDao.enqueueOutbound(it.copy(nextRetryMs = deferUntil)) }
            return
        }
        for (chunk in items.chunked(ReadReceiptDeliveryPolicy.OPPORTUNISTIC_SAFE_BATCH_SIZE)) {
            val hashes = chunk.map { it.messageHash }
            val batchReadAt = chunk.maxOf { it.createdAtMs }.takeIf { it > 0L } ?: now
            val fields = LxmfReadReceiptCodec.encodeReadReceiptFields(hashes, batchReadAt)
            if (fields.isEmpty()) {
                chunk.forEach { messagesDao.removeQueueItem(it.queueId) }
                continue
            }
            val outcome = runCatching {
                dispatchToTarget(cleanPeer, destBytes, fields, false).outcome
            }.onFailure { if (it is CancellationException) throw it }
                .getOrElse { LxmfRouter.DeliveryOutcome.FAILED_NO_PATH }
            Log.i("RelaisOutbound", "DIRECT-CONFIRM read-receipt target=${cleanPeer.take(8)} count=${chunk.size} -> $outcome")
            if (ReadReceiptDeliveryPolicy.isDirectDeliveryOutcome(outcome)) {
                chunk.forEach { messagesDao.removeQueueItem(it.queueId) }
            } else {
                val retryAt = System.currentTimeMillis()
                for (item in chunk) {
                    val nextAttempts = item.attempts + 1
                    if (ReadReceiptDeliveryPolicy.shouldRetryDirectConfirm(outcome, nextAttempts, item.createdAtMs, retryAt)) {
                        val backoff = NodeMaintenancePolicy.outboundRetryBackoffMs(item.attempts)
                        messagesDao.enqueueOutbound(
                            item.copy(
                                reason = ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT_DIRECT_CONFIRM,
                                attempts = nextAttempts,
                                nextRetryMs = retryAt + backoff,
                            ),
                        )
                    } else {
                        messagesDao.removeQueueItem(item.queueId)
                    }
                }
            }
        }
    }
}
