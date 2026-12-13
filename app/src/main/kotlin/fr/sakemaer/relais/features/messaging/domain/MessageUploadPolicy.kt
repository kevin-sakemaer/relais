package fr.sakemaer.relais.features.messaging.domain

data class UploadProgressDisplay(
    val fraction: Float?,
    val percent: Int?,
)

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
}
