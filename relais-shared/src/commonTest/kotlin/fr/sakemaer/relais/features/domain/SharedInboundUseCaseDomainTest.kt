package fr.sakemaer.relais.features.domain

import fr.sakemaer.relais.core.time.WallClock
import fr.sakemaer.relais.features.messaging.domain.model.TypingKind
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundAttachmentClassifier
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundAttachmentData
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundMessageToPersist
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundStoragePort
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundTelemetrySample
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundTelemetrySerializer
import fr.sakemaer.relais.features.messaging.domain.usecase.ProcessInboundLxmfUseCase
import fr.sakemaer.relais.features.privacy.domain.model.GroupMembershipVerdict
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.features.privacy.domain.model.TrustVerdict
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfContactCardCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfInteractionCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.lxmf.LxmfReadReceiptCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfTelemetryCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfTypingCodec
import fr.sakemaer.relais.reticulum.lxmf.TelemetryFullStreamEntry
import fr.sakemaer.relais.reticulum.lxmf.TelemetrySnapshot
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class RecordingInboundStorage : InboundStoragePort {
    var settings = PrivacySettings()
    val trustMap = HashMap<String, Pair<TrustVerdict?, String?>>()
    val groupMap = HashMap<Pair<String, String>, Pair<GroupMembershipVerdict?, Boolean>>()
    val groupNames = HashMap<String, String>()
    val storedMessages = ArrayList<InboundMessageToPersist>()
    val storedSamples = ArrayList<InboundTelemetrySample>()
    val pendingRequests = ArrayList<Pair<String, String>>()
    val invites = ArrayList<String>()
    val mutations = ArrayList<LxmfGroupCodec.GroupAction>()
    val reactions = ArrayList<String>()
    val removedReactions = ArrayList<String>()
    val caps = ArrayList<Pair<String, Int>>()
    val receipts = ArrayList<List<String>>()
    val typings = ArrayList<TypingKind?>()
    val clearedTypings = ArrayList<String>()
    val pubKeys = ArrayList<Pair<String, String>>()

    override fun getPrivacySettings(): PrivacySettings = settings
    override fun getContactTrust(destHash: String) = trustMap[destHash] ?: (null to null)
    override fun createPendingRequestContact(destHash: String, displayName: String) {
        pendingRequests += destHash to displayName
        trustMap[destHash] = TrustVerdict.REQUEST_PENDING to displayName
    }
    override fun getGroupState(groupIdHex: String, senderDestHash: String) = groupMap[groupIdHex to senderDestHash] ?: (null to false)
    override fun upsertGroupInvite(groupIdHex: String, groupName: String, invitedByHash: String, members: List<LxmfGroupCodec.GroupMemberDescriptor>) {
        invites += groupIdHex
    }
    override fun applyGroupMutation(envelope: LxmfGroupCodec.GroupEnvelope, senderDestHash: String) { mutations += envelope.action }
    override fun storeInboundReaction(targetHash: String, conversationId: String, senderHash: String, emoji: String, tsMs: Long) {
        reactions += "$targetHash:$emoji"
    }
    override fun removeInboundReaction(targetHash: String, conversationId: String, senderHash: String, emoji: String) {
        super.removeInboundReaction(targetHash, conversationId, senderHash, emoji)
        removedReactions += "$targetHash:$emoji"
    }
    override fun storeInboundMessage(msg: InboundMessageToPersist) { storedMessages += msg }
    override fun hasStoredMessage(messageHash: String): Boolean =
        super.hasStoredMessage(messageHash) || storedMessages.any { it.messageHash == messageHash }
    override fun storeInboundTelemetrySample(sample: InboundTelemetrySample) {
        super.storeInboundTelemetrySample(sample)
        storedSamples += sample
    }
    override fun rememberContactPublicKeyIfVerified(destHash: String, publicKeyHex: String) { pubKeys += destHash to publicKeyHex }
    override fun getGroupDisplayName(groupIdHex: String): String? = groupNames[groupIdHex]
    override fun markPeerCapabilities(destHash: String, mask: Int) {
        super.markPeerCapabilities(destHash, mask)
        caps += destHash to mask
    }
    override fun recordInboundReadReceipt(senderDestHash: String, targetMessageHashes: List<String>, readAtMs: Long) {
        super.recordInboundReadReceipt(senderDestHash, targetMessageHashes, readAtMs)
        receipts += targetMessageHashes
    }
    override fun recordInboundTyping(conversationId: String, senderDestHash: String, kind: TypingKind?, ttlMs: Long) {
        super.recordInboundTyping(conversationId, senderDestHash, kind, ttlMs)
        typings += kind
    }
    override fun clearInboundTyping(conversationId: String, senderDestHash: String) {
        super.clearInboundTyping(conversationId, senderDestHash)
        clearedTypings += conversationId
    }
}

