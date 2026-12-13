package fr.sakemaer.relais.features.messaging

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.core.time.WallClock
import fr.sakemaer.relais.features.media.domain.model.SharedMediaFilter
import fr.sakemaer.relais.features.media.domain.model.SharedMediaFilterPolicy
import fr.sakemaer.relais.features.messaging.domain.MessageAttachmentPolicy
import fr.sakemaer.relais.features.messaging.domain.MessageLinkParser
import fr.sakemaer.relais.features.messaging.domain.model.MessageContentKind
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundMessageToPersist
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundStoragePort
import fr.sakemaer.relais.features.messaging.domain.usecase.ProcessInboundLxmfUseCase
import fr.sakemaer.relais.features.privacy.domain.model.GroupMembershipVerdict
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.features.privacy.domain.model.TrustVerdict
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MessageLinkParserAndAttachmentPolicyTest {

    private class FakeInboundStorage : InboundStoragePort {
        val contacts = HashMap<String, Pair<TrustVerdict?, String?>>()
        val messages = ArrayList<InboundMessageToPersist>()
        override fun getPrivacySettings() = PrivacySettings()
        override fun getContactTrust(destHash: String) = contacts[destHash.lowercase()] ?: (null to null)
        override fun createPendingRequestContact(destHash: String, displayName: String) {}
        override fun getGroupState(groupIdHex: String, senderDestHash: String) = GroupMembershipVerdict.JOINED to true
        override fun upsertGroupInvite(
            groupIdHex: String,
            groupName: String,
            invitedByHash: String,
            members: List<LxmfGroupCodec.GroupMemberDescriptor>,
        ) {}
        override fun applyGroupMutation(envelope: LxmfGroupCodec.GroupEnvelope, senderDestHash: String) {}
        override fun storeInboundReaction(targetHash: String, conversationId: String, senderHash: String, emoji: String, tsMs: Long) {}
        override fun storeInboundMessage(msg: InboundMessageToPersist) { messages += msg }
        override fun rememberContactPublicKeyIfVerified(destHash: String, publicKeyHex: String) {}
        override fun getGroupDisplayName(groupIdHex: String) = null
    }

    @Test
    fun extractLinksHandlesHttpHttpsWwwPunctuationAndParens() {
        assertTrue(MessageLinkParser.extractLinks("").isEmpty())
        assertTrue(MessageLinkParser.extractLinks("   ").isEmpty())
        assertTrue(MessageLinkParser.extractLinks("hello world").isEmpty())

        val text = "Check https://relais.fr/docs?v=1#top, www.example.org/path! " +
            "(see https://en.wikipedia.org/wiki/Mesh_(networking)) and (or https://foo.bar/baz)."
        val spans = MessageLinkParser.extractLinks(text)
        assertEquals(4, spans.size)
        assertEquals("https://relais.fr/docs?v=1#top", spans[0].displayText)
        assertEquals("https://relais.fr/docs?v=1#top", spans[0].url)
        assertEquals(spans[0].displayText, text.substring(spans[0].start, spans[0].end))

        assertEquals("www.example.org/path", spans[1].displayText)
        assertEquals("https://www.example.org/path", spans[1].url)

        assertEquals("https://en.wikipedia.org/wiki/Mesh_(networking)", spans[2].displayText)
        assertEquals("https://en.wikipedia.org/wiki/Mesh_(networking)", spans[2].url)

        assertEquals("https://foo.bar/baz", spans[3].displayText)
        assertEquals("https://foo.bar/baz", spans[3].url)
    }

    @Test
    fun extractLinksAndNormalizeRejectUnsafeOrMalformedUrls() {
        val tricky = "ftp://example.com javascript:alert(1) mailto:a@b.com " +
            "http://localhost:8080/ui https://! https://.bad.com https://bad.com./path https://single " +
            "foohttps://hidden.com a@www.hidden.org"
        val spans = MessageLinkParser.extractLinks(tricky)
        assertEquals(1, spans.size)
        assertEquals("http://localhost:8080/ui", spans[0].url)

        assertEquals("https://relais.fr", MessageLinkParser.normalizeBrowserUrl("  https://relais.fr  "))
        assertEquals("http://localhost/a", MessageLinkParser.normalizeBrowserUrl("http://localhost/a"))
        assertNull(MessageLinkParser.normalizeBrowserUrl(""))
        assertNull(MessageLinkParser.normalizeBrowserUrl("javascript:alert(1)"))
        assertNull(MessageLinkParser.normalizeBrowserUrl("https://"))
        assertNull(MessageLinkParser.normalizeBrowserUrl("https://.example.com"))
        assertNull(MessageLinkParser.normalizeBrowserUrl("https://example.com."))
        assertNull(MessageLinkParser.normalizeBrowserUrl("https://intranet"))
        assertNull(MessageLinkParser.normalizeBrowserUrl("https://user@"))
    }

    @Test
    fun attachmentPolicyClassifiesImageFilesAndSniffsMagicBytes() {
        assertTrue(MessageAttachmentPolicy.isDisplayableImage(MessageContentKind.IMAGE, "", ""))
        assertFalse(MessageAttachmentPolicy.isDisplayableImage(MessageContentKind.VIDEO, "clip.mp4", "video/mp4"))
        assertTrue(MessageAttachmentPolicy.isDisplayableImage(MessageContentKind.FILE, "camera_upload", " image/JPEG "))
        assertTrue(MessageAttachmentPolicy.isDisplayableImage(MessageContentKind.FILE, "IMG_001.PNG", "application/octet-stream"))
        assertFalse(MessageAttachmentPolicy.isDisplayableImage(MessageContentKind.FILE, "notes.pdf", "application/pdf"))

        assertEquals("jpg", MessageAttachmentPolicy.sniffImageFormatExt(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())))
        assertNull(MessageAttachmentPolicy.sniffImageFormatExt(byteArrayOf(0xFF.toByte(), 0xD8.toByte())))

        assertEquals("png", MessageAttachmentPolicy.sniffImageFormatExt(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)))
        assertNull(MessageAttachmentPolicy.sniffImageFormatExt(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)))

        assertEquals("gif", MessageAttachmentPolicy.sniffImageFormatExt("GIF87a...".encodeToByteArray()))
        assertEquals("gif", MessageAttachmentPolicy.sniffImageFormatExt("GIF89a...".encodeToByteArray()))
        assertNull(MessageAttachmentPolicy.sniffImageFormatExt("GIF88a...".encodeToByteArray()))

        assertEquals("webp", MessageAttachmentPolicy.sniffImageFormatExt("RIFF1234WEBP".encodeToByteArray()))
        assertNull(MessageAttachmentPolicy.sniffImageFormatExt("RIFF1234WAVE".encodeToByteArray()))

        assertEquals("bmp", MessageAttachmentPolicy.sniffImageFormatExt("BM1234".encodeToByteArray()))
        assertNull(MessageAttachmentPolicy.sniffImageFormatExt("B".encodeToByteArray()))
        assertNull(MessageAttachmentPolicy.sniffImageFormatExt(ByteArray(0)))
    }

    @Test
    fun sharedMediaFilterPolicyRoutesFileStoredImagesToPhotosOnly() {
        assertEquals("IMAGE", SharedMediaFilterPolicy.effectiveKindCode("file", "no_ext", "image/webp"))
        assertEquals("IMAGE", SharedMediaFilterPolicy.effectiveKindCode("FILE", "holiday.jpg", "application/octet-stream"))
        assertEquals("FILE", SharedMediaFilterPolicy.effectiveKindCode("FILE", "archive.zip", "application/zip"))
        assertEquals("VIDEO", SharedMediaFilterPolicy.effectiveKindCode("VIDEO", "clip.mp4", "video/mp4"))

        assertTrue(SharedMediaFilterPolicy.matches("FILE", "shot", "image/jpeg", SharedMediaFilter.PHOTOS))
        assertTrue(SharedMediaFilterPolicy.matches("FILE", "shot", "image/jpeg", SharedMediaFilter.ALL))
        assertFalse(SharedMediaFilterPolicy.matches("FILE", "shot", "image/jpeg", SharedMediaFilter.FILES))

        assertTrue(SharedMediaFilterPolicy.matches("FILE", "spec.pdf", "application/pdf", SharedMediaFilter.FILES))
        assertFalse(SharedMediaFilterPolicy.matches("FILE", "spec.pdf", "application/pdf", SharedMediaFilter.PHOTOS))
    }

    @Test
    fun inboundFileAttachmentWithExtensionlessImageSniffsToImage() {
        val peer = RnsIdentity.generate()
        val me = RnsIdentity.generate()
        val peerDest = RnsDestination.destinationHash(peer, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val peerHex = RelaisCryptoPrimitives.toHexLower(peerDest)
        val meDest = RnsDestination.destinationHash(me, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)

        val storage = FakeInboundStorage()
        storage.contacts[peerHex] = TrustVerdict.TRUSTED to "Atlas"
        val uc = ProcessInboundLxmfUseCase(storage, object : WallClock { override fun currentTimeMillis() = 9000L })

        uc.execute(
            LxmfMessage(
                destinationHash = meDest,
                sourceHash = peerDest,
                timestampSeconds = 1_700_000_010.0,
                title = "",
                content = "",
                fields = mapOf(
                    LxmfConstants.FIELD_FILE_ATTACHMENTS to listOf(
                        listOf("camera_capture".encodeToByteArray(), byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)),
                    ),
                ),
            ),
        )

        val stored = storage.messages.single()
        assertEquals("IMAGE", stored.kind)
        assertEquals("png", stored.attachment?.extension)
        assertEquals("image/png", stored.attachment?.mimeType)
    }

    @Test
    fun chatThumbnailsLightboxAndLinksWiringInvariants() {
        val appRoot = sequenceOf(
            File("src/main/kotlin/fr/sakemaer/relais"),
            File("app/src/main/kotlin/fr/sakemaer/relais"),
        ).first { it.isDirectory }
        val mediaContent = File(appRoot, "features/messaging/presentation/MessageMediaContent.kt").readText()
        val lightbox = File(appRoot, "features/media/presentation/ImageLightboxDialog.kt").readText()
        val sharedMedia = File(appRoot, "features/media/presentation/SharedMediaScreen.kt").readText()

        assertTrue(mediaContent.contains("decodeScaledImageBitmap"))
        assertTrue(mediaContent.contains("MessageAttachmentPolicy.isDisplayableImage"))
        assertTrue(mediaContent.contains("LinkifiedMessageText"))
        assertTrue(lightbox.contains("decodeScaledImageBitmap"))
        assertFalse(lightbox.contains("BitmapFactory.decodeByteArray"))
        assertTrue(sharedMedia.contains("SharedMediaFilterPolicy.matches(it.messageKind.name, it.attachmentName, it.attachmentMime"))
    }
}
