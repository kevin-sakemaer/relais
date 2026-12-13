package fr.sakemaer.relais.reticulum.qr

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * Pure-JVM QR bit-matrix encoder shared across Android and Desktop for `lxma://` identity links.
 */
object QrMatrixCodec {

    data class QrMatrix(
        val width: Int,
        val height: Int,
        val bits: BooleanArray,
    ) {
        fun get(x: Int, y: Int): Boolean = bits[y * width + x]

        override fun equals(other: Any?): Boolean =
            other is QrMatrix && width == other.width && height == other.height && bits.contentEquals(other.bits)

        override fun hashCode(): Int = 31 * (31 * width + height) + bits.contentHashCode()
    }

    fun encodeMatrix(payload: String, sizePx: Int = 512): QrMatrix? {
        if (payload.isBlank()) return null
        return runCatching {
            val hints = mapOf(
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 2,
                EncodeHintType.CHARACTER_SET to "UTF-8",
            )
            val m = MultiFormatWriter().encode(payload, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val bits = BooleanArray(m.width * m.height)
            for (y in 0 until m.height) {
                for (x in 0 until m.width) {
                    bits[y * m.width + x] = m.get(x, y)
                }
            }
            QrMatrix(m.width, m.height, bits)
        }.getOrNull()
    }
}
