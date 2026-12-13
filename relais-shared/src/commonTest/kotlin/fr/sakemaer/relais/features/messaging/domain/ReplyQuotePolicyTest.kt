package fr.sakemaer.relais.features.messaging.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReplyQuotePolicyTest {

    private fun fmt(
        kind: String,
        body: String = "",
        name: String = "",
    ): String = ReplyQuotePolicy.formatPreview(
        kindCode = kind,
        body = body,
        attachmentName = name,
        photoLabel = "Photo",
        videoLabel = "Video",
        voiceNoteLabel = "Voice note",
        fileLabel = "File",
        locationLabel = "Shared location",
        contactCardLabel = "Shared contact",
        fallbackLabel = "Reply",
    )

    private fun rich(
        kind: String,
        body: String = "",
        name: String = "",
        mime: String = "",
        size: String = "",
        durationMs: Long = 0L,
    ): ReplyQuoteDisplay = ReplyQuotePolicy.resolveRichDisplay(
        kindCode = kind,
        body = body,
        attachmentName = name,
        attachmentMime = mime,
        attachmentSizeLabel = size,
        mediaDurationMs = durationMs,
        photoLabel = "Photo",
        videoLabel = "Video",
        voiceNoteLabel = "Voice note",
        fileLabel = "File",
        locationLabel = "Shared location",
        contactCardLabel = "Shared contact",
        fallbackLabel = "Reply",
    )

    @Test
    fun formatsMediaVoiceFileLocationAndCardPreviewsEvenWithoutCaption() {
        assertEquals("📷 Photo", fmt("IMAGE"))
        assertEquals("📷 Sunset", fmt("image", body = "  Sunset  "))
        assertEquals("🎬 Video", fmt("VIDEO"))
        assertEquals("🎬 Clip", fmt("VIDEO", body = "Clip"))
        assertEquals("🎤 Voice note", fmt("AUDIO"))
        assertEquals("🎤 Memo", fmt("AUDIO", body = "Memo"))
        assertEquals("📎 report.pdf", fmt("FILE", name = "report.pdf"))
        assertEquals("📎 Spec doc", fmt("FILE", body = "Spec doc"))
        assertEquals("📎 File", fmt("FILE"))
        assertEquals("📍 Shared location", fmt("LOCATION"))
        assertEquals("📍 Camp", fmt("LOCATION", body = "Camp"))
        assertEquals("👤 Shared contact", fmt("CONTACT_CARD"))
        assertEquals("👤 Alice", fmt("CONTACT_CARD", body = "Alice"))
        assertEquals("Hello", fmt("TEXT", body = "Hello"))
        assertEquals("note.txt", fmt("TEXT", name = "note.txt"))
        assertEquals("Reply", fmt("TEXT"))
        assertEquals(ReplyQuotePolicy.MAX_PREVIEW_CHARS, fmt("TEXT", body = "x".repeat(250)).length)
    }

    @Test
    fun resolvesRichDisplayAndDurationAndImageDetectionAcrossAllKinds() {
        assertEquals("", ReplyQuotePolicy.formatDurationMs(0L))
        assertEquals("0:01", ReplyQuotePolicy.formatDurationMs(200L))
        assertEquals("1:05", ReplyQuotePolicy.formatDurationMs(65_000L))

        assertTrue(ReplyQuotePolicy.isImageAttachment("IMAGE", "", ""))
        assertTrue(ReplyQuotePolicy.isImageAttachment("FILE", "pic.webp", ""))
        assertTrue(ReplyQuotePolicy.isImageAttachment("FILE", "blob", "image/png"))
        assertFalse(ReplyQuotePolicy.isImageAttachment("VIDEO", "frame.png", "image/png"))
        assertFalse(ReplyQuotePolicy.isImageAttachment("AUDIO", "note.ogg", "image/png"))
        assertFalse(ReplyQuotePolicy.isImageAttachment("LOCATION", "loc.png", "image/png"))
        assertFalse(ReplyQuotePolicy.isImageAttachment("CONTACT_CARD", "card.png", "image/png"))
        assertFalse(ReplyQuotePolicy.isImageAttachment("FILE", "doc.pdf", "application/pdf"))

        val imgEmpty = rich("IMAGE", name = "p.jpg")
        assertEquals(ReplyQuoteVisualKind.IMAGE, imgEmpty.visualKind)
        assertEquals("Photo", imgEmpty.title)
        assertNull(imgEmpty.subtitle)

        val imgCaption = rich("FILE", body = "Sunset", name = "p.jpg", mime = "image/jpeg")
        assertEquals(ReplyQuoteVisualKind.IMAGE, imgCaption.visualKind)
        assertEquals("Sunset", imgCaption.title)
        assertEquals("Photo", imgCaption.subtitle)

        val vidBare = rich("VIDEO", durationMs = 0L)
        assertEquals(ReplyQuoteVisualKind.VIDEO, vidBare.visualKind)
        assertEquals("Video", vidBare.title)
        assertNull(vidBare.subtitle)

        val vidCaptionOnly = rich("VIDEO", body = "Launch")
        assertEquals("Launch", vidCaptionOnly.title)
        assertEquals("Video", vidCaptionOnly.subtitle)

        val vidDur = rich("VIDEO", body = "Launch", size = "2 MB", durationMs = 12_000L)
        assertEquals("0:12", vidDur.subtitle)

        val vidSize = rich("VIDEO", size = "4 MB", durationMs = 0L)
        assertEquals("4 MB", vidSize.subtitle)

        val voiceBare = rich("AUDIO", durationMs = 0L)
        assertEquals(ReplyQuoteVisualKind.AUDIO, voiceBare.visualKind)
        assertEquals("Voice note", voiceBare.title)
        assertEquals("0:01", voiceBare.subtitle)

        val voiceDur = rich("AUDIO", durationMs = 74_000L)
        assertEquals("1:14", voiceDur.subtitle)

        val fileNamed = rich("FILE", name = "report.pdf", size = "180 KB")
        assertEquals(ReplyQuoteVisualKind.FILE, fileNamed.visualKind)
        assertEquals("report.pdf", fileNamed.title)
        assertEquals("180 KB", fileNamed.subtitle)

        val fileFallback = rich("FILE")
        assertEquals("File", fileFallback.title)
        assertNull(fileFallback.subtitle)

        val fileBody = rich("FILE", body = "Budget")
        assertEquals("Budget", fileBody.title)

        val locBare = rich("LOCATION")
        assertEquals(ReplyQuoteVisualKind.LOCATION, locBare.visualKind)
        assertEquals("Shared location", locBare.title)
        assertNull(locBare.subtitle)

        val locNamed = rich("LOCATION", body = "Camp")
        assertEquals("Camp", locNamed.title)
        assertEquals("Shared location", locNamed.subtitle)

        val cardBare = rich("CONTACT_CARD")
        assertEquals(ReplyQuoteVisualKind.CONTACT_CARD, cardBare.visualKind)
        assertEquals("Shared contact", cardBare.title)
        assertNull(cardBare.subtitle)

        val cardNamed = rich("CONTACT_CARD", body = "Alice")
        assertEquals("Alice", cardNamed.title)
        assertEquals("Shared contact", cardNamed.subtitle)

        val txtBody = rich("TEXT", body = "Hello")
        assertEquals(ReplyQuoteVisualKind.TEXT, txtBody.visualKind)
        assertEquals("Hello", txtBody.title)
        assertNull(txtBody.subtitle)

        val txtName = rich("TEXT", name = "snippet.txt")
        assertEquals("snippet.txt", txtName.title)

        val txtFallback = rich("TEXT")
        assertEquals("Reply", txtFallback.title)
    }
}
