package fr.sakemaer.relais.features.media.domain

data class MediaPreviewMeta(
    val width: Int = 0,
    val height: Int = 0,
) {
    val hasValidDimensions: Boolean
        get() = width > 0 && height > 0
}

/**
 * Pure-Kotlin codec and sizing helper for persisted media preview dimensions (`{"w":...,"h":...}`)
 * and lightweight encrypted sidecar thumbnail sizing (`<= 480px`).
 */
object MediaPreviewMetadata {

    const val THUMB_MAX_DIM_PX = 480
    const val THUMB_JPEG_QUALITY = 72
    const val THUMB_SIDECAR_SUFFIX = ".thumb"

    private val WIDTH_REGEX = Regex(""""w"\s*:\s*(\d+)""")
    private val HEIGHT_REGEX = Regex(""""h"\s*:\s*(\d+)""")

    fun encode(width: Int, height: Int): String {
        if (width <= 0 || height <= 0) return ""
        return """{"w":$width,"h":$height}"""
    }

    fun parse(metadataJson: String): MediaPreviewMeta {
        if (metadataJson.isBlank()) return MediaPreviewMeta()
        val w = WIDTH_REGEX.find(metadataJson)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        val h = HEIGHT_REGEX.find(metadataJson)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        return if (w > 0 && h > 0) MediaPreviewMeta(w, h) else MediaPreviewMeta()
    }

    fun sanitizeForForward(metadataJson: String): String {
        val parsed = parse(metadataJson)
        return encode(parsed.width, parsed.height)
    }

    fun resolveScaledThumbSize(
        sourceWidth: Int,
        sourceHeight: Int,
        maxDimPx: Int = THUMB_MAX_DIM_PX,
    ): Pair<Int, Int> {
        if (sourceWidth <= 0 || sourceHeight <= 0 || maxDimPx <= 0) return 0 to 0
        val maxSide = maxOf(sourceWidth, sourceHeight)
        if (maxSide <= maxDimPx) return sourceWidth to sourceHeight
        val scale = maxDimPx.toFloat() / maxSide.toFloat()
        return (sourceWidth * scale).toInt().coerceAtLeast(1) to (sourceHeight * scale).toInt().coerceAtLeast(1)
    }

    fun sidecarPath(attachmentPath: String): String =
        if (attachmentPath.isBlank()) "" else "$attachmentPath$THUMB_SIDECAR_SUFFIX"
}
