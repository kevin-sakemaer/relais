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
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import javax.imageio.stream.MemoryCacheImageOutputStream

class DesktopMediaAndTileHelper(
    private val dirs: DesktopAppDirs,
    private val vault: DesktopVault,
) {
    private val imageCache = ConcurrentHashMap<String, ImageBitmap>()
    private val videoThumbCache = ConcurrentHashMap<String, ImageBitmap>()
    private val videoThumbMisses = ConcurrentHashMap.newKeySet<String>()

    fun loadVaultImageBitmap(vaultName: String): ImageBitmap? {
        if (vaultName.isBlank()) return null
        imageCache[vaultName]?.let { return it }
        val bytes = vault.readAttachmentBytes(vaultName) ?: return null
        val bmp = runCatching { Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull() ?: return null
        if (imageCache.size < 128) imageCache[vaultName] = bmp
        return bmp
    }

    fun loadVaultVideoThumbnailBitmap(vaultName: String): ImageBitmap? {
        if (vaultName.isBlank()) return null
        videoThumbCache[vaultName]?.let { return it }
        if (videoThumbMisses.contains(vaultName)) return null
        DesktopOsPaths.ensurePrivateDir(dirs.exportCacheDir, dirs.os)
        val id = UUID.randomUUID().toString().take(8)
        val tmpVideo = File(dirs.exportCacheDir, "vthumb_in_$id.mp4")
        val tmpFrame = File(dirs.exportCacheDir, "vthumb_out_$id.jpg")
        try {
            if (!vault.exportAttachmentToFile(vaultName, tmpVideo)) {
                videoThumbMisses.add(vaultName)
                return null
            }
            val proc = runCatching {
                ProcessBuilder(
                    "ffmpeg", "-y", "-loglevel", "error",
                    "-i", tmpVideo.absolutePath,
                    "-frames:v", "1", "-q:v", "4",
                    tmpFrame.absolutePath,
                ).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
            }.getOrNull() ?: run {
                videoThumbMisses.add(vaultName)
                return null
            }
            val finished = proc.waitFor(4, TimeUnit.SECONDS)
            if (!finished || proc.exitValue() != 0 || !tmpFrame.isFile || tmpFrame.length() == 0L) {
                if (!finished) proc.destroyForcibly()
                videoThumbMisses.add(vaultName)
                return null
            }
            val bmp = runCatching { Image.makeFromEncoded(tmpFrame.readBytes()).toComposeImageBitmap() }.getOrNull()
            if (bmp != null) {
                if (videoThumbCache.size < 64) videoThumbCache[vaultName] = bmp
                return bmp
            }
            videoThumbMisses.add(vaultName)
            return null
        } finally {
            runCatching { tmpVideo.delete() }
            runCatching { tmpFrame.delete() }
        }
    }

    fun exportVaultVideoToTempFile(vaultName: String, fileName: String, mimeType: String): File? {
        if (vaultName.isBlank()) return null
        DesktopOsPaths.ensurePrivateDir(dirs.exportCacheDir, dirs.os)
        DesktopOsPaths.pruneExportCache(dirs.exportCacheDir)
        val safeName = DesktopOsPaths.buildSafeExportFileName(fileName, mimeType, "VIDEO")
        val target = File(dirs.exportCacheDir, "vplay_${UUID.randomUUID().toString().take(8)}_$safeName")
        return if (vault.exportAttachmentToFile(vaultName, target) && target.isFile && target.length() > 0L) {
            target
        } else {
            runCatching { target.delete() }
            null
        }
    }

    fun stripExifIfImage(rawBytes: ByteArray, fileName: String): ByteArray =
        prepareImageBytes(rawBytes, fileName, maxDimPx = Int.MAX_VALUE, jpegQuality = 90).first

    fun prepareImageBytes(
        rawBytes: ByteArray,
        fileName: String,
        maxDimPx: Int,
        jpegQuality: Int,
    ): Pair<ByteArray, String> {
        val cleanExt = fileName.substringAfterLast('.', "jpg").lowercase()
        val decoded = runCatching { ImageIO.read(ByteArrayInputStream(rawBytes)) }.getOrNull()
            ?: return rawBytes to fileName
        val w = decoded.width
        val h = decoded.height
        val maxSide = maxOf(w, h)
        val scale = if (maxDimPx in 1 until maxSide) maxDimPx.toDouble() / maxSide.toDouble() else 1.0
        val outW = (w * scale).toInt().coerceAtLeast(1)
        val outH = (h * scale).toInt().coerceAtLeast(1)
        val rgb = BufferedImage(outW, outH, BufferedImage.TYPE_INT_RGB)
        val g = rgb.createGraphics()
        try {
            g.color = java.awt.Color.WHITE
            g.fillRect(0, 0, outW, outH)
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            g.drawImage(decoded, 0, 0, outW, outH, null)
        } finally {
            g.dispose()
        }
        val out = ByteArrayOutputStream()
        val writers = ImageIO.getImageWritersByFormatName("jpeg")
        if (!writers.hasNext()) {
            if (ImageIO.write(rgb, if (cleanExt == "png") "png" else "jpg", out)) {
                return out.toByteArray() to fileName
            }
            return rawBytes to fileName
        }
        val writer = writers.next()
        try {
            val param = writer.defaultWriteParam.apply {
                if (canWriteCompressed()) {
                    compressionMode = ImageWriteParam.MODE_EXPLICIT
                    compressionQuality = (jpegQuality.coerceIn(35, 96) / 100f)
                }
            }
            MemoryCacheImageOutputStream(out).use { mcios ->
                writer.output = mcios
                writer.write(null, IIOImage(rgb, null, null), param)
            }
        } finally {
            writer.dispose()
        }
        val base = fileName.substringBeforeLast('.').ifBlank { "photo" }
        return out.toByteArray() to "$base.jpg"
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
