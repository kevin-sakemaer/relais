package fr.sakemaer.relais.desktop.video

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.openpnp.capture.CaptureDevice
import org.openpnp.capture.CaptureStream
import org.openpnp.capture.OpenPnpCapture
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

data class DesktopWebcamDevice(
    val id: String,
    val name: String,
)

/**
 * Cross-platform webcam capture backed by MIT-licensed `org.openpnp:openpnp-capture-java`
 * (Linux V4L2/PipeWire, macOS AVFoundation, Windows MediaFoundation/DirectShow).
 */
class DesktopWebcamCapture {
    private val running = AtomicBoolean(false)
    private var captureThread: Thread? = null

    fun listDevices(): List<DesktopWebcamDevice> = runCatching {
        val ctx = OpenPnpCapture()
        try {
            ctx.devices.map { d -> DesktopWebcamDevice(id = d.uniqueId, name = d.name.ifBlank { "Camera ${d.uniqueId}" }) }
        } finally {
            runCatching { ctx.close() }
        }
    }.getOrDefault(emptyList())

    fun start(
        deviceId: String?,
        targetWidth: Int,
        targetHeight: Int,
        fps: Int,
        onFrame: (rgb24: ByteArray, width: Int, height: Int, preview: ImageBitmap?) -> Unit,
        onError: (String) -> Unit = {},
    ) {
        stop()
        val evenW = (targetWidth and 1.inv()).coerceAtLeast(160)
        val evenH = (targetHeight and 1.inv()).coerceAtLeast(120)
        running.set(true)
        captureThread = Thread({
            var ctx: OpenPnpCapture? = null
            var stream: CaptureStream? = null
            try {
                ctx = OpenPnpCapture()
                val devices = ctx.devices
                val dev: CaptureDevice = devices.firstOrNull { it.uniqueId == deviceId }
                    ?: devices.firstOrNull()
                    ?: run {
                        onError("No webcam available")
                        return@Thread
                    }
                val targetRatio = evenW.toDouble() / evenH.toDouble()
                val chosenFmt = dev.formats.minByOrNull { f ->
                    val info = f.formatInfo
                    val ratioDiff = abs((info.width.toDouble() / info.height.coerceAtLeast(1).toDouble()) - targetRatio)
                    val underPenalty = if (info.width < evenW || info.height < evenH) 200.0 else 0.0
                    ratioDiff * 1_000.0 + underPenalty + abs(info.width - evenW) + abs(info.height - evenH) + abs(info.fps - fps) * 4.0
                } ?: dev.formats.firstOrNull() ?: run {
                    onError("No supported format on webcam ${dev.name}")
                    return@Thread
                }
                stream = dev.openStream(chosenFmt)
                val intervalMs = (1_000L / fps.coerceIn(5, 30)).coerceAtLeast(25L)
                var scaledImg: BufferedImage? = null
                while (running.get()) {
                    val loopStart = System.currentTimeMillis()
                    if (stream.hasNewFrame()) {
                        val raw = stream.capture()
                        if (raw != null && raw.width > 0 && raw.height > 0) {
                            val targetImg = if (raw.width == evenW && raw.height == evenH) {
                                raw
                            } else {
                                val buf = scaledImg?.takeIf { it.width == evenW && it.height == evenH }
                                    ?: BufferedImage(evenW, evenH, BufferedImage.TYPE_3BYTE_BGR).also { scaledImg = it }
                                val crop = DesktopVideoTransform.computeCenterCropRect(raw.width, raw.height, evenW, evenH)
                                val g = buf.createGraphics()
                                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                                g.drawImage(
                                    raw,
                                    0, 0, evenW, evenH,
                                    crop.x, crop.y, crop.x + crop.width, crop.y + crop.height,
                                    null,
                                )
                                g.dispose()
                                buf
                            }
                            val (rgb24, rgbaPreview) = extractRgb24AndRgba(targetImg, evenW, evenH)
                            val bmp = runCatching {
                                Image.makeRaster(
                                    ImageInfo(evenW, evenH, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL),
                                    rgbaPreview,
                                    evenW * 4,
                                ).toComposeImageBitmap()
                            }.getOrNull()
                            onFrame(rgb24, evenW, evenH, bmp)
                        }
                    }
                    val spent = System.currentTimeMillis() - loopStart
                    val sleepMs = intervalMs - spent
                    if (sleepMs > 2L) Thread.sleep(sleepMs)
                }
            } catch (_: InterruptedException) {
            } catch (t: Throwable) {
                if (running.get()) onError(t.message ?: "Webcam capture error")
            } finally {
                running.set(false)
                runCatching { stream?.close() }
                runCatching { ctx?.close() }
            }
        }, "RelaisDesktopWebcam").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running.set(false)
        val t = captureThread
        captureThread = null
        if (t != null && Thread.currentThread() !== t) {
            t.interrupt()
            runCatching { t.join(400L) }
        }
    }

    private fun extractRgb24AndRgba(img: BufferedImage, w: Int, h: Int): Pair<ByteArray, ByteArray> {
        val pixels = IntArray(w * h)
        img.getRGB(0, 0, w, h, pixels, 0, w)
        val rgb24 = ByteArray(w * h * 3)
        val rgba = ByteArray(w * h * 4)
        var i3 = 0
        var i4 = 0
        for (argb in pixels) {
            val r = ((argb ushr 16) and 0xFF).toByte()
            val g = ((argb ushr 8) and 0xFF).toByte()
            val b = (argb and 0xFF).toByte()
            rgb24[i3++] = r
            rgb24[i3++] = g
            rgb24[i3++] = b
            rgba[i4++] = r
            rgba[i4++] = g
            rgba[i4++] = b
            rgba[i4++] = 0xFF.toByte()
        }
        return rgb24 to rgba
    }
}
