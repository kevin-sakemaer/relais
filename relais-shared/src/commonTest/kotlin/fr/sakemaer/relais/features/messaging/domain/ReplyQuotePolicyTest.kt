package fr.sakemaer.relais.features.messaging.domain

import kotlin.test.Test
import kotlin.test.assertEquals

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
}
