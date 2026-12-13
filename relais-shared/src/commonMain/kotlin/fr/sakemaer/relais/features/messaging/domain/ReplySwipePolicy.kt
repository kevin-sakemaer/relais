package fr.sakemaer.relais.features.messaging.domain

/**
 * Pure directional displacement and threshold rules for swipe-to-reply on message rows:
 * incoming messages swipe right (+), while outgoing self messages swipe left (-).
 */
object ReplySwipePolicy {

    const val TRIGGER_THRESHOLD_DP = 56f
    const val MAX_OFFSET_DP = 76f

    fun clampOffsetPx(
        outgoing: Boolean,
        rawOffsetPx: Float,
        maxOffsetPx: Float,
    ): Float = if (outgoing) {
        rawOffsetPx.coerceIn(-maxOffsetPx, 0f)
    } else {
        rawOffsetPx.coerceIn(0f, maxOffsetPx)
    }

    fun progress(
        offsetPx: Float,
        triggerThresholdPx: Float,
    ): Float = if (triggerThresholdPx <= 0f) {
        0f
    } else {
        (kotlin.math.abs(offsetPx) / triggerThresholdPx).coerceIn(0f, 1f)
    }

    fun shouldTriggerReply(
        outgoing: Boolean,
        offsetPx: Float,
        triggerThresholdPx: Float,
    ): Boolean = if (outgoing) {
        offsetPx <= -triggerThresholdPx
    } else {
        offsetPx >= triggerThresholdPx
    }
}
