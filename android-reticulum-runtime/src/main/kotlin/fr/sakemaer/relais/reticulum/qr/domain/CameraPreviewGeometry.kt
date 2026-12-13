package fr.sakemaer.relais.reticulum.qr.domain

import kotlin.math.abs
import kotlin.math.max

data class CameraSize(
    val width: Int,
    val height: Int,
)

data class PreviewTransform(
    val scaleX: Float,
    val scaleY: Float,
    val pivotX: Float,
    val pivotY: Float,
    val rotationDegrees: Float,
)

object CameraPreviewGeometry {

    private const val MAX_PREVIEW_SIDE = 1920
    private const val MIN_PREVIEW_SIDE = 480

    fun chooseSupportedSize(
        availableSizes: List<CameraSize>,
        preferredWidth: Int,
        preferredHeight: Int,
    ): CameraSize {
        val valid = availableSizes.filter { it.width > 0 && it.height > 0 }
        if (valid.isEmpty()) return CameraSize(preferredWidth, preferredHeight)
        val capped = valid.filter { max(it.width, it.height) <= MAX_PREVIEW_SIDE }.ifEmpty { valid }
        val candidates = capped.filter { minOf(it.width, it.height) >= MIN_PREVIEW_SIDE }.ifEmpty { capped }
        val targetRatio = preferredWidth.toDouble() / preferredHeight.toDouble()
        val targetArea = preferredWidth.toLong() * preferredHeight.toLong()
        return candidates.minWith(
            compareBy<CameraSize>(
                { abs((it.width.toDouble() / it.height.toDouble()) - targetRatio) },
                { abs(it.width.toLong() * it.height.toLong() - targetArea) },
            ),
        )
    }

    fun computeCenterCropTransform(
        viewWidth: Int,
        viewHeight: Int,
        bufferWidth: Int,
        bufferHeight: Int,
        sensorOrientationDegrees: Int,
        displayRotationDegrees: Int,
    ): PreviewTransform {
        if (viewWidth <= 0 || viewHeight <= 0 || bufferWidth <= 0 || bufferHeight <= 0) {
            return PreviewTransform(1f, 1f, 0f, 0f, 0f)
        }
        val normalizedSensor = ((sensorOrientationDegrees % 360) + 360) % 360
        val normalizedDisplay = ((displayRotationDegrees % 360) + 360) % 360

        // Camera2 natively rotates SurfaceTexture to natural orientation (ROTATION_0) using sensorOrientation.
        val sensorSwapsAxes = normalizedSensor == 90 || normalizedSensor == 270
        val contentWidth = if (sensorSwapsAxes) bufferHeight.toFloat() else bufferWidth.toFloat()
        val contentHeight = if (sensorSwapsAxes) bufferWidth.toFloat() else bufferHeight.toFloat()

        val displaySwapsAxes = normalizedDisplay == 90 || normalizedDisplay == 270
        val orientedWidth = if (displaySwapsAxes) contentHeight else contentWidth
        val orientedHeight = if (displaySwapsAxes) contentWidth else contentHeight

        val viewW = viewWidth.toFloat()
        val viewH = viewHeight.toFloat()
        val uniformScale = max(viewW / orientedWidth, viewH / orientedHeight)

        val scaleX = (contentWidth * uniformScale) / viewW
        val scaleY = (contentHeight * uniformScale) / viewH
        val rotationDegrees = ((360 - normalizedDisplay) % 360).toFloat()

        return PreviewTransform(
            scaleX = scaleX,
            scaleY = scaleY,
            pivotX = viewW / 2f,
            pivotY = viewH / 2f,
            rotationDegrees = rotationDegrees,
        )
    }
}
