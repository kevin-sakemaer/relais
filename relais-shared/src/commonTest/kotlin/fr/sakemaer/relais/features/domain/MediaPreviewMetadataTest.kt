package fr.sakemaer.relais.features.domain

import fr.sakemaer.relais.features.media.domain.MediaPreviewMeta
import fr.sakemaer.relais.features.media.domain.MediaPreviewMetadata
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MediaPreviewMetadataTest {

    @Test
    fun encodeParseAndSanitizeRoundTripCleanly() {
        val empty = MediaPreviewMeta()
        assertFalse(empty.hasValidDimensions)
        assertFalse(MediaPreviewMeta(width = 100, height = 0).hasValidDimensions)
        assertFalse(MediaPreviewMeta(width = 0, height = 100).hasValidDimensions)
        assertTrue(MediaPreviewMeta(width = 1080, height = 1920).hasValidDimensions)

        assertEquals("", MediaPreviewMetadata.encode(0, 1080))
        assertEquals("", MediaPreviewMetadata.encode(1080, -1))
        val encoded = MediaPreviewMetadata.encode(1080, 1920)
        assertEquals("""{"w":1080,"h":1920}""", encoded)

        val parsed = MediaPreviewMetadata.parse(encoded)
        assertEquals(MediaPreviewMeta(1080, 1920), parsed)
        assertEquals(MediaPreviewMeta(), MediaPreviewMetadata.parse(""))
        assertEquals(MediaPreviewMeta(), MediaPreviewMetadata.parse("""{"lat":48.8}"""))
        assertEquals(MediaPreviewMeta(), MediaPreviewMetadata.parse("""{"w":0,"h":120}"""))
        assertEquals(MediaPreviewMeta(), MediaPreviewMetadata.parse("""{"w":120,"h":0}"""))
        assertEquals(MediaPreviewMeta(), MediaPreviewMetadata.parse("""{"w":99999999999999,"h":10}"""))
        assertEquals(MediaPreviewMeta(), MediaPreviewMetadata.parse("""{"w":10,"h":99999999999999}"""))

        assertEquals(
            """{"w":1920,"h":1080}""",
            MediaPreviewMetadata.sanitizeForForward("""{ "w": 1920, "h": 1080, "extra": "drop" }"""),
        )
        assertEquals("", MediaPreviewMetadata.sanitizeForForward("not json"))
    }

    @Test
    fun scaledThumbSizeAndSidecarPathWorkAcrossRatios() {
        assertEquals(0 to 0, MediaPreviewMetadata.resolveScaledThumbSize(0, 100))
        assertEquals(0 to 0, MediaPreviewMetadata.resolveScaledThumbSize(100, 0))
        assertEquals(0 to 0, MediaPreviewMetadata.resolveScaledThumbSize(100, 100, 0))
        assertEquals(320 to 240, MediaPreviewMetadata.resolveScaledThumbSize(320, 240))

        assertEquals(270 to 480, MediaPreviewMetadata.resolveScaledThumbSize(1080, 1920))
        assertEquals(480 to 270, MediaPreviewMetadata.resolveScaledThumbSize(1920, 1080))
        assertEquals(1 to 480, MediaPreviewMetadata.resolveScaledThumbSize(1, 5000))
        assertEquals(480 to 1, MediaPreviewMetadata.resolveScaledThumbSize(5000, 1))

        assertEquals("", MediaPreviewMetadata.sidecarPath(""))
        assertEquals("/tmp/vid.mp4.relv.thumb", MediaPreviewMetadata.sidecarPath("/tmp/vid.mp4.relv"))
    }
}