class SharedInboundUseCaseDomainTest {

    private fun hexBytes(fill: Int, size: Int = 16) = ByteArray(size) { fill.toByte() }
    private fun hexStr(fill: Int, size: Int = 16) = hexBytes(fill, size).joinToString("") { "%02x".format(it) }

    private fun inboundMsg(
        srcFill: Int,
        content: String,
        msgHashFill: Int? = 0x77,
        fields: Map<Int, Any?> = emptyMap(),
        tsSec: Double = 1750000.0,
    ) = LxmfMessage(
        destinationHash = hexBytes(0x99),
        sourceHash = hexBytes(srcFill),
        timestampSeconds = tsSec,
        title = "",
        content = content,
        fields = fields,
        messageHash = msgHashFill?.let { hexBytes(it, 32) },
    )

    @Test
    fun attachmentClassifierCoversImagesAudioAndFiles() {
        val jpegAtt = InboundAttachmentClassifier.buildAttachmentData(
            LxmfAttachmentsCodec.DecodedAttachments(image = LxmfAttachmentsCodec.ImageAttachment("jpeg", byteArrayOf(1, 2))),
        )
        assertEquals("jpg", jpegAtt?.extension)
        assertEquals("IMAGE", jpegAtt?.kind)

        val pngAtt = InboundAttachmentClassifier.buildAttachmentData(
            LxmfAttachmentsCodec.DecodedAttachments(image = LxmfAttachmentsCodec.ImageAttachment("png", byteArrayOf(1, 2))),
        )
        assertEquals("png", pngAtt?.extension)

        val oggByMagic = InboundAttachmentClassifier.buildAttachmentData(
            LxmfAttachmentsCodec.DecodedAttachments(audio = LxmfAttachmentsCodec.AudioAttachment(0x01, "OggS0000".encodeToByteArray())),
        )
        assertEquals("audio/ogg", oggByMagic?.mimeType)

        val opusByMode = InboundAttachmentClassifier.buildAttachmentData(
            LxmfAttachmentsCodec.DecodedAttachments(audio = LxmfAttachmentsCodec.AudioAttachment(LxmfAttachmentsCodec.AUDIO_MODE_OPUS, byteArrayOf(1, 2, 3))),
        )
        assertEquals("ogg", opusByMode?.extension)

        val codec2ByMode = InboundAttachmentClassifier.buildAttachmentData(
            LxmfAttachmentsCodec.DecodedAttachments(audio = LxmfAttachmentsCodec.AudioAttachment(0x02, byteArrayOf(1, 2))),
        )
        assertEquals("c2", codec2ByMode?.extension)

        val wav = InboundAttachmentClassifier.buildAttachmentData(
            LxmfAttachmentsCodec.DecodedAttachments(audio = LxmfAttachmentsCodec.AudioAttachment(LxmfAttachmentsCodec.AUDIO_MODE_CUSTOM, "RIFF1234WAVE".encodeToByteArray())),
        )
        assertEquals("wav", wav?.extension)

        val id3 = InboundAttachmentClassifier.buildAttachmentData(
            LxmfAttachmentsCodec.DecodedAttachments(audio = LxmfAttachmentsCodec.AudioAttachment(LxmfAttachmentsCodec.AUDIO_MODE_CUSTOM, "ID3abc".encodeToByteArray())),
        )
        assertEquals("mp3", id3?.extension)

        val mp3Sync = InboundAttachmentClassifier.buildAttachmentData(
            LxmfAttachmentsCodec.DecodedAttachments(audio = LxmfAttachmentsCodec.AudioAttachment(LxmfAttachmentsCodec.AUDIO_MODE_CUSTOM, byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte()))),
        )
        assertEquals("mp3", mp3Sync?.extension)

