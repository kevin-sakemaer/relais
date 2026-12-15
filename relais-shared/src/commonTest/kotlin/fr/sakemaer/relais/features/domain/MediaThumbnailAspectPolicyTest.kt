package fr.sakemaer.relais.features.domain

import fr.sakemaer.relais.features.media.domain.MediaThumbnailAspectPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MediaThumbnailAspectPolicyTest {

    @Test
    fun fallsBackToDefaultPlaceholderWhenIntrinsicDimensionsMissing() {
        val zero = MediaThumbnailAspectPolicy.computeThumbnailSize(0, 0)
        assertEquals(MediaThumbnailAspectPolicy.DEFAULT_PLACEHOLDER_WIDTH_DP, zero.widthDp)
        assertEquals(MediaThumbnailAspectPolicy.DEFAULT_PLACEHOLDER_HEIGHT_DP, zero.heightDp)

        val negativeHeight = MediaThumbnailAspectPolicy.computeThumbnailSize(1080, -1)
        assertEquals(MediaThumbnailAspectPolicy.DEFAULT_PLACEHOLDER_WIDTH_DP, negativeHeight.widthDp)
        assertEquals(MediaThumbnailAspectPolicy.DEFAULT_PLACEHOLDER_HEIGHT_DP, negativeHeight.heightDp)
    }

    @Test
    fun preservesPortraitSquareAndLandscapeAspectRatiosWithinBounds() {
        val portrait = MediaThumbnailAspectPolicy.computeThumbnailSize(1080, 1920)
        assertTrue(portrait.heightDp > portrait.widthDp)
        assertEquals(320f, portrait.heightDp)
        assertEquals(320f * (1080f / 1920f), portrait.widthDp, 0.5f)

        val square = MediaThumbnailAspectPolicy.computeThumbnailSize(1024, 1024)
        assertEquals(240f, square.widthDp)
        assertEquals(240f, square.heightDp, 0.5f)

        val landscape = MediaThumbnailAspectPolicy.computeThumbnailSize(1920, 1080)
        assertEquals(240f, landscape.widthDp)
        assertEquals(240f / (16f / 9f), landscape.heightDp, 0.5f)

        val ultraTall = MediaThumbnailAspectPolicy.computeThumbnailSize(100, 1000)
        assertEquals(320f * MediaThumbnailAspectPolicy.MIN_ASPECT_RATIO, ultraTall.widthDp, 0.5f)

        val phoneScreenshot = MediaThumbnailAspectPolicy.computeThumbnailSize(1280, 2856)
        assertEquals(320f, phoneScreenshot.heightDp)
        assertEquals(320f * (1280f / 2856f), phoneScreenshot.widthDp, 0.5f)

        val ultraWide = MediaThumbnailAspectPolicy.computeThumbnailSize(2000, 200)
        assertEquals(240f / MediaThumbnailAspectPolicy.MAX_ASPECT_RATIO, ultraWide.heightDp, 0.5f)
    }
}
