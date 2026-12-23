package fr.sakemaer.relais.features.messaging.domain.usecase

import fr.sakemaer.relais.features.messaging.domain.model.MessageDeliveryStatus
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter

/**
 * Pure Kotlin policy governing opportunistic-sized read-receipt batching, retry queue bounds,
 * and monotonic delivery-state transitions after a peer confirms reading a message.
 */
object ReadReceiptDeliveryPolicy {

    const val REASON_READ_RECEIPT = "READ_RECEIPT"
    const val REASON_READ_RECEIPT_DIRECT_CONFIRM = "READ_RECEIPT_DIRECT_CONFIRM"
    const val OPPORTUNISTIC_SAFE_BATCH_SIZE = 5
    const val MAX_READ_RECEIPT_ATTEMPTS = 24
    const val MAX_DIRECT_CONFIRM_ATTEMPTS = 12
    const val DIRECT_CONFIRM_OFFLINE_DEFER_MS = 60_000L
    const val MAX_READ_RECEIPT_AGE_MS = 7L * 24L * 60L * 60L * 1000L
    const val OPPORTUNISTIC_PIGGYBACK_CEILING_BYTES = 290
    const val OPPORTUNISTIC_RAW_CEILING_BYTES = 300
    const val PIGGYBACK_ENVELOPE_OVERHEAD_BYTES = 18
    const val PIGGYBACK_BYTES_PER_HASH = 34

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

    fun isReadReceiptQueueReason(reason: String): Boolean =
        reason == REASON_READ_RECEIPT || reason == REASON_READ_RECEIPT_DIRECT_CONFIRM

    fun isDirectConfirmQueueReason(reason: String): Boolean =
        reason == REASON_READ_RECEIPT_DIRECT_CONFIRM

    fun isDirectDeliveryOutcome(outcome: LxmfRouter.DeliveryOutcome): Boolean =
        outcome == LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT ||
            outcome == LxmfRouter.DeliveryOutcome.DELIVERED_OPPORTUNISTIC

    fun shouldRetryFailedReceipt(
        outcome: LxmfRouter.DeliveryOutcome,
        attempts: Int,
        createdAtMs: Long,
        nowMs: Long,
    ): Boolean =
        (outcome == LxmfRouter.DeliveryOutcome.FAILED_NO_PATH || outcome == LxmfRouter.DeliveryOutcome.FAILED_REJECTED) &&
            attempts < MAX_READ_RECEIPT_ATTEMPTS &&
            nowMs - createdAtMs <= MAX_READ_RECEIPT_AGE_MS

    fun shouldEnqueueDirectConfirmAfterPropagation(
        outcome: LxmfRouter.DeliveryOutcome,
        attempts: Int,
        createdAtMs: Long,
        nowMs: Long,
    ): Boolean =
        outcome == LxmfRouter.DeliveryOutcome.DELIVERED_PROPAGATED &&
            attempts < MAX_DIRECT_CONFIRM_ATTEMPTS &&
            nowMs - createdAtMs <= MAX_READ_RECEIPT_AGE_MS

    fun shouldRetryDirectConfirm(
        outcome: LxmfRouter.DeliveryOutcome,
        attempts: Int,
        createdAtMs: Long,
        nowMs: Long,
    ): Boolean =
        !isDirectDeliveryOutcome(outcome) &&
            attempts < MAX_DIRECT_CONFIRM_ATTEMPTS &&
            nowMs - createdAtMs <= MAX_READ_RECEIPT_AGE_MS

    fun buildReceiptTargetsWithCatchUp(
        newlyReadHashes: List<String>,
        recentReadHashes: List<String>,
    ): List<String> {
        val primary = normalizeValidTargetHashes(newlyReadHashes)
        if (primary.isEmpty()) return emptyList()
        val rem = primary.size % OPPORTUNISTIC_SAFE_BATCH_SIZE
        val spareSlots = if (rem == 0) 0 else OPPORTUNISTIC_SAFE_BATCH_SIZE - rem
        if (spareSlots == 0) return primary
        val primarySet = primary.toHashSet()
        val catchUp = normalizeValidTargetHashes(recentReadHashes)
            .asSequence()
            .filter { it !in primarySet }
            .take(spareSlots)
            .toList()
        return primary + catchUp
    }

    fun selectPiggybackHashes(
        estimatedBaseOpportunisticBytes: Int,
        hasAttachment: Boolean,
        candidateHashes: List<String>,
    ): List<String> {
        val clean = normalizeValidTargetHashes(candidateHashes).take(OPPORTUNISTIC_SAFE_BATCH_SIZE)
        if (clean.isEmpty()) return emptyList()
        if (hasAttachment || estimatedBaseOpportunisticBytes > OPPORTUNISTIC_RAW_CEILING_BYTES) return clean
        val remaining = OPPORTUNISTIC_PIGGYBACK_CEILING_BYTES - estimatedBaseOpportunisticBytes - PIGGYBACK_ENVELOPE_OVERHEAD_BYTES
        val maxFit = (remaining / PIGGYBACK_BYTES_PER_HASH).coerceIn(0, OPPORTUNISTIC_SAFE_BATCH_SIZE)
        return clean.take(maxFit)
    }

    fun extractImplicitReadTargets(
        isGroup: Boolean,
        replyToHashHex: String?,
        reactionTargetHashHex: String?,
    ): List<String> {
        if (isGroup) return emptyList()
        return normalizeValidTargetHashes(listOfNotNull(replyToHashHex, reactionTargetHashHex))
    }

    fun shouldAllowDeliveryStateTransition(
        peerReadAtMs: Long,
        targetStatus: MessageDeliveryStatus,
    ): Boolean = peerReadAtMs <= 0L || targetStatus == MessageDeliveryStatus.DELIVERED
}
