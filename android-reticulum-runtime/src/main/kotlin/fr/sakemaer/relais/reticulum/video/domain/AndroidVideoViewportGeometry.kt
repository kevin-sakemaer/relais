package fr.sakemaer.relais.reticulum.video.domain

data class VideoSurfaceTransform(
    val scaleX: Float,
    val scaleY: Float,
    val pivotX: Float,
    val pivotY: Float,
    val rotationDegrees: Float,
)

/**
 * Pure geometry helpers for upright Android Camera2 rotation reporting and
 * aspect-ratio-preserving `TextureView` remote fit / PiP transforms.
 */
object AndroidVideoViewportGeometry {

    fun computeUprightRotationDeg(
        sensorOrientationDeg: Int,
        isFrontCamera: Boolean,
        displayRotationDeg: Int = 0,
    ): Int = if (isFrontCamera) {
        ((sensorOrientationDeg + displayRotationDeg) % 360 + 360) % 360
    } else {
        ((sensorOrientationDeg - displayRotationDeg) % 360 + 360) % 360
    }

    fun computeRemoteFitTransform(
        viewWidth: Int,
        viewHeight: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        rotationDeg: Int,
    ): VideoSurfaceTransform {
        if (viewWidth <= 0 || viewHeight <= 0 || sourceWidth <= 0 || sourceHeight <= 0) {
            return VideoSurfaceTransform(1f, 1f, 0f, 0f, 0f)
        }
        val normRot = ((rotationDeg % 360) + 360) % 360
        val swaps = normRot == 90 || normRot == 270
        val dispW = if (swaps) sourceHeight.toFloat() else sourceWidth.toFloat()
        val dispH = if (swaps) sourceWidth.toFloat() else sourceHeight.toFloat()
        val viewW = viewWidth.toFloat()
        val viewH = viewHeight.toFloat()
        val fitScale = minOf(viewW / dispW, viewH / dispH)
        val targetW = dispW * fitScale
        val targetH = dispH * fitScale
        val scaleX = (if (swaps) targetH else targetW) / viewW
        val scaleY = (if (swaps) targetW else targetH) / viewH
        return VideoSurfaceTransform(
            scaleX = scaleX,
            scaleY = scaleY,
            pivotX = viewW / 2f,
            pivotY = viewH / 2f,
            rotationDegrees = normRot.toFloat(),
        )
    }
}
