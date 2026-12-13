package fr.sakemaer.relais.features.media.presentation

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import java.nio.ByteBuffer

internal fun decodeScaledImageBitmap(bytes: ByteArray, maxDimPx: Int): Bitmap? {
    if (bytes.isEmpty() || maxDimPx <= 0) return null
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val decoded = runCatching {
            val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val width = info.size.width
                val height = info.size.height
                val maxSide = maxOf(width, height)
                if (maxSide > maxDimPx) {
                    val ratio = maxDimPx.toFloat() / maxSide.toFloat()
                    decoder.setTargetSize(
                        (width * ratio).toInt().coerceAtLeast(1),
                        (height * ratio).toInt().coerceAtLeast(1),
                    )
                }
            }
        }.getOrNull()
        if (decoded != null) return decoded
    }

    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return@runCatching null
        var sample = 1
        while (w / sample > maxDimPx * 2 || h / sample > maxDimPx * 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }.getOrNull()
}

internal class BoundedLruCache<V : Any>(
    private val maxBytes: Int,
    private val maxEntries: Int,
    private val sizeOf: (V) -> Int,
) {
    private val map = LinkedHashMap<String, V>(32, 0.75f, true)
    private var currentBytes = 0

    fun get(key: String): V? = synchronized(this) { map[key] }

    fun put(key: String, value: V) {
        val entryBytes = sizeOf(value).coerceAtLeast(1)
        if (entryBytes > maxBytes) return
        synchronized(this) {
            val previous = map.put(key, value)
            if (previous != null) {
                currentBytes -= sizeOf(previous).coerceAtLeast(1)
            }
            currentBytes += entryBytes
            val it = map.entries.iterator()
            while (it.hasNext() && (currentBytes > maxBytes || map.size > maxEntries)) {
                val eldest = it.next()
                currentBytes -= sizeOf(eldest.value).coerceAtLeast(1)
                it.remove()
            }
        }
    }

    fun clear() = synchronized(this) {
        map.clear()
        currentBytes = 0
    }
}

internal object MediaThumbnailCache {
    private const val MAX_CACHE_BYTES = 16 * 1024 * 1024
    private const val MAX_CACHE_ENTRIES = 64

    private val cache = BoundedLruCache<Bitmap>(
        maxBytes = MAX_CACHE_BYTES,
        maxEntries = MAX_CACHE_ENTRIES,
        sizeOf = { it.allocationByteCount.coerceAtLeast(1) },
    )

    fun getImage(attachmentPath: String): Bitmap? =
        attachmentPath.takeIf { it.isNotBlank() }?.let { cache.get("img:$it") }

    fun putImage(attachmentPath: String, bitmap: Bitmap) {
        if (attachmentPath.isNotBlank()) cache.put("img:$attachmentPath", bitmap)
    }

    fun getVideo(attachmentPath: String): Bitmap? =
        attachmentPath.takeIf { it.isNotBlank() }?.let { cache.get("vid:$it") }

    fun putVideo(attachmentPath: String, bitmap: Bitmap) {
        if (attachmentPath.isNotBlank()) cache.put("vid:$attachmentPath", bitmap)
    }
}
