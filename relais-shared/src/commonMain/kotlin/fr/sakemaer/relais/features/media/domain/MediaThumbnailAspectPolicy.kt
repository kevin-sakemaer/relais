package fr.sakemaer.relais.features.media.domain

data class ThumbnailBoxDp(
    val widthDp: Float,
    val heightDp: Float,
)

/**
 * Computes bounded thumbnail dimensions while preserving the original aspect ratio of
 * images and videos within sane visual bounds.
 */
object MediaThumbnailAspectPolicy {

    const val DEFAULT_PLACEHOLDER_WIDTH_DP = 220f
    const val DEFAULT_PLACEHOLDER_HEIGHT_DP = 165f
    const val MIN_ASPECT_RATIO = 0.42f
    const val MAX_ASPECT_RATIO = 2.2f

    fun computeThumbnailSize(
        intrinsicWidth: Int,
        intrinsicHeight: Int,
        maxWidthDp: Float = 240f,
        maxHeightDp: Float = 320f,
        minWidthDp: Float = 120f,
        minHeightDp: Float = 100f,
    ): ThumbnailBoxDp {
        if (intrinsicWidth <= 0 || intrinsicHeight <= 0) {
            return ThumbnailBoxDp(
                widthDp = DEFAULT_PLACEHOLDER_WIDTH_DP.coerceAtMost(maxWidthDp),
                heightDp = DEFAULT_PLACEHOLDER_HEIGHT_DP.coerceAtMost(maxHeightDp),
            )
        }
        val clampedRatio = (intrinsicWidth.toFloat() / intrinsicHeight.toFloat())
            .coerceIn(MIN_ASPECT_RATIO, MAX_ASPECT_RATIO)
        val boxRatio = maxWidthDp / maxHeightDp
        return if (clampedRatio >= boxRatio) {
            val w = maxWidthDp
            val h = (w / clampedRatio).coerceIn(minHeightDp, maxHeightDp)
            ThumbnailBoxDp(widthDp = w, heightDp = h)
        } else {
            val h = maxHeightDp
            val w = (h * clampedRatio).coerceIn(minWidthDp, maxWidthDp)
            ThumbnailBoxDp(widthDp = w, heightDp = h)
        }
    }
}
