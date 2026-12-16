package fr.sakemaer.relais.features.messaging

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.core.time.WallClock
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfContactCardCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfInteractionCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.lxmf.LxmfTelemetryCodec
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundMessageToPersist
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundStoragePort
import fr.sakemaer.relais.features.messaging.domain.usecase.OutboundDeliveryPolicy
import fr.sakemaer.relais.features.messaging.domain.usecase.ProcessInboundLxmfUseCase
import fr.sakemaer.relais.features.privacy.domain.model.GroupMembershipVerdict
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.features.privacy.domain.model.TrustVerdict
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessagingDomainTest {

    private class FakeInboundStorage(
        var settings: PrivacySettings = PrivacySettings(),
    ) : InboundStoragePort {
        val contacts = HashMap<String, Pair<TrustVerdict?, String?>>()
        val persistedMessages = ArrayList<InboundMessageToPersist>()
        val reactions = ArrayList<String>()
        val pendingCreated = ArrayList<String>()
        val learnedKeys = HashMap<String, String>()

        override fun getPrivacySettings() = settings
        override fun getContactTrust(destHash: String) = contacts[destHash.lowercase()] ?: (null to null)
        override fun createPendingRequestContact(destHash: String, displayName: String) {
            pendingCreated += destHash
            contacts[destHash.lowercase()] = TrustVerdict.REQUEST_PENDING to displayName
        }
        override fun getGroupState(groupIdHex: String, senderDestHash: String) =
            GroupMembershipVerdict.JOINED to true
        override fun upsertGroupInvite(groupIdHex: String, groupName: String, invitedByHash: String, members: List<LxmfGroupCodec.GroupMemberDescriptor>) {}
        override fun applyGroupMutation(envelope: LxmfGroupCodec.GroupEnvelope, senderDestHash: String) {}
        override fun storeInboundReaction(targetHash: String, conversationId: String, senderHash: String, emoji: String, tsMs: Long) {
            reactions += "$targetHash:$emoji"
        }
        override fun storeInboundMessage(msg: InboundMessageToPersist) {
            persistedMessages += msg
        }
        override fun rememberContactPublicKeyIfVerified(destHash: String, publicKeyHex: String) {
            learnedKeys[destHash.lowercase()] = publicKeyHex
        }
        override fun getGroupDisplayName(groupIdHex: String) = "Famille"
    }

    private fun destBytes(id: RnsIdentity) =
        RnsDestination.destinationHash(id, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)

    @Test
    fun unknownSenderIsDroppedWhenOffAndMasksMediaWhenOn() {
        val alice = RnsIdentity.generate()
        val me = RnsIdentity.generate()
        val aliceDest = destBytes(alice)
        val meDest = destBytes(me)
        val msg = LxmfMessage(
            destinationHash = meDest,
            sourceHash = aliceDest,
            timestampSeconds = 1_700_000_000.0,
            title = "",
            content = "Bonjour",
            fields = LxmfAttachmentsCodec.encodeFields(image = LxmfAttachmentsCodec.ImageAttachment("jpg", ByteArray(64) { 1 })),
        )

        val storageOff = FakeInboundStorage(PrivacySettings(allowUnknownMessages = false))
        val ucOff = ProcessInboundLxmfUseCase(storageOff, object : WallClock { override fun currentTimeMillis() = 1000L })
        assertNull(ucOff.execute(msg)) // Quiet in Message Requests (no push notification)
        assertEquals(1, storageOff.persistedMessages.size)
        assertEquals("TEXT", storageOff.persistedMessages.first().kind)
        assertEquals("Bonjour", storageOff.persistedMessages.first().body)
        assertNull(storageOff.persistedMessages.first().attachment)
        assertEquals(listOf(RelaisCryptoPrimitives.toHexLower(aliceDest)), storageOff.pendingCreated)

        val storageOn = FakeInboundStorage(PrivacySettings(allowUnknownMessages = true))
        val ucOn = ProcessInboundLxmfUseCase(storageOn, object : WallClock { override fun currentTimeMillis() = 1000L })
        val notif = ucOn.execute(msg)
        assertNotNull(notif) // Arrives normally in main inbox with text only
        assertEquals(1, storageOn.persistedMessages.size)
        assertEquals("TEXT", storageOn.persistedMessages.first().kind)
        assertTrue(storageOn.persistedMessages.first().maskMediaForRequest)
        assertNull(storageOn.persistedMessages.first().attachment)
    }

    @Test
    fun trustedSenderVideoReactionContactCardAndLocationAreDecodedProperly() {
        val bob = RnsIdentity.generate()
        val me = RnsIdentity.generate()
        val charlie = RnsIdentity.generate()
        val bobDest = destBytes(bob)
        val bobHex = RelaisCryptoPrimitives.toHexLower(bobDest)
        val charlieHex = RelaisCryptoPrimitives.toHexLower(destBytes(charlie))
        val charliePk = RelaisCryptoPrimitives.toHexLower(charlie.publicKey)

        val storage = FakeInboundStorage()
        storage.contacts[bobHex] = TrustVerdict.TRUSTED to "Bob"
        val uc = ProcessInboundLxmfUseCase(storage, object : WallClock { override fun currentTimeMillis() = 2000L })

        // Video file
        val vidNotif = uc.execute(
            LxmfMessage(
                destinationHash = destBytes(me),
                sourceHash = bobDest,
                timestampSeconds = 1_700_000_100.0,
                title = "",
                content = "",
                fields = LxmfAttachmentsCodec.encodeFields(
                    files = listOf(LxmfAttachmentsCodec.FileAttachment("clip.mp4", ByteArray(100) { 2 })),
                ),
            ),
        )
        assertNotNull(vidNotif)
        assertEquals("VIDEO", storage.persistedMessages.last().kind)
        assertEquals("VIDEO", storage.persistedMessages.last().attachment?.kind)

        // Pure reaction
        val targetHash = "a".repeat(64)
        val rxnNotif = uc.execute(
            LxmfMessage(
                destinationHash = destBytes(me),
                sourceHash = bobDest,
                timestampSeconds = 1_700_000_101.0,
                title = "",
                content = "",
                fields = LxmfInteractionCodec.encodeReactionFields(targetHash, "❤️"),
            ),
        )
        assertNotNull(rxnNotif)
        assertEquals(listOf("$targetHash:❤️"), storage.reactions)

        // Contact card
        val card = LxmfContactCardCodec.ContactCardPayload(charlieHex, "Charlie", charliePk, "Salut")
        uc.execute(
            LxmfMessage(
                destinationHash = destBytes(me),
                sourceHash = bobDest,
                timestampSeconds = 1_700_000_102.0,
                title = "",
                content = "",
                fields = LxmfContactCardCodec.encodeFields(card),
            ),
        )
        assertEquals("CONTACT_CARD", storage.persistedMessages.last().kind)
        assertEquals(charliePk, storage.learnedKeys[charlieHex])

        // Telemetry location
        val telBytes = LxmfTelemetryCodec.encodeTelemetryField(
            LxmfTelemetryCodec.LocationTelemetry(48.8566, 2.3522, 35.0, 0.0, 0.0, 12.0, 1_700_000_200L),
        )
        uc.execute(
            LxmfMessage(
                destinationHash = destBytes(me),
                sourceHash = bobDest,
                timestampSeconds = 1_700_000_200.0,
                title = "",
                content = "LIVE",
                fields = mapOf(LxmfConstants.FIELD_TELEMETRY to telBytes),
            ),
        )
        assertEquals("LOCATION", storage.persistedMessages.last().kind)
        assertTrue(storage.persistedMessages.last().metadataJson.contains("48.8566"))
    }

    @Test
    fun outboundDeliveryPolicyDefersOversizedMediaToOnlineQueue() {
        val smallPlan = OutboundDeliveryPolicy.choosePlan(estimatedPayloadBytes = 100_000, propagationLimitKb = 512)
        assertEquals(OutboundDeliveryPolicy.Plan.DIRECT_OR_PROPAGATED, smallPlan)

        val largePlan = OutboundDeliveryPolicy.choosePlan(estimatedPayloadBytes = 4_000_000, propagationLimitKb = 512)
        assertEquals(OutboundDeliveryPolicy.Plan.DIRECT_ONLY_OR_QUEUE_FOR_ONLINE, largePlan)

        assertTrue(OutboundDeliveryPolicy.shouldQueueAfterSendResult(LxmfRouter.DeliveryOutcome.FAILED_NO_PATH, largePlan))
        assertFalse(OutboundDeliveryPolicy.shouldQueueAfterSendResult(LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT, largePlan))
    }
}
