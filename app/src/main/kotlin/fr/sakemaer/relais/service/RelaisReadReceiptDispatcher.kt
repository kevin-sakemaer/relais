package fr.sakemaer.relais.service

import android.util.Log
import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.data.db.ContactsAndGroupsDao
import fr.sakemaer.relais.data.db.MessagesAndQueueDao
import fr.sakemaer.relais.data.db.PendingOutboundRow
import fr.sakemaer.relais.features.messaging.domain.usecase.NodeMaintenancePolicy
import fr.sakemaer.relais.features.messaging.domain.usecase.ReadReceiptDeliveryPolicy
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfReadReceiptCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import kotlinx.coroutines.CancellationException

/**
 * Handles batching, immediate dispatch, and persistent retry queuing for outbound
 * LXMF read receipts (`FIELD_READ_RECEIPT`) when a peer or router is temporarily offline.
 */
internal object RelaisReadReceiptDispatcher {

    fun enqueuePendingReadReceipts(
        messagesDao: MessagesAndQueueDao,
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
                PendingOutboundRow(
                    queueId = ReadReceiptDeliveryPolicy.buildQueueId(cleanPeer, h),
                    messageHash = h,
                    targetDestHash = cleanPeer,
                    groupId = "",
                    reason = ReadReceiptDeliveryPolicy.REASON_READ_RECEIPT,
                    attempts = attempts,
                    nextRetryMs = nextRetryMs,
                    createdAtMs = created,
                ),
            )
        }
    }

    suspend fun sendReadReceipt(
        messagesDao: MessagesAndQueueDao,
        peerDestHash: String,
        targetMessageHashes: List<String>,
        readAtMs: Long,
        dispatchToTarget: suspend (targetHex: String, destBytes: ByteArray, fields: Map<Int, Any?>) -> LxmfRouter.SendResult,
    ) {
        val cleanPeer = LxmaUriCodec.normalizeDestHashHex(peerDestHash) ?: return
        val destBytes = runCatching { RelaisCryptoPrimitives.hexToBytes(cleanPeer) }.getOrNull() ?: return
        val effectiveReadAt = readAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        for (chunk in ReadReceiptDeliveryPolicy.chunkForTransmission(targetMessageHashes)) {
            val fields = LxmfReadReceiptCodec.encodeReadReceiptFields(chunk, effectiveReadAt)
            if (fields.isEmpty()) continue
            val now = System.currentTimeMillis()
            val outcome = runCatching {
                dispatchToTarget(cleanPeer, destBytes, fields).outcome
            }.onFailure { if (it is CancellationException) throw it }
                .getOrElse { LxmfRouter.DeliveryOutcome.FAILED_NO_PATH }
            Log.i("RelaisOutbound", "TX read-receipt target=${cleanPeer.take(8)} count=${chunk.size} -> $outcome")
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
        contactsDao: ContactsAndGroupsDao,
        messagesDao: MessagesAndQueueDao,
        items: List<PendingOutboundRow>,
        inFlightKeys: MutableSet<String>,
        dispatchToTarget: suspend (targetHex: String, destBytes: ByteArray, fields: Map<Int, Any?>) -> LxmfRouter.SendResult,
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
                    val expired = item.attempts >= ReadReceiptDeliveryPolicy.MAX_READ_RECEIPT_ATTEMPTS ||
                        now - item.createdAtMs > ReadReceiptDeliveryPolicy.MAX_READ_RECEIPT_AGE_MS
                    if (!exists || expired) {
                        messagesDao.removeQueueItem(item.queueId)
                    } else {
                        validItems.add(item)
                    }
                }
                for (chunk in validItems.chunked(ReadReceiptDeliveryPolicy.OPPORTUNISTIC_SAFE_BATCH_SIZE)) {
                    val hashes = chunk.map { it.messageHash }
                    val batchReadAt = chunk.maxOf { it.createdAtMs }.takeIf { it > 0L } ?: now
                    val fields = LxmfReadReceiptCodec.encodeReadReceiptFields(hashes, batchReadAt)
                    if (fields.isEmpty()) {
                        chunk.forEach { messagesDao.removeQueueItem(it.queueId) }
                        continue
                    }
                    val outcome = runCatching {
                        dispatchToTarget(cleanPeer, destBytes, fields).outcome
                    }.onFailure { if (it is CancellationException) throw it }
                        .getOrElse { LxmfRouter.DeliveryOutcome.FAILED_NO_PATH }
                    Log.i("RelaisOutbound", "RETRY read-receipt target=${cleanPeer.take(8)} count=${chunk.size} -> $outcome")
                    if (isDeliveredOutcome(outcome)) {
                        chunk.forEach { messagesDao.removeQueueItem(it.queueId) }
                    } else {
                        val retryAt = System.currentTimeMillis()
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
            } finally {
                inFlightKeys.remove(flightKey)
            }
        }
    }

    private fun isDeliveredOutcome(outcome: LxmfRouter.DeliveryOutcome): Boolean =
        outcome == LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT ||
            outcome == LxmfRouter.DeliveryOutcome.DELIVERED_OPPORTUNISTIC ||
            outcome == LxmfRouter.DeliveryOutcome.DELIVERED_PROPAGATED
}
