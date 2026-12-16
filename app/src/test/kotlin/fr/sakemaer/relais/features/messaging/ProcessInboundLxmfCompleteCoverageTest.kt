package fr.sakemaer.relais.features.messaging

import fr.sakemaer.relais.core.time.WallClock
import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPack
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfContactCardCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfInteractionCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.lxmf.LxmfTelemetryCodec
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundMessageToPersist
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundStoragePort
import fr.sakemaer.relais.features.messaging.domain.usecase.ProcessInboundLxmfUseCase
import fr.sakemaer.relais.features.privacy.domain.model.GroupMembershipVerdict
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.features.privacy.domain.model.TrustVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProcessInboundLxmfCompleteCoverageTest {

    private class StubStorage : InboundStoragePort {
        var privacy = PrivacySettings()
        val trustMap = HashMap<String, Pair<TrustVerdict?, String?>>()
        val groupMap = HashMap<String, Pair<GroupMembershipVerdict?, Boolean>>()
        var groupTitleOverride: String? = null
        val persistedMessages = ArrayList<InboundMessageToPersist>()
        var inviteUpserts = 0
        var groupMutations = 0
        var reactions = 0

        override fun getPrivacySettings() = privacy
        override fun getContactTrust(destHash: String) = trustMap[destHash.lowercase()] ?: (null to null)
        override fun createPendingRequestContact(destHash: String, displayName: String) {
            trustMap[destHash.lowercase()] = TrustVerdict.REQUEST_PENDING to displayName
        }
        override fun getGroupState(groupIdHex: String, senderDestHash: String) =
            groupMap[groupIdHex.lowercase()] ?: (null to false)
        override fun upsertGroupInvite(
            groupIdHex: String,
            groupName: String,
            invitedByHash: String,
            members: List<LxmfGroupCodec.GroupMemberDescriptor>,
        ) {
            inviteUpserts++
        }
        override fun applyGroupMutation(envelope: LxmfGroupCodec.GroupEnvelope, senderDestHash: String) {
            groupMutations++
        }
        override fun storeInboundReaction(targetHash: String, conversationId: String, senderHash: String, emoji: String, tsMs: Long) {
            reactions++
        }
        override fun storeInboundMessage(msg: InboundMessageToPersist) { persistedMessages += msg }
        override fun rememberContactPublicKeyIfVerified(destHash: String, publicKeyHex: String) {}
        override fun getGroupDisplayName(groupIdHex: String) = groupTitleOverride
    }

    private val src = ByteArray(16) { 0x11 }
    private val dst = ByteArray(16) { 0x22 }
    private val srcHex = "11".repeat(16)
    private val groupId = "ab".repeat(16)
    private val clock = object : WallClock { override fun currentTimeMillis() = 1_700_000_000_000L }

    @Test
    fun groupMessagesInvitesMutationsAndDropsCoverAllBranches() {
        val storage = StubStorage()
        val uc = ProcessInboundLxmfUseCase(storage, clock)

        // Default no-op methods on InboundStoragePort
        val minimalPort = object : InboundStoragePort {
            override fun getPrivacySettings() = PrivacySettings()
            override fun getContactTrust(destHash: String) = null to null
            override fun createPendingRequestContact(destHash: String, displayName: String) {}
            override fun getGroupState(groupIdHex: String, senderDestHash: String) = null to false
            override fun upsertGroupInvite(
                groupIdHex: String,
                groupName: String,
                invitedByHash: String,
                members: List<LxmfGroupCodec.GroupMemberDescriptor>,
            ) {}
            override fun applyGroupMutation(envelope: LxmfGroupCodec.GroupEnvelope, senderDestHash: String) {}
            override fun storeInboundReaction(targetHash: String, conversationId: String, senderHash: String, emoji: String, tsMs: Long) {}
            override fun storeInboundMessage(msg: InboundMessageToPersist) {}
            override fun rememberContactPublicKeyIfVerified(destHash: String, publicKeyHex: String) {}
            override fun getGroupDisplayName(groupIdHex: String) = null
        }
        minimalPort.storeInboundTelemetrySample(
            fr.sakemaer.relais.features.messaging.domain.usecase.InboundTelemetrySample("s", "h", "{}", 1L),
        )
        minimalPort.markPeerSupportsReadReceipts("h")
        minimalPort.recordInboundReadReceipt("h", listOf("m1"), 1L)
        minimalPort.removeInboundReaction("m1", "c", "h", "👍")

        // 1. Dropped group invite from untrusted peer
        val inviteFields = LxmfGroupCodec.encodeFields(
            LxmfGroupCodec.GroupEnvelope(
                groupIdHex = groupId,
                action = LxmfGroupCodec.GroupAction.INVITE,
                groupName = "",
                members = listOf(LxmfGroupCodec.GroupMemberDescriptor(srcHex, "MemberAlice")),
            ),
        )
        assertNull(uc.execute(LxmfMessage(dst, src, 1000.0, "", "", inviteFields)))

        // 2. Trusted invite with blank group name -> uses member name & "Group" fallback
        storage.trustMap[srcHex] = TrustVerdict.TRUSTED to null
        val inviteEv = uc.execute(LxmfMessage(dst, src, 1000.0, "", "", inviteFields))
        assertNotNull(inviteEv)
        assertEquals("Group", inviteEv!!.title)
        assertEquals("MemberAlice", inviteEv.preview)
        assertEquals(1, storage.inviteUpserts)

        // 3. Trusted invite with non-blank group name and no matching member name
        val namedInvite = LxmfGroupCodec.encodeFields(
            LxmfGroupCodec.GroupEnvelope(groupId, LxmfGroupCodec.GroupAction.INVITE, groupName = "Hiking"),
        )
        val namedEv = uc.execute(LxmfMessage(dst, src, 1000.0, "", "", namedInvite))
        assertEquals("Hiking", namedEv!!.title)
        assertEquals(srcHex.take(8), namedEv.preview)

        // 4. Joined group mutation (RENAME) with blank text returns null, with text returns event
        storage.trustMap[srcHex] = TrustVerdict.TRUSTED to "Alice"
        storage.groupMap[groupId] = GroupMembershipVerdict.JOINED to true
        val renameEnv = LxmfGroupCodec.encodeFields(
            LxmfGroupCodec.GroupEnvelope(groupId, LxmfGroupCodec.GroupAction.RENAME, groupName = "NewName"),
        )
        assertNull(uc.execute(LxmfMessage(dst, src, 1000.0, "", "", renameEnv)))
        val renameWithText = uc.execute(LxmfMessage(dst, src, 1000.0, "", "Renamed!", renameEnv))
        assertEquals("NewName · Alice", renameWithText!!.title)
        assertEquals(2, storage.groupMutations)

        // 5. Group MESSAGE with groupTitleOverride & blank groupName fallback
        storage.groupTitleOverride = "MyGroup"
        val msgEnv = LxmfGroupCodec.encodeFields(LxmfGroupCodec.GroupEnvelope(groupId, LxmfGroupCodec.GroupAction.MESSAGE))
        val msgEv = uc.execute(LxmfMessage(dst, src, 1000.0, "", "Hello group", msgEnv))
        assertEquals("MyGroup · Alice", msgEv!!.title)

        storage.groupTitleOverride = null
        val fallbackEv = uc.execute(LxmfMessage(dst, src, 1000.0, "", "Hi", msgEnv))
        assertEquals("Group · Alice", fallbackEv!!.title)
    }

    @Test
    fun maskedPureReactionAndAudioAndFileAttachmentsCoverAllBranches() {
        val storage = StubStorage()
        val uc = ProcessInboundLxmfUseCase(storage, clock)

        // Pure reaction (blank or emoji fallback), contact card, and location pin from unknown sender -> dropped silently even when allowUnknownMessages=true
        storage.privacy = PrivacySettings(allowUnknownMessages = true)
        val reactFields = LxmfInteractionCodec.encodeReactionFields("aa".repeat(32), "👍")
        assertNull(uc.execute(LxmfMessage(dst, src, 1000.0, "", "", reactFields)))
        assertNull(uc.execute(LxmfMessage(dst, src, 1001.0, "", "👍", reactFields)))
        val cardFields = LxmfContactCardCodec.encodeFields(
            LxmfContactCardCodec.ContactCardPayload(destHashHex = "cc".repeat(16), displayName = "Carol"),
        )
        assertNull(uc.execute(LxmfMessage(dst, src, 1002.0, "", "Contact", cardFields)))
        val pinFields = mapOf<Int, Any?>(LxmfConstants.FIELD_LOCATION_PIN to true)
        assertNull(uc.execute(LxmfMessage(dst, src, 1003.0, "", "Location", pinFields)))
        val replyFields = LxmfInteractionCodec.encodeReplyFields("bb".repeat(32), "Quote")
        assertNotNull(uc.execute(LxmfMessage(dst, src, 1004.0, "", "Reply text", replyFields)))
        assertEquals("TEXT", storage.persistedMessages.last().kind)
        assertEquals("bb".repeat(32), storage.persistedMessages.last().replyToHash)
        assertEquals("Quote", storage.persistedMessages.last().replyQuote)
        assertEquals(0, storage.reactions)

        // Trusted peer for all attachment sniff tests
        storage.trustMap[srcHex] = TrustVerdict.TRUSTED to "Bob"

        // Audio attachments via FIELD_AUDIO: [mode, bytes]
        val customPayloads = listOf(
            LxmfAttachmentsCodec.AUDIO_MODE_OPUS to byteArrayOf(1, 2, 3),
            LxmfAttachmentsCodec.AUDIO_MODE_CUSTOM to ("RIFF\u0000\u0000\u0000\u0000WAVEfmt ".toByteArray(Charsets.ISO_8859_1)),
            LxmfAttachmentsCodec.AUDIO_MODE_CUSTOM to ("ID3\u0003\u0000".toByteArray(Charsets.ISO_8859_1)),
            LxmfAttachmentsCodec.AUDIO_MODE_CUSTOM to byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x00, 0x00),
            LxmfAttachmentsCodec.AUDIO_MODE_CUSTOM to byteArrayOf(0, 0, 0, 0, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte()),
            LxmfAttachmentsCodec.AUDIO_MODE_CUSTOM to ("fLaC\u0000\u0000".toByteArray(Charsets.ISO_8859_1)),
            LxmfAttachmentsCodec.AUDIO_MODE_CUSTOM to byteArrayOf(0x01, 0x02, 0x03),
            LxmfAttachmentsCodec.AUDIO_MODE_PCM_FALLBACK to byteArrayOf(0x00, 0x01),
        )
        val expectedExts = listOf("ogg", "wav", "mp3", "mp3", "m4a", "flac", "bin", "pcm")
        customPayloads.forEachIndexed { idx, (mode, bytes) ->
            val fields = mapOf<Int, Any>(LxmfConstants.FIELD_AUDIO to listOf(mode, bytes))
            val ev = uc.execute(LxmfMessage(dst, src, 1000.0, "", "", fields))
            assertNotNull(ev)
            assertEquals("AUDIO", storage.persistedMessages.last().kind)
            assertEquals(expectedExts[idx], storage.persistedMessages.last().attachment?.extension)
        }

        // File attachments classified as AUDIO and FILE via FIELD_FILE_ATTACHMENTS
        val audioFileFields = mapOf<Int, Any>(
            LxmfConstants.FIELD_FILE_ATTACHMENTS to listOf(listOf("track.mp3", byteArrayOf(1, 2, 3))),
        )
        uc.execute(LxmfMessage(dst, src, 1000.0, "", "", audioFileFields))
        assertEquals("AUDIO", storage.persistedMessages.last().kind)

        val genericFileFields = mapOf<Int, Any>(
            LxmfConstants.FIELD_FILE_ATTACHMENTS to listOf(listOf("notes.pdf", byteArrayOf(4, 5, 6))),
        )
        uc.execute(LxmfMessage(dst, src, 1000.0, "", "", genericFileFields))
        assertEquals("FILE", storage.persistedMessages.last().kind)

        val apkFileFields = mapOf<Int, Any>(
            LxmfConstants.FIELD_FILE_ATTACHMENTS to listOf(listOf("Relais-0.2.4.apk", byteArrayOf(0x50, 0x4B, 0x03, 0x04))),
        )
        uc.execute(LxmfMessage(dst, src, 1000.0, "", "", apkFileFields))
        assertEquals("FILE", storage.persistedMessages.last().kind)
        assertEquals("application/vnd.android.package-archive", storage.persistedMessages.last().attachment?.mimeType)
    }
}
