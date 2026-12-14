package fr.sakemaer.relais.features.messaging.domain

/** Display model for an active outgoing attachment upload bar. */
data class UploadProgressDisplay(
    val fraction: Float?,
    val percent: Int?,
)

/** Pure domain policy resolving upload progress formatting and cancellation eligibility. */
object MessageUploadPolicy {
    fun resolveUploadDisplay(
        isOutgoing: Boolean,
        hasAttachment: Boolean,
        isTrackedActive: Boolean,
        trackedFraction: Float?,
    ): UploadProgressDisplay? {
        if (!isOutgoing || !hasAttachment || !isTrackedActive) return null
        val clamped = trackedFraction?.coerceIn(0f, 1f)
        val pct = clamped?.let { (it * 100f).toInt() }
        return UploadProgressDisplay(fraction = clamped, percent = pct)
    }

    fun canCancelUpload(
        isOutgoing: Boolean,
        hasAttachment: Boolean,
        isTrackedActive: Boolean,
        isSendingOrQueued: Boolean,
    ): Boolean = isOutgoing && hasAttachment && (isTrackedActive || isSendingOrQueued)

    fun canRetryFailedMessage(
        isOutgoing: Boolean,
        isFailed: Boolean,
    ): Boolean = isOutgoing && isFailed
}
