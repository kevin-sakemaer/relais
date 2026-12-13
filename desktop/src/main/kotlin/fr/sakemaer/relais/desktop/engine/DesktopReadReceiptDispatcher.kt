package fr.sakemaer.relais.desktop.engine

import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.data.PendingOutboundEntry
import fr.sakemaer.relais.features.messaging.domain.usecase.NodeMaintenancePolicy
import fr.sakemaer.relais.features.messaging.domain.usecase.ReadReceiptDeliveryPolicy
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfReadReceiptCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import kotlinx.coroutines.CancellationException

/**
 * Handles batching, immediate dispatch, and persistent retry queuing for outbound Desktop
 * LXMF read receipts (`FIELD_READ_RECEIPT`) when a peer or interface is offline.
 */
internal object DesktopReadReceiptDispatcher {

    fun enqueuePendingReadReceipts(
        messagesDao: DesktopMessagesDao,
        peerDestHash: String,
        hashes: List<String>,
        readAtMs: Long,
        attempts: Int,
        nextRetryMs: Long,
    ) {
        val cleanPeer = LxmaUriCodec.normalizeDestHashHex(peerDestHash) ?: return
        val created = readAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        for (h in ReadReceiptDeliveryPolicy.normalizeValidTargetHashes(hashes)) {
            messagesDao.enqueueOutbound(
                queueId = ReadReceiptDeliveryPolicy.buildQueueId(cleanPeer, h),
                messageHash = h,
                targetDest = cleanPeer,
                groupId = "",
                reason = ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT,
                attempts = attempts,
                nextRetryMs = nextRetryMs,
                createdAtMs = created,
            )
        }
    }

    suspend fun sendReadReceipts(
        messagesDao: DesktopMessagesDao,
        peerDestHash: String,
        targetMessageHashes: List<String>,
        readAtMs: Long,
        dispatchChunk: suspend (targetHex: String, fields: Map<Int, Any?>) -> LxmfRouter.DeliveryOutcome,
    ) {
        val cleanPeer = LxmaUriCodec.normalizeDestHashHex(peerDestHash) ?: return
        val effectiveReadAt = readAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        for (chunk in ReadReceiptDeliveryPolicy.chunkForTransmission(targetMessageHashes)) {
            val fields = LxmfReadReceiptCodec.encodeReadReceiptFields(chunk, effectiveReadAt)
            if (fields.isEmpty()) continue
            val now = System.currentTimeMillis()
            val outcome = runCatching { dispatchChunk(cleanPeer, fields) }
                .onFailure { if (it is CancellationException) throw it }
                .getOrElse { LxmfRouter.DeliveryOutcome.FAILED_NO_PATH }
            if (ReadReceiptDeliveryPolicy.shouldRetryFailedReceipt(outcome, attempts = 1, createdAtMs = effectiveReadAt, nowMs = now)) {
                enqueuePendingReadReceipts(
                    messagesDao = messagesDao,
                    peerDestHash = cleanPeer,
                    hashes = chunk,
                    readAtMs = effectiveReadAt,
                    attempts = 1,
                    nextRetryMs = now + NodeMaintenancePolicy.outboundRetryBackoffMs(0),
                )
            }
        }
    }

    suspend fun flushPendingReadReceipts(
        contactsDao: DesktopContactsGroupsDao,
        messagesDao: DesktopMessagesDao,
        items: List<PendingOutboundEntry>,
        inFlightKeys: MutableSet<String>,
        dispatchChunk: suspend (targetHex: String, fields: Map<Int, Any?>) -> LxmfRouter.DeliveryOutcome,
    ) {
        for ((rawPeer, peerItems) in items.groupBy { it.targetDestHash.trim().lowercase() }) {
            val flightKey = "rr:$rawPeer"
            if (!inFlightKeys.add(flightKey)) continue
            try {
                val cleanPeer = LxmaUriCodec.normalizeDestHashHex(rawPeer)
                val contact = cleanPeer?.let { contactsDao.getContact(it) }
                if (cleanPeer == null || contact == null || contact.isBlocked) {
                    peerItems.forEach { messagesDao.removeQueueItem(it.queueId) }
                    continue
                }
                val now = System.currentTimeMillis()
                val validItems = ArrayList<PendingOutboundEntry>(peerItems.size)
                for (item in peerItems) {
                    val cleanHash = ReadReceiptDeliveryPolicy.normalizeValidTargetHashes(listOf(item.messageHash)).firstOrNull()
                    val exists = cleanHash != null && messagesDao.getMessage(item.messageHash) != null
                    val createdAt = item.createdAtMs.takeIf { it > 0L } ?: now
                    val expired = item.attempts >= ReadReceiptDeliveryPolicy.MAX_READ_RECEIPT_ATTEMPTS ||
                        now - createdAt > ReadReceiptDeliveryPolicy.MAX_READ_RECEIPT_AGE_MS
                    if (!exists || expired) {
                        messagesDao.removeQueueEntry(item.queueId)
                    } else {
                        validItems.add(item.copy(createdAtMs = createdAt))
                    }
                }
                for (chunk in validItems.chunked(ReadReceiptDeliveryPolicy.OPPORTUNISTIC_SAFE_BATCH_SIZE)) {
                    val hashes = chunk.map { it.messageHash }
                    val batchReadAt = chunk.maxOf { it.createdAtMs }.takeIf { it > 0L } ?: now
                    val fields = LxmfReadReceiptCodec.encodeReadReceiptFields(hashes, batchReadAt)
                    if (fields.isEmpty()) {
                        chunk.forEach { messagesDao.removeQueueEntry(it.queueId) }
                        continue
                    }
                    val outcome = runCatching { dispatchChunk(cleanPeer, fields) }
                        .onFailure { if (it is CancellationException) throw it }
                        .getOrElse { LxmfRouter.DeliveryOutcome.FAILED_NO_PATH }
                    if (isDeliveredOutcome(outcome)) {
                        chunk.forEach { messagesDao.removeQueueEntry(it.queueId) }
                    } else {
                        val retryAt = System.currentTimeMillis()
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
            } finally {
                inFlightKeys.remove(flightKey)
            }
        }
    }

    private fun DesktopMessagesDao.removeQueueItem(queueId: String) = removeQueueEntry(queueId)

    private fun isDeliveredOutcome(outcome: LxmfRouter.DeliveryOutcome): Boolean =
        outcome == LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT ||
            outcome == LxmfRouter.DeliveryOutcome.DELIVERED_OPPORTUNISTIC ||
            outcome == LxmfRouter.DeliveryOutcome.DELIVERED_PROPAGATED
}
