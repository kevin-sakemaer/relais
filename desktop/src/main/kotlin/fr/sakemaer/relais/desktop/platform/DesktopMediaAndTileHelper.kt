package fr.sakemaer.relais.desktop.platform

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import fr.sakemaer.relais.reticulum.qr.QrMatrixCodec
import fr.sakemaer.relais.shared.core.RelaisBuildVersion
import org.jetbrains.skia.Image
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import javax.imageio.ImageIO

class DesktopMediaAndTileHelper(
    private val dirs: DesktopAppDirs,
    private val vault: DesktopVault,
) {
    private val imageCache = ConcurrentHashMap<String, ImageBitmap>()

    fun loadVaultImageBitmap(vaultName: String): ImageBitmap? {
        if (vaultName.isBlank()) return null
        imageCache[vaultName]?.let { return it }
        val bytes = vault.readAttachmentBytes(vaultName) ?: return null
        val bmp = runCatching { Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull() ?: return null
        if (imageCache.size < 128) imageCache[vaultName] = bmp
        return bmp
    }

    fun stripExifIfImage(rawBytes: ByteArray, fileName: String): ByteArray {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext !in setOf("jpg", "jpeg", "png")) return rawBytes
        return runCatching {
            val img = ImageIO.read(ByteArrayInputStream(rawBytes)) ?: return rawBytes
            val out = ByteArrayOutputStream()
            val fmt = if (ext == "png") "png" else "jpg"
            if (ImageIO.write(img, fmt, out)) out.toByteArray() else rawBytes
        }.getOrDefault(rawBytes)
    }

    fun renderQrPngBytes(payload: String, sizePx: Int = 512): ByteArray? {
        val m = QrMatrixCodec.encodeMatrix(payload, sizePx) ?: return null
        val bi = BufferedImage(m.width, m.height, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until m.height) {
            for (x in 0 until m.width) {
                bi.setRGB(x, y, if (m.get(x, y)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
            }
        }
        val baos = ByteArrayOutputStream()
        ImageIO.write(bi, "png", baos)
        return baos.toByteArray()
    }

    fun decodeQrFromImageFile(file: File): String? = runCatching {
        val img = ImageIO.read(file) ?: return null
        val w = img.width
        val h = img.height
        val pixels = IntArray(w * h)
        img.getRGB(0, 0, w, h, pixels, 0, w)
        val source = RGBLuminanceSource(w, h, pixels)
        val bitmap = BinaryBitmap(HybridBinarizer(source))
        MultiFormatReader().decode(bitmap).text
    }.getOrNull()

    fun fetchOsmTile(zoom: Int, x: Int, y: Int): ImageBitmap? {
        val diskFile = File(dirs.tileCacheDir, "$zoom/$x/$y.png")
        val bytes = if (diskFile.isFile && diskFile.length() > 0L) {
            runCatching { diskFile.readBytes() }.getOrNull()
        } else {
            runCatching {
                val conn = URL("https://tile.openstreetmap.org/$zoom/$x/$y.png").openConnection() as HttpURLConnection
                conn.connectTimeout = 4000
                conn.readTimeout = 4000
                conn.setRequestProperty("User-Agent", "Relais-Desktop/${RelaisBuildVersion.VERSION_NAME}")
                if (conn.responseCode == 200) {
                    val data = conn.inputStream.readBytes()
                    diskFile.parentFile?.mkdirs()
                    diskFile.writeBytes(data)
                    data
                } else null
            }.getOrNull()
        } ?: return null
        return runCatching { Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()
    }
}