        val m4a = InboundAttachmentClassifier.buildAttachmentData(
            LxmfAttachmentsCodec.DecodedAttachments(audio = LxmfAttachmentsCodec.AudioAttachment(LxmfAttachmentsCodec.AUDIO_MODE_CUSTOM, "0000ftyp".encodeToByteArray())),
        )
        assertEquals("m4a", m4a?.extension)

        val flac = InboundAttachmentClassifier.buildAttachmentData(
            LxmfAttachmentsCodec.DecodedAttachments(audio = LxmfAttachmentsCodec.AudioAttachment(LxmfAttachmentsCodec.AUDIO_MODE_CUSTOM, "fLaC123".encodeToByteArray())),
        )
        assertEquals("flac", flac?.extension)

        val customBin = InboundAttachmentClassifier.buildAttachmentData(
            LxmfAttachmentsCodec.DecodedAttachments(audio = LxmfAttachmentsCodec.AudioAttachment(LxmfAttachmentsCodec.AUDIO_MODE_CUSTOM, byteArrayOf(0, 1))),
        )
        assertEquals("bin", customBin?.extension)

        val pcm = InboundAttachmentClassifier.buildAttachmentData(
            LxmfAttachmentsCodec.DecodedAttachments(audio = LxmfAttachmentsCodec.AudioAttachment(LxmfAttachmentsCodec.AUDIO_MODE_PCM_FALLBACK, byteArrayOf(0, 1))),
        )
        assertEquals("pcm", pcm?.extension)

