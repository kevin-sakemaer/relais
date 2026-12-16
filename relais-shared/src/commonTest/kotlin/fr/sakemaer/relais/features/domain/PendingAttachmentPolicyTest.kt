package fr.sakemaer.relais.features.domain

import fr.sakemaer.relais.features.messaging.domain.PendingAttachmentDisplay
import fr.sakemaer.relais.features.messaging.domain.PendingAttachmentKind
import fr.sakemaer.relais.features.messaging.domain.PendingAttachmentPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PendingAttachmentPolicyTest {

    @Test
    fun supportsCaptionAcceptsNonVoiceAttachmentsOnly() {
        assertTrue(PendingAttachmentPolicy.supportsCaption("IMAGE"))
        assertTrue(PendingAttachmentPolicy.supportsCaption(" video "))
        assertTrue(PendingAttachmentPolicy.supportsCaption("file"))

        assertFalse(PendingAttachmentPolicy.supportsCaption("AUDIO"))
        assertFalse(PendingAttachmentPolicy.supportsCaption("TEXT"))
        assertFalse(PendingAttachmentPolicy.supportsCaption("LOCATION"))
        assertFalse(PendingAttachmentPolicy.supportsCaption("CONTACT_CARD"))
        assertFalse(PendingAttachmentPolicy.supportsCaption(""))
        assertFalse(PendingAttachmentPolicy.supportsCaption("UNKNOWN"))
    }

    @Test
    fun classifyKindChecksHintsMimeAndExtensions() {
        assertEquals(listOf(PendingAttachmentKind.IMAGE, PendingAttachmentKind.VIDEO, PendingAttachmentKind.FILE), PendingAttachmentKind.entries)
        assertEquals(PendingAttachmentKind.IMAGE, PendingAttachmentPolicy.classifyKind("", "blob", isImageHint = true))
        assertEquals(PendingAttachmentKind.IMAGE, PendingAttachmentPolicy.classifyKind("IMAGE/PNG", "photo"))
        assertEquals(PendingAttachmentKind.IMAGE, PendingAttachmentPolicy.classifyKind("application/octet-stream", "PIC.WEBP"))

        assertEquals(PendingAttachmentKind.VIDEO, PendingAttachmentPolicy.classifyKind("", "blob", isVideoHint = true))
        assertEquals(PendingAttachmentKind.VIDEO, PendingAttachmentPolicy.classifyKind("video/mp4", "clip"))
        assertEquals(PendingAttachmentKind.VIDEO, PendingAttachmentPolicy.classifyKind("", "movie.MKV"))

        assertEquals(PendingAttachmentKind.FILE, PendingAttachmentPolicy.classifyKind("application/pdf", "report.pdf"))
        assertEquals(PendingAttachmentKind.FILE, PendingAttachmentPolicy.classifyKind("", "noext"))
    }

    @Test
    fun composerSendReadinessCaptionTrimmingAndDisplayDefaultsWork() {
        assertFalse(PendingAttachmentPolicy.canSendComposer("", hasPendingAttachment = false))
        assertFalse(PendingAttachmentPolicy.canSendComposer("   \n ", hasPendingAttachment = false))
        assertTrue(PendingAttachmentPolicy.canSendComposer("hello", hasPendingAttachment = false))
        assertTrue(PendingAttachmentPolicy.canSendComposer("", hasPendingAttachment = true))
        assertTrue(PendingAttachmentPolicy.canSendComposer("caption", hasPendingAttachment = true))

        assertEquals("caption", PendingAttachmentPolicy.resolveCaptionToSend("  caption \n"))
        assertEquals("", PendingAttachmentPolicy.resolveCaptionToSend("   "))

        val defaultDisplay = PendingAttachmentDisplay(PendingAttachmentKind.FILE, "doc.txt")
        assertEquals(PendingAttachmentKind.FILE, defaultDisplay.kind)
        assertEquals("doc.txt", defaultDisplay.fileName)
        assertEquals(0L, defaultDisplay.sizeBytes)
        assertEquals(0L, defaultDisplay.durationMs)
    }

    @Test
    fun formatDurationBadgeFormatsValidDurationsAndRejectsNonPositive() {
        assertNull(PendingAttachmentPolicy.formatDurationBadge(0L))
        assertNull(PendingAttachmentPolicy.formatDurationBadge(-500L))
        assertEquals("0:01", PendingAttachmentPolicy.formatDurationBadge(200L))
        assertEquals("0:09", PendingAttachmentPolicy.formatDurationBadge(9_000L))
        assertEquals("1:05", PendingAttachmentPolicy.formatDurationBadge(65_000L))
        assertEquals("12:00", PendingAttachmentPolicy.formatDurationBadge(720_000L))
    }
}
