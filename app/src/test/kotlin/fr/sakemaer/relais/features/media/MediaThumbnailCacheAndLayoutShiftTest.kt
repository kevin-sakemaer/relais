package fr.sakemaer.relais.features.media

import fr.sakemaer.relais.features.media.presentation.BoundedLruCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MediaThumbnailCacheAndLayoutShiftTest {

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "app/build.gradle.kts").isFile) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Unable to locate repo root")
    }

    @Test
    fun boundedLruCacheEvictsLeastRecentlyUsedRespectsByteBudgetAndClears() {
        val cache = BoundedLruCache<ByteArray>(maxBytes = 10, maxEntries = 3, sizeOf = { it.size })

        cache.put("k1", ByteArray(4))
        cache.put("k2", ByteArray(4))
        // Touch k1 so k2 becomes least recently used
        assertEquals(4, cache.get("k1")?.size)

        cache.put("k3", ByteArray(4))
        // 4 + 4 + 4 > 10 -> eldest (k2) must be evicted
        assertNull(cache.get("k2"))
        assertEquals(4, cache.get("k1")?.size)
        assertEquals(4, cache.get("k3")?.size)

        // Entry count eviction when maxEntries = 3
        val smallEntryCache = BoundedLruCache<ByteArray>(maxBytes = 100, maxEntries = 2, sizeOf = { it.size })
        smallEntryCache.put("a", ByteArray(2))
        smallEntryCache.put("b", ByteArray(2))
        smallEntryCache.put("c", ByteArray(2))
        assertNull(smallEntryCache.get("a"))
        assertEquals(2, smallEntryCache.get("b")?.size)
        assertEquals(2, smallEntryCache.get("c")?.size)

        // Replacing same key updates byte count properly without evicting valid items
        cache.put("k1", ByteArray(5))
        assertEquals(5, cache.get("k1")?.size)
        assertEquals(4, cache.get("k3")?.size)

        // Oversized single entry is ignored
        cache.put("huge", ByteArray(11))
        assertNull(cache.get("huge"))

        cache.clear()
        assertNull(cache.get("k1"))
        assertNull(cache.get("k3"))
    }

    @Test
    fun imageAndVideoThumbnailsUseFixedDimensionsLruCacheAndCleanInitialScroll() {
        val root = findRepoRoot()
        val mediaSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/MessageMediaContent.kt").readText()
        val screenSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/ConversationScreen.kt").readText()

        assertTrue(mediaSrc.contains("private val MEDIA_THUMB_WIDTH"))
        assertTrue(mediaSrc.contains("private val MEDIA_THUMB_HEIGHT"))
        assertTrue(mediaSrc.contains(".size(width = MEDIA_THUMB_WIDTH, height = MEDIA_THUMB_HEIGHT)"))
        assertFalse("Old mismatched 160.dp x 120.dp image placeholder must not return", mediaSrc.contains("160.dp, height = 120.dp"))
        assertTrue(mediaSrc.contains("MediaThumbnailCache.getImage("))
        assertTrue(mediaSrc.contains("MediaThumbnailCache.putImage("))
        assertTrue(mediaSrc.contains("MediaThumbnailCache.getVideo("))
        assertTrue(mediaSrc.contains("MediaThumbnailCache.putVideo("))

        assertTrue(screenSrc.contains("lastTopMessageHash"))
    }
}
