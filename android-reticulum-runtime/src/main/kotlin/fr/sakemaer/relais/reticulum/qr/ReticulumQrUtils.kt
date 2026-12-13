package fr.sakemaer.relais.reticulum.qr

import android.graphics.Bitmap
import android.graphics.Color

object ReticulumQrUtils {
    fun renderQrBitmap(payload: String, sizePx: Int = 512): Bitmap? {
        val matrix = QrMatrixCodec.encodeMatrix(payload, sizePx) ?: return null
        val bmp = Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                bmp.setPixel(x, y, if (matrix.get(x, y)) Color.BLACK else Color.WHITE)
            }
        }
        return bmp
    }
}
