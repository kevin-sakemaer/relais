package fr.sakemaer.relais.features.messaging

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.core.time.WallClock
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundMessageToPersist
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundStoragePort
import fr.sakemaer.relais.features.messaging.domain.usecase.ProcessInboundLxmfUseCase
import fr.sakemaer.relais.features.privacy.domain.model.GroupMembershipVerdict
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.features.privacy.domain.model.TrustVerdict
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class InboundMediaReceptionTest {

    private class FakeStorage : InboundStoragePort {
        val contacts = HashMap<String, Pair<TrustVerdict?, String?>>()
        val messages = ArrayList<InboundMessageToPersist>()
        override fun getPrivacySettings() = PrivacySettings()
        override fun getContactTrust(destHash: String) = contacts[destHash.lowercase()] ?: (null to null)
        override fun createPendingRequestContact(destHash: String, displayName: String) {}
        override fun getGroupState(groupIdHex: String, senderDestHash: String) = GroupMembershipVerdict.JOINED to true
        override fun upsertGroupInvite(groupIdHex: String, groupName: String, invitedByHash: String, members: List<LxmfGroupCodec.GroupMemberDescriptor>) {}
        override fun applyGroupMutation(envelope: LxmfGroupCodec.GroupEnvelope, senderDestHash: String) {}
        override fun storeInboundReaction(targetHash: String, conversationId: String, senderHash: String, emoji: String, tsMs: Long) {}
        override fun storeInboundMessage(msg: InboundMessageToPersist) { messages += msg }
        override fun rememberContactPublicKeyIfVerified(destHash: String, publicKeyHex: String) {}
        override fun getGroupDisplayName(groupIdHex: String) = null
    }

    @Test
    fun sidebandByteArrayImageOpusVariantsCodec2AndFileAttachmentsDecodeCorrectly() {
        val peer = RnsIdentity.generate()
        val me = RnsIdentity.generate()
        val peerDest = RnsDestination.destinationHash(peer, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val peerHex = RelaisCryptoPrimitives.toHexLower(peerDest)
        val meDest = RnsDestination.destinationHash(me, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)

        val storage = FakeStorage()
        storage.contacts[peerHex] = TrustVerdict.TRUSTED to "Gazelle"
        val uc = ProcessInboundLxmfUseCase(storage, object : WallClock { override fun currentTimeMillis() = 5000L })

        // 1. FIELD_IMAGE with ByteArray ext ("jpg") -> must normalize extension & image/jpeg MIME
        uc.execute(
            LxmfMessage(
                destinationHash = meDest,
                sourceHash = peerDest,
                timestampSeconds = 1_700_000_001.0,
                title = "",
                content = "",
                fields = mapOf(
                    LxmfConstants.FIELD_IMAGE to listOf("jpg".encodeToByteArray(), byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())),
                ),
            ),
        )
        val imgMsg = storage.messages.last()
        assertEquals("IMAGE", imgMsg.kind)
        assertEquals("jpg", imgMsg.attachment?.extension)
        assertEquals("photo.jpg", imgMsg.attachment?.fileName)
        assertEquals("image/jpeg", imgMsg.attachment?.mimeType)

        // 2. FIELD_AUDIO with Sideband mode 0x16 (AM_OPUS_STANDARD) + OggS magic -> ogg / audio/ogg
        uc.execute(
            LxmfMessage(
                destinationHash = meDest,
                sourceHash = peerDest,
                timestampSeconds = 1_700_000_002.0,
                title = "",
                content = "",
                fields = mapOf(
                    LxmfConstants.FIELD_AUDIO to listOf(0x16, "OggS".encodeToByteArray() + ByteArray(32)),
                ),
            ),
        )
        val opusMsg = storage.messages.last()
        assertEquals("AUDIO", opusMsg.kind)
        assertEquals("ogg", opusMsg.attachment?.extension)
        assertEquals("audio/ogg", opusMsg.attachment?.mimeType)

        // 3. FIELD_AUDIO with Codec2 mode 0x04 -> AUDIO with audio/codec2 (not audio/pcm static)
        uc.execute(
            LxmfMessage(
                destinationHash = meDest,
                sourceHash = peerDest,
                timestampSeconds = 1_700_000_003.0,
                title = "",
                content = "",
                fields = mapOf(
                    LxmfConstants.FIELD_AUDIO to listOf(0x04, ByteArray(48) { 0x12 }),
                ),
            ),
        )
        val c2Msg = storage.messages.last()
        assertEquals("AUDIO", c2Msg.kind)
        assertEquals("c2", c2Msg.attachment?.extension)
        assertEquals("audio/codec2", c2Msg.attachment?.mimeType)

        // 4. FIELD_FILE_ATTACHMENTS containing an image file with ByteArray traversal filename
        val notif = uc.execute(
            LxmfMessage(
                destinationHash = meDest,
                sourceHash = peerDest,
                timestampSeconds = 1_700_000_004.0,
                title = "",
                content = "",
                fields = mapOf(
                    LxmfConstants.FIELD_FILE_ATTACHMENTS to listOf(
                        listOf("../../Downloads/shot.png".encodeToByteArray(), byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)),
                    ),
                ),
            ),
        )
        assertNotNull(notif)
        val fileImgMsg = storage.messages.last()
        assertEquals("IMAGE", fileImgMsg.kind)
        assertEquals("shot.png", fileImgMsg.attachment?.fileName)
        assertEquals("image/png", fileImgMsg.attachment?.mimeType)
    }
}