        val fileSniffedPng = InboundAttachmentClassifier.buildAttachmentData(
            LxmfAttachmentsCodec.DecodedAttachments(
                files = listOf(LxmfAttachmentsCodec.FileAttachment("payload", byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0, 0, 0, 0))),
            ),
        )
        assertEquals("IMAGE", fileSniffedPng?.kind)
        assertEquals("png", fileSniffedPng?.extension)

        assertEquals("IMAGE", InboundAttachmentClassifier.buildAttachmentData(LxmfAttachmentsCodec.DecodedAttachments(files = listOf(LxmfAttachmentsCodec.FileAttachment("a.jpg", byteArrayOf(1)))))?.kind)
        assertEquals("VIDEO", InboundAttachmentClassifier.buildAttachmentData(LxmfAttachmentsCodec.DecodedAttachments(files = listOf(LxmfAttachmentsCodec.FileAttachment("a.mp4", byteArrayOf(1)))))?.kind)
        assertEquals("AUDIO", InboundAttachmentClassifier.buildAttachmentData(LxmfAttachmentsCodec.DecodedAttachments(files = listOf(LxmfAttachmentsCodec.FileAttachment("a.ogg", byteArrayOf(1)))))?.kind)
        assertEquals("FILE", InboundAttachmentClassifier.buildAttachmentData(LxmfAttachmentsCodec.DecodedAttachments(files = listOf(LxmfAttachmentsCodec.FileAttachment("a.pdf", byteArrayOf(1)))))?.kind)
        assertNull(InboundAttachmentClassifier.buildAttachmentData(LxmfAttachmentsCodec.DecodedAttachments()))
    }

    @Test
    fun telemetrySerializerDedupesFormatsAllSensorsAndEscapes() {
        val snapFull = TelemetrySnapshot(
            location = LxmfTelemetryCodec.LocationTelemetry(43.6, 1.44, 150.0, 1.5, 90.0, 8.0, 1_750_000_000L, 82, true),
            fixTimestampSec = 1_750_000_000L,
            batteryPercent = 82,
            batteryCharging = true,
            batteryTempC = 31.2,
            pressureHpa = 1013.5,
            temperatureC = 22.0,
            humidityPct = 40.0,
            lightLux = 300.0,
            rssiDbm = -68.0,
            snrDb = 11.0,
            linkQualityPct = 95.0,
            cpuLoadPct = 20.0,
            ramUsedPct = 45.0,
            nvmUsedPct = 55.0,
            information = "ok\\n\r\t\"1\"",
            customFields = mapOf("k\"1" to "v\n2"),
        )
        val entry = TelemetryFullStreamEntry(null, 1_750_000_000L, snapFull)
        assertEquals(1, InboundTelemetrySerializer.dedupeAndSort(listOf(entry, entry)).size)
        assertEquals(1_750_000_000_000L, InboundTelemetrySerializer.resolveFixTsMs(snapFull, 999L))
        assertEquals(999L, InboundTelemetrySerializer.resolveFixTsMs(snapFull.copy(fixTimestampSec = 123L), 999L))
        val json = InboundTelemetrySerializer.buildMetaJson(snapFull, isLive = true)
        assertTrue(json.contains(""""lat":43.6"""))
        assertTrue(json.contains(""""spd":1.50"""))
        assertTrue(json.contains(""""brg":90.00"""))
        assertTrue(json.contains(""""custom":{"""))
        val bare = TelemetrySnapshot(
            location = LxmfTelemetryCodec.LocationTelemetry(43.6, 1.44, 0.0, -1.0, -1.0, 5.0, 1_750_000_000L),
            fixTimestampSec = 1_750_000_000L,
            information = " ",
        )
        assertTrue(InboundTelemetrySerializer.buildMetaJson(bare, isLive = false).contains(""""live":false"""))
    }

    @Test
    fun processInboundUseCaseCoversDmGroupReceiptsTypingTelemetryReactionsAndCards() {
        val storage = RecordingInboundStorage()
        val nowMs = 1_750_000_000_000L
        val useCase = ProcessInboundLxmfUseCase(storage, object : WallClock { override fun currentTimeMillis() = nowMs })
        val alice = hexStr(0x11)
        val groupId = hexStr(0xAA)

        // Default privacy (OFF): text-only DMs from strangers route quietly to Message Requests (no notification)
        assertNull(useCase.execute(inboundMsg(0x21, "hi", msgHashFill = 0x20, tsSec = 0.0)))
        assertEquals(listOf(hexStr(0x21)), storage.pendingRequests.map { it.first })
        assertEquals("TEXT", storage.storedMessages.last().kind)
        assertNull(storage.storedMessages.last().attachment)
        // Follow-up text from REQUEST_PENDING still stays quiet when OFF and does not duplicate contact creation
        assertNull(useCase.execute(inboundMsg(0x21, "again", msgHashFill = 0x21, tsSec = 1.0)))
        assertEquals(1, storage.pendingRequests.size)

        // Blocked peer DM is dropped silently regardless of privacy switch
        storage.trustMap[hexStr(0x23)] = TrustVerdict.BLOCKED to "Blocked"
        assertNull(useCase.execute(inboundMsg(0x23, "spam", msgHashFill = 0x2A, tsSec = 2.0)))

        // Pure emoji reaction fallback, contact card, and location pin from non-contact are ignored
        assertNull(useCase.execute(inboundMsg(0x21, "👍", msgHashFill = 0x2B, fields = LxmfInteractionCodec.encodeReactionFields(alice + alice, "👍"))))
        assertNull(useCase.execute(inboundMsg(0x21, "Card", msgHashFill = 0x2C, fields = LxmfContactCardCodec.encodeFields(LxmfContactCardCodec.ContactCardPayload(alice, "Alice")))))
        assertNull(useCase.execute(inboundMsg(0x21, "Pin", msgHashFill = 0x2D, fields = mapOf(LxmfConstants.FIELD_LOCATION_PIN to true))))

        // Enable unknown messages -> empty attachment without text is dropped silently (strict text-only unknown senders)
        storage.settings = PrivacySettings(allowUnknownMessages = true, typingIndicatorsEnabled = true)
        val reqAtt = LxmfAttachmentsCodec.encodeFields(image = LxmfAttachmentsCodec.ImageAttachment("png", byteArrayOf(1, 2, 3)))
        assertNull(useCase.execute(inboundMsg(0x22, "", msgHashFill = null, fields = reqAtt)))
        assertEquals(1, storage.pendingRequests.size)

        // Unknown message with caption when ON -> delivers to inbox with notification, text-only, keeps REQUEST_PENDING
        val reqTextEv = useCase.execute(inboundMsg(0x22, "Hello", msgHashFill = 0x29, fields = reqAtt))
        assertEquals("Hello", reqTextEv?.preview)
        assertEquals(2, storage.pendingRequests.size)
        assertEquals("TEXT", storage.storedMessages.last().kind)
        assertNull(storage.storedMessages.last().attachment)
        // Duplicate messageHash is ignored without re-notifying
        assertNull(useCase.execute(inboundMsg(0x22, "Hello", msgHashFill = 0x29, fields = reqAtt)))

        storage.trustMap[alice] = TrustVerdict.TRUSTED to "Alice"
        // Typing TEXT & STOP
        assertNull(
            useCase.execute(
                inboundMsg(0x11, "", 0x02, LxmfTypingCodec.encodeTypingFields(LxmfTypingCodec.TypingActivity.TEXT)),
            ),
        )
        assertEquals(TypingKind.TEXT, storage.typings.last())
        assertNull(
            useCase.execute(
                inboundMsg(0x11, "", 0x03, LxmfTypingCodec.encodeTypingFields(LxmfTypingCodec.TypingActivity.STOP)),
            ),
        )
        assertNull(storage.typings.last())

        // Read receipt
        val targetHash = hexStr(0x55, 32)
        assertNull(
            useCase.execute(
                inboundMsg(0x11, "", 0x04, LxmfReadReceiptCodec.encodeReadReceiptFields(listOf(targetHash), 1750000L)),
            ),
        )
        assertEquals(listOf(targetHash), storage.receipts.last())

        // Pure silent telemetry (single & stream), explicit pin & legacy LIVE pin
        val packedTele = LxmfTelemetryCodec.encodeTelemetrySnapshot(
            TelemetrySnapshot(
                location = LxmfTelemetryCodec.LocationTelemetry(43.6, 1.44, 150.0, 0.0, 0.0, 8.0, 1_750_000_000L, 90, false),
                fixTimestampSec = 1_750_000_000L,
                batteryPercent = 90,
            ),
        )
        assertNull(
            useCase.execute(
                inboundMsg(0x11, "", 0x05, mapOf(LxmfConstants.FIELD_TELEMETRY to packedTele)),
            ),
        )
        assertEquals(hexStr(0x05, 32), storage.storedSamples.last().sampleId)

        val stream = listOf(listOf(hexBytes(0x11), 1750000L, packedTele), listOf(hexBytes(0x11), 1750005L, packedTele))
        assertNull(
            useCase.execute(
                inboundMsg(0x11, "", 0x06, mapOf(LxmfConstants.FIELD_TELEMETRY_STREAM to stream)),
            ),
        )

        val pinEv = useCase.execute(
            inboundMsg(0x11, "Here", 0x07, mapOf(LxmfConstants.FIELD_TELEMETRY to packedTele, LxmfConstants.FIELD_LOCATION_PIN to true)),
        )
        assertEquals("📍 Here", pinEv?.preview)
        assertEquals("LOCATION", storage.storedMessages.last().kind)

        val liveLegacyEv = useCase.execute(
            inboundMsg(0x11, "LIVE", 0x08, mapOf(LxmfConstants.FIELD_TELEMETRY to packedTele)),
        )
        assertEquals("📍 LIVE", liveLegacyEv?.preview)

        // Reaction add + remove
        val reactEv = useCase.execute(
            inboundMsg(0x11, "👍", 0x09, LxmfInteractionCodec.encodeReactionFields(targetHash, "👍", remove = false)),
        )
        assertEquals("👍", reactEv?.preview)
        assertNull(
            useCase.execute(
                inboundMsg(0x11, "", 0x0A, LxmfInteractionCodec.encodeReactionFields(targetHash, "👍", remove = true)),
            ),
        )
        assertEquals(listOf("$targetHash:👍"), storage.removedReactions)

        // Contact card
        val bobId = RnsIdentity.generate()
        val bobHex = RnsDestination.destinationHash(bobId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
            .joinToString("") { "%02x".format(it) }
        val pkHex = bobId.publicKey.joinToString("") { "%02x".format(it) }
        val cardEv = useCase.execute(
            inboundMsg(
                0x11,
                "",
                0x0B,
                LxmfContactCardCodec.encodeFields(LxmfContactCardCodec.ContactCardPayload(bobHex, "Bob", pkHex, "Meet Bob")),
            ),
        )
        assertEquals("Bob", cardEv?.preview)
        assertEquals(listOf(bobHex to pkHex), storage.pubKeys)

        // Direct text (with capability field) & blank drop
        val textEv = useCase.execute(inboundMsg(0x11, "Hello", 0x0C, LxmfReadReceiptCodec.encodeCapabilityFields()))
        assertEquals("Hello", textEv?.preview)
        assertNull(useCase.execute(inboundMsg(0x11, "   ", 0x0D)))

        // Attachment kinds through processConversationPayload (including IMAGE + mixed telemetry)
        val imgEv = useCase.execute(
            inboundMsg(
                0x11,
                "",
                0x0D,
                LxmfAttachmentsCodec.encodeFields(image = LxmfAttachmentsCodec.ImageAttachment("png", byteArrayOf(1, 2))) +
                    mapOf(LxmfConstants.FIELD_TELEMETRY to packedTele),
            ),
        )
        assertEquals("photo.png", imgEv?.preview)
        val vidEv = useCase.execute(
            inboundMsg(0x11, "", 0x0E, LxmfAttachmentsCodec.encodeFields(files = listOf(LxmfAttachmentsCodec.FileAttachment("clip.mp4", byteArrayOf(1))))),
        )
        assertEquals("clip.mp4", vidEv?.preview)
        val audEv = useCase.execute(
            inboundMsg(0x11, "", 0x0F, LxmfAttachmentsCodec.encodeFields(audio = LxmfAttachmentsCodec.AudioAttachment(0x10, byteArrayOf(1, 2)))),
        )
        assertEquals("voice.ogg", audEv?.preview)
        val docEv = useCase.execute(
            inboundMsg(0x11, "", 0x10, LxmfAttachmentsCodec.encodeFields(files = listOf(LxmfAttachmentsCodec.FileAttachment("spec.pdf", byteArrayOf(1))))),
        )
        assertEquals("spec.pdf", docEv?.preview)

        // Group messages: drop, invite, typing, rename, text
        assertNull(
            useCase.execute(
                inboundMsg(0x22, "hi", 0x11, LxmfGroupCodec.encodeFields(LxmfGroupCodec.GroupEnvelope(groupId, LxmfGroupCodec.GroupAction.INVITE, "Team"))),
            ),
        )
        val invEv = useCase.execute(
            inboundMsg(
                0x11,
                "",
                0x12,
                LxmfGroupCodec.encodeFields(
                    LxmfGroupCodec.GroupEnvelope(
                        groupId,
                        LxmfGroupCodec.GroupAction.INVITE,
                        "Team",
                        listOf(LxmfGroupCodec.GroupMemberDescriptor(alice, "Alice")),
                    ),
                ),
            ),
        )
        assertEquals("Team", invEv?.title)
        storage.groupMap[groupId to alice] = GroupMembershipVerdict.JOINED to true
        storage.groupNames[groupId] = "Team"
        assertNull(
            useCase.execute(
                inboundMsg(
                    0x11,
                    "",
                    0x13,
                    LxmfGroupCodec.encodeFields(LxmfGroupCodec.GroupEnvelope(groupId, LxmfGroupCodec.GroupAction.MESSAGE)) +
                        LxmfTypingCodec.encodeTypingFields(LxmfTypingCodec.TypingActivity.VOICE),
                ),
            ),
        )
        assertEquals(TypingKind.VOICE, storage.typings.last())
        assertNull(
            useCase.execute(
                inboundMsg(0x11, "", 0x14, LxmfGroupCodec.encodeFields(LxmfGroupCodec.GroupEnvelope(groupId, LxmfGroupCodec.GroupAction.RENAME, "Team 2"))),
            ),
        )
        assertEquals(LxmfGroupCodec.GroupAction.RENAME, storage.mutations.last())
        val grpMsgEv = useCase.execute(
            inboundMsg(0x11, "Group hi", 0x15, LxmfGroupCodec.encodeFields(LxmfGroupCodec.GroupEnvelope(groupId, LxmfGroupCodec.GroupAction.MESSAGE))),
        )
        assertEquals("Team · Alice", grpMsgEv?.title)

        // Unknown sender name inside JOINED group (member list hit + hash fallback)
        val carol = hexStr(0x56)
        storage.trustMap[carol] = TrustVerdict.TRUSTED to ""
        storage.groupMap[groupId to carol] = GroupMembershipVerdict.JOINED to true
        val carolEv1 = useCase.execute(
            inboundMsg(
                0x56,
                "Hi 1",
                0x16,
                LxmfGroupCodec.encodeFields(
                    LxmfGroupCodec.GroupEnvelope(
                        groupId,
                        LxmfGroupCodec.GroupAction.MESSAGE,
                        members = listOf(LxmfGroupCodec.GroupMemberDescriptor(carol, "Carol")),
                    ),
                ),
            ),
        )
        assertEquals("Team · Carol", carolEv1?.title)
        val carolEv2 = useCase.execute(
            inboundMsg(0x56, "Hi 2", 0x17, LxmfGroupCodec.encodeFields(LxmfGroupCodec.GroupEnvelope(groupId, LxmfGroupCodec.GroupAction.MESSAGE))),
        )
        assertEquals("Team · ${carol.take(8)}", carolEv2?.title)

        val defaultPort = object : InboundStoragePort {
            override fun getPrivacySettings() = PrivacySettings()
            override fun getContactTrust(destHash: String) = null to null
            override fun createPendingRequestContact(destHash: String, displayName: String) = Unit
            override fun getGroupState(groupIdHex: String, senderDestHash: String) = null to false
            override fun upsertGroupInvite(groupIdHex: String, groupName: String, invitedByHash: String, members: List<LxmfGroupCodec.GroupMemberDescriptor>) = Unit
            override fun applyGroupMutation(envelope: LxmfGroupCodec.GroupEnvelope, senderDestHash: String) = Unit
            override fun storeInboundReaction(targetHash: String, conversationId: String, senderHash: String, emoji: String, tsMs: Long) = Unit
            override fun storeInboundMessage(msg: InboundMessageToPersist) = Unit
            override fun rememberContactPublicKeyIfVerified(destHash: String, publicKeyHex: String) = Unit
            override fun getGroupDisplayName(groupIdHex: String) = null
        }
        defaultPort.markPeerSupportsReadReceipts("aa")
        defaultPort.markPeerCapabilities("aa", 1)
        defaultPort.removeInboundReaction("h", "c", "s", "👍")
        defaultPort.storeInboundTelemetrySample(InboundTelemetrySample("s", "h", "{}", 1L))
        defaultPort.recordInboundReadReceipt("s", listOf("h"), 1L)
        defaultPort.recordInboundTyping("c", "s", TypingKind.TEXT, 1000L)
        defaultPort.clearInboundTyping("c", "s")
        assertNotNull(InboundAttachmentData("FILE", "bin", "f", "application/octet-stream", byteArrayOf(1), 5L))
    }

    @Test
    fun inboundAttachmentClassifierCoversSpooledAttachments() {
        val spooledImg = InboundAttachmentClassifier.buildAttachmentData(
            LxmfAttachmentsCodec.DecodedAttachments(
                image = LxmfAttachmentsCodec.ImageAttachment("png", ByteArray(0), "/tmp/img.bin", 4096L, byteArrayOf()),
            ),
        )
        assertEquals("/tmp/img.bin", spooledImg?.spooledFilePath)
        assertEquals(4096L, spooledImg?.byteSize)

        val spooledAud = InboundAttachmentClassifier.buildAttachmentData(
            LxmfAttachmentsCodec.DecodedAttachments(
                audio = LxmfAttachmentsCodec.AudioAttachment(LxmfAttachmentsCodec.AUDIO_MODE_OPUS, ByteArray(0), "/tmp/aud.bin", 2048L, "OggS".toByteArray()),
            ),
        )
        assertEquals("ogg", spooledAud?.extension)
        assertEquals("/tmp/aud.bin", spooledAud?.spooledFilePath)

        val spooledVid = InboundAttachmentClassifier.buildAttachmentData(
            LxmfAttachmentsCodec.DecodedAttachments(
                files = listOf(LxmfAttachmentsCodec.FileAttachment("movie.mp4", ByteArray(0), "/tmp/vid.bin", 512_000_000L, byteArrayOf(0, 0, 0, 24))),
            ),
        )
        assertEquals("VIDEO", spooledVid?.kind)
        assertEquals(512_000_000L, spooledVid?.byteSize)
        assertEquals("/tmp/vid.bin", spooledVid?.spooledFilePath)
    }

    @Test
    fun directReplyReactionAndPiggybackedReadReceiptsRecordImplicitReads() {
        val storage = RecordingInboundStorage()
        val nowMs = 1_750_000_000_000L
        val useCase = ProcessInboundLxmfUseCase(storage, object : WallClock { override fun currentTimeMillis() = nowMs })
        val alice = hexStr(0x11)
        val groupId = hexStr(0xAA)
        val targetReply = hexStr(0x31, 32)
        val targetReact = hexStr(0x32, 32)
        val targetPiggy = hexStr(0x33, 32)

        storage.trustMap[alice] = TrustVerdict.TRUSTED to "Alice"
        storage.groupMap[groupId to alice] = GroupMembershipVerdict.JOINED to true
        storage.groupNames[groupId] = "Team"

        // 1. Direct reply records target as implicitly read
        val replyEv = useCase.execute(inboundMsg(0x11, "re", 0x41, LxmfInteractionCodec.encodeReplyFields(targetReply, "q")))
        assertEquals("re", replyEv?.preview)
        assertEquals(listOf(targetReply), storage.receipts.last())

        // 2. Direct reaction records target as implicitly read
        useCase.execute(inboundMsg(0x11, "", 0x42, LxmfInteractionCodec.encodeReactionFields(targetReact, "👍")))
        assertEquals(listOf(targetReact), storage.receipts.last())

        // 3. Group reply and reaction must NOT record implicit direct read receipts
        val receiptsBeforeGroup = storage.receipts.size
        useCase.execute(
            inboundMsg(
                0x11,
                "grp re",
                0x43,
                LxmfGroupCodec.encodeFields(LxmfGroupCodec.GroupEnvelope(groupId, LxmfGroupCodec.GroupAction.MESSAGE)) +
                    LxmfInteractionCodec.encodeReplyFields(targetReply, "q"),
            ),
        )
        useCase.execute(
            inboundMsg(
                0x11,
                "",
                0x44,
                LxmfGroupCodec.encodeFields(LxmfGroupCodec.GroupEnvelope(groupId, LxmfGroupCodec.GroupAction.MESSAGE)) +
                    LxmfInteractionCodec.encodeReactionFields(targetReact, "❤️"),
            ),
        )
        assertEquals(receiptsBeforeGroup, storage.receipts.size)

        // 4. Piggybacked read receipt on a direct text message records receipt AND delivers text notification
        val piggyEv = useCase.execute(
            inboundMsg(
                0x11,
                "hello",
                0x45,
                LxmfReadReceiptCodec.encodeReadReceiptFields(listOf(targetPiggy), nowMs),
            ),
        )
        assertEquals("hello", piggyEv?.preview)
        assertEquals(listOf(targetPiggy), storage.receipts.last())
    }
}
