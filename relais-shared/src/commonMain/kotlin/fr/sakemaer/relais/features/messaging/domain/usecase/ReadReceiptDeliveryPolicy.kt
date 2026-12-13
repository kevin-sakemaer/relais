package fr.sakemaer.relais.features.messaging.domain.usecase

import fr.sakemaer.relais.features.messaging.domain.model.MessageDeliveryStatus
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter

/**
 * Pure Kotlin policy governing opportunistic-sized read-receipt batching, retry queue bounds,
 * and monotonic delivery-state transitions after a peer confirms reading a message.
 */
object ReadReceiptDeliveryPolicy {

    const val REASON_READ_RECEIPT = "READ_RECEIPT"
    const val OPPORTUNISTIC_SAFE_BATCH_SIZE = 5
    const val MAX_READ_RECEIPT_ATTEMPTS = 24
    const val MAX_READ_RECEIPT_AGE_MS = 7L * 24L * 60L * 60L * 1000L

    private val HEX_64_REGEX = Regex("^[0-9a-f]{64}$")

    fun normalizeValidTargetHashes(hashes: List<String>): List<String> =
        hashes.asSequence()
            .map { it.trim().lowercase() }
            .filter { HEX_64_REGEX.matches(it) }
            .distinct()
            .toList()

    fun chunkForTransmission(hashes: List<String>): List<List<String>> =
        normalizeValidTargetHashes(hashes).chunked(OPPORTUNISTIC_SAFE_BATCH_SIZE)

    fun buildQueueId(peerDestHash: String, messageHash: String): String =
        "rr:${peerDestHash.trim().lowercase()}:${messageHash.trim().lowercase()}"

    fun isReadReceiptQueueReason(reason: String): Boolean = reason == REASON_READ_RECEIPT

    fun shouldRetryFailedReceipt(
        outcome: LxmfRouter.DeliveryOutcome,
        attempts: Int,
        createdAtMs: Long,
        nowMs: Long,
    ): Boolean =
        (outcome == LxmfRouter.DeliveryOutcome.FAILED_NO_PATH || outcome == LxmfRouter.DeliveryOutcome.FAILED_REJECTED) &&
            attempts < MAX_READ_RECEIPT_ATTEMPTS &&
            nowMs - createdAtMs <= MAX_READ_RECEIPT_AGE_MS

    fun shouldAllowDeliveryStateTransition(
        peerReadAtMs: Long,
        targetStatus: MessageDeliveryStatus,
    ): Boolean = peerReadAtMs <= 0L || targetStatus == MessageDeliveryStatus.DELIVERED
}
