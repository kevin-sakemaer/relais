package fr.sakemaer.relais.desktop.video

import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale

/**
 * Self-contained JNI bindings to BSD-3-Clause `libvpx` (`native/relais-vpx`).
 * Safely degrades to `isAvailable == false` if the native binary is not bundled
 * on the current platform/environment.
 */
object DesktopVpxJni {

    val isAvailable: Boolean by lazy { loadNativeLibrary() }

    private fun loadNativeLibrary(): Boolean = runCatching {
        val (dir, fileName) = platformLibrarySpec() ?: return false
        val resourcePath = "/natives/$dir/$fileName"
        val stream = DesktopVpxJni::class.java.getResourceAsStream(resourcePath) ?: return false
        val tmpDir = Files.createTempDirectory("relais-vpx-")
        tmpDir.toFile().deleteOnExit()
        val target = tmpDir.resolve(fileName)
        stream.use { Files.copy(it, target, StandardCopyOption.REPLACE_EXISTING) }
        target.toFile().deleteOnExit()
        System.load(target.toAbsolutePath().toString())
        true
    }.getOrDefault(false)

    private fun platformLibrarySpec(): Pair<String, String>? {
        val os = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT)
        val archRaw = System.getProperty("os.arch").orEmpty().lowercase(Locale.ROOT)
        val arch = when {
            archRaw.contains("aarch64") || archRaw.contains("arm64") -> "aarch64"
            archRaw.contains("64") -> "x86_64"
            else -> return null
        }
        return when {
            os.contains("linux") -> "linux-$arch" to "librelais_vpx.so"
            os.contains("mac") || os.contains("darwin") -> {
                val macArch = if (arch == "aarch64") "arm64" else "x86_64"
                "macos-$macArch" to "librelais_vpx.dylib"
            }
            os.contains("win") -> "windows-$arch" to "relais_vpx.dll"
            else -> null
        }
    }

    @JvmStatic external fun nativeCreateEncoder(width: Int, height: Int, fps: Int, bitrateKbps: Int): Long
    @JvmStatic external fun nativeUpdateBitrate(handle: Long, bitrateKbps: Int): Boolean
    @JvmStatic external fun nativeEncodeRgb24(handle: Long, rgbBytes: ByteArray, isBgr: Boolean, pts90k: Long, forceKey: Boolean): ByteArray?
    @JvmStatic external fun nativeDestroyEncoder(handle: Long)

    @JvmStatic external fun nativeCreateDecoder(): Long
    @JvmStatic external fun nativeDecodeToRgba(handle: Long, vp8Bytes: ByteArray, outDims: IntArray): ByteArray?
    @JvmStatic external fun nativeDestroyDecoder(handle: Long)

    class VpxEncoder(
        rawWidth: Int,
        rawHeight: Int,
        val fps: Int,
        bitrateBps: Int,
    ) {
        val width: Int = (rawWidth and 1.inv()).coerceAtLeast(160)
        val height: Int = (rawHeight and 1.inv()).coerceAtLeast(120)
        private var handle: Long = if (isAvailable) {
            nativeCreateEncoder(width, height, fps, (bitrateBps / 1000).coerceAtLeast(40))
        } else 0L

        val isOpen: Boolean get() = handle != 0L

        fun updateBitrate(bitrateBps: Int): Boolean {
            val h = handle
            if (h == 0L) return false
            return nativeUpdateBitrate(h, (bitrateBps / 1000).coerceAtLeast(40))
        }

        fun encodeRgb24(rgb24: ByteArray, isBgr: Boolean, pts90k: Long, forceKey: Boolean): ByteArray? {
            val h = handle
            if (h == 0L) return null
            return nativeEncodeRgb24(h, rgb24, isBgr, pts90k, forceKey)
        }

        fun close() {
            val h = handle
            handle = 0L
            if (h != 0L) nativeDestroyEncoder(h)
        }
    }

    class VpxDecoder {
        private var handle: Long = if (isAvailable) nativeCreateDecoder() else 0L

        val isOpen: Boolean get() = handle != 0L

        data class DecodedRgbaFrame(val width: Int, val height: Int, val rgbaBytes: ByteArray)

        fun decode(vp8Bytes: ByteArray): DecodedRgbaFrame? {
            val h = handle
            if (h == 0L || vp8Bytes.isEmpty()) return null
            val dims = IntArray(2)
            val rgba = nativeDecodeToRgba(h, vp8Bytes, dims) ?: return null
            val w = dims[0]
            val vh = dims[1]
            if (w <= 0 || vh <= 0 || rgba.size != w * vh * 4) return null
            return DecodedRgbaFrame(w, vh, rgba)
        }

        fun close() {
            val h = handle
            handle = 0L
            if (h != 0L) nativeDestroyDecoder(h)
        }
    }
}
