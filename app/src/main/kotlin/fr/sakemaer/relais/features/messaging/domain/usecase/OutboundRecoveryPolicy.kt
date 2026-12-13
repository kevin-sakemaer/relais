package fr.sakemaer.relais.features.messaging.domain.usecase

object OutboundRecoveryPolicy {
    const val MAX_AUTO_RETRY_AGE_MS = 15 * 60_000L

    enum class RecoveryAction {
        MARK_DELIVERED,
        REQUEUE,
        MARK_FAILED,
    }

    fun decideOrphanSendingAction(
        timestampMs: Long,
        nowMs: Long,
        isSelfNote: Boolean,
        hasAttachment: Boolean,
        attachmentExists: Boolean,
    ): RecoveryAction {
        if (isSelfNote) return RecoveryAction.MARK_DELIVERED
        if (hasAttachment && !attachmentExists) return RecoveryAction.MARK_FAILED
        val ageMs = nowMs - timestampMs
        return if (ageMs in 0L..MAX_AUTO_RETRY_AGE_MS) {
            RecoveryAction.REQUEUE
        } else {
            RecoveryAction.MARK_FAILED
        }
    }
}
