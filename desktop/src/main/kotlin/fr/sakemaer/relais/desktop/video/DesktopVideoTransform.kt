package fr.sakemaer.relais.desktop.video

import kotlin.math.roundToInt

data class CropRect(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
)

data class RotatedRgba(
    val rgbaBytes: ByteArray,
    val width: Int,
    val height: Int,
)

/**
 * Aspect-ratio-preserving webcam center-crop geometry and clockwise RGBA rotation
 * for Desktop video capture & remote rendering.
 */
object DesktopVideoTransform {

    fun computeCenterCropRect(
        srcWidth: Int,
        srcHeight: Int,
        dstWidth: Int,
        dstHeight: Int,
    ): CropRect {
        if (srcWidth <= 0 || srcHeight <= 0 || dstWidth <= 0 || dstHeight <= 0) {
            return CropRect(0, 0, srcWidth.coerceAtLeast(1), srcHeight.coerceAtLeast(1))
        }
        val srcRatio = srcWidth.toDouble() / srcHeight.toDouble()
        val dstRatio = dstWidth.toDouble() / dstHeight.toDouble()
        return if (srcRatio > dstRatio) {
            val cropW = (srcHeight * dstRatio).roundToInt().coerceIn(1, srcWidth)
            CropRect(x = (srcWidth - cropW) / 2, y = 0, width = cropW, height = srcHeight)
        } else if (srcRatio < dstRatio) {
            val cropH = (srcWidth / dstRatio).roundToInt().coerceIn(1, srcHeight)
            CropRect(x = 0, y = (srcHeight - cropH) / 2, width = srcWidth, height = cropH)
        } else {
            CropRect(x = 0, y = 0, width = srcWidth, height = srcHeight)
        }
    }

    fun rotateRgba(
        rgba: ByteArray,
        width: Int,
        height: Int,
        rotationDeg: Int,
    ): RotatedRgba {
        val norm = ((rotationDeg % 360) + 360) % 360
        if (norm == 0 || width <= 0 || height <= 0 || rgba.size < width * height * 4) {
            return RotatedRgba(rgba, width, height)
        }
        val out = ByteArray(width * height * 4)
        val (outW, outH) = when (norm) {
            90 -> {
                for (sy in 0 until height) {
                    val dx = (height - 1) - sy
                    for (sx in 0 until width) {
                        val dy = sx
                        val sOff = (sy * width + sx) * 4
                        val dOff = (dy * height + dx) * 4
                        out[dOff] = rgba[sOff]
                        out[dOff + 1] = rgba[sOff + 1]
                        out[dOff + 2] = rgba[sOff + 2]
                        out[dOff + 3] = rgba[sOff + 3]
                    }
                }
                height to width
            }
            180 -> {
                for (sy in 0 until height) {
                    val dy = (height - 1) - sy
                    for (sx in 0 until width) {
                        val dx = (width - 1) - sx
                        val sOff = (sy * width + sx) * 4
                        val dOff = (dy * width + dx) * 4
                        out[dOff] = rgba[sOff]
                        out[dOff + 1] = rgba[sOff + 1]
                        out[dOff + 2] = rgba[sOff + 2]
                        out[dOff + 3] = rgba[sOff + 3]
                    }
                }
                width to height
            }
            270 -> {
                for (sy in 0 until height) {
                    val dx = sy
                    for (sx in 0 until width) {
                        val dy = (width - 1) - sx
                        val sOff = (sy * width + sx) * 4
                        val dOff = (dy * height + dx) * 4
                        out[dOff] = rgba[sOff]
                        out[dOff + 1] = rgba[sOff + 1]
                        out[dOff + 2] = rgba[sOff + 2]
                        out[dOff + 3] = rgba[sOff + 3]
                    }
                }
                height to width
            }
            else -> return RotatedRgba(rgba, width, height)
        }
        return RotatedRgba(out, outW, outH)
    }
}
