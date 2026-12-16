package fr.sakemaer.relais.reticulum.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream

/**
 * Strips all EXIF/GPS/camera metadata by decoding and re-encoding clean compressed images.
 */
object ExifStripper {

    data class StrippedImage(
        val formatExt: String,
        val bytes: ByteArray,
    )

    fun stripAndResize(rawBytes: ByteArray, maxDimPx: Int = 1280, quality: Int = 84): StrippedImage? {
        if (rawBytes.isEmpty()) return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, opts)
        val w = opts.outWidth
        val h = opts.outHeight
        if (w <= 0 || h <= 0) return null

        var sample = 1
        while (w / sample > maxDimPx * 2 || h / sample > maxDimPx * 2) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts) ?: return null
        val scaled = scaleDownIfNeeded(decoded, maxDimPx)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(35, 96), out)
        if (scaled !== decoded) scaled.recycle()
        decoded.recycle()
        return StrippedImage("jpg", out.toByteArray())
    }

    private fun scaleDownIfNeeded(bmp: Bitmap, maxDim: Int): Bitmap {
        val w = bmp.width
        val h = bmp.height
        val maxSide = maxOf(w, h)
        if (maxSide <= maxDim) return bmp
        val ratio = maxDim.toFloat() / maxSide.toFloat()
        val nw = (w * ratio).toInt().coerceAtLeast(1)
        val nh = (h * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bmp, nw, nh, true)
    }
}
