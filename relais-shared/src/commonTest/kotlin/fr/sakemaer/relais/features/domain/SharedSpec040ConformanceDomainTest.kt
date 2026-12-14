package fr.sakemaer.relais.features.domain

import fr.sakemaer.relais.core.time.WallClock
import fr.sakemaer.relais.features.messaging.domain.model.TypingKind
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
import fr.sakemaer.relais.reticulum.lxmf.LxmfTypingCodec
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.shared.core.SharedLicenseType
import fr.sakemaer.relais.shared.core.SharedOpenSourceNotices
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SharedSpec040ConformanceDomainTest {

    private class MinimalPort : InboundStoragePort {
        val trustMap = HashMap<String, Pair<TrustVerdict?, String?>>()
        val typings = ArrayList<TypingKind?>()
        val messages = ArrayList<InboundMessageToPersist>()

        override fun getPrivacySettings() = PrivacySettings()
        override fun getContactTrust(destHash: String) = trustMap[destHash] ?: (null to null)
        override fun createPendingRequestContact(destHash: String, displayName: String) = Unit
        override fun getGroupState(groupIdHex: String, senderDestHash: String): Pair<GroupMembershipVerdict?, Boolean> = null to false
        override fun upsertGroupInvite(groupIdHex: String, groupName: String, invitedByHash: String, members: List<LxmfGroupCodec.GroupMemberDescriptor>) = Unit
        override fun applyGroupMutation(envelope: LxmfGroupCodec.GroupEnvelope, senderDestHash: String) = Unit
        override fun storeInboundReaction(targetHash: String, conversationId: String, senderHash: String, emoji: String, tsMs: Long) = Unit
        override fun storeInboundMessage(msg: InboundMessageToPersist) { messages += msg }
        override fun rememberContactPublicKeyIfVerified(destHash: String, publicKeyHex: String) = Unit
        override fun getGroupDisplayName(groupIdHex: String): String? = null
        override fun recordInboundTyping(conversationId: String, senderDestHash: String, kind: TypingKind?, ttlMs: Long) {
            typings += kind
        }
    }

    @Test
    fun malformedReadReceiptValueDoesNotSuppressPureTypingSignal() {
        val sender = RnsIdentity.generate()
        val dest = ByteArray(16) { 0x11 }
        val srcHash = RnsDestination.destinationHash(sender, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val storage = MinimalPort().apply {
            trustMap[srcHash.joinToString("") { "%02x".format(it) }] = TrustVerdict.TRUSTED to "Peer"
        }
        val clock = object : WallClock {
            override fun currentTimeMillis(): Long = 1_750_000_000_000L
        }
        val uc = ProcessInboundLxmfUseCase(storage, clock)

        val fields = LinkedHashMap<Int, Any?>(LxmfTypingCodec.encodeTypingFields(LxmfTypingCodec.TypingActivity.TEXT))
        // Corrupt/non-decodable FIELD_READ_RECEIPT should not prevent treating this empty payload as pure typing
        fields[LxmfConstants.FIELD_READ_RECEIPT] = "corrupt"

        val evt = uc.execute(
            LxmfMessage(
                destinationHash = dest,
                sourceHash = srcHash,
                timestampSeconds = 1_750_000_000.0,
                title = "",
                content = "",
                fields = fields,
                messageHash = ByteArray(32) { 0x22 },
            ),
        )
        assertNull(evt)
        assertEquals(listOf<TypingKind?>(TypingKind.TEXT), storage.typings)
        assertTrue(storage.messages.isEmpty())
    }

    @Test
    fun openSourceNoticesDistinguishReticulumLicenseAndLxstCcByNcNd() {
        for (lt in SharedLicenseType.entries) {
            assertTrue(lt.spdxLabel.isNotBlank())
            assertTrue(lt.noticeSummary.isNotBlank())
        }
        val rnsEntry = SharedOpenSourceNotices.coreLibraries.first { it.name.contains("Reticulum Network Stack") }
        assertEquals(SharedLicenseType.RETICULUM_MIT, rnsEntry.license)
        assertEquals("Reticulum License", rnsEntry.license.spdxLabel)
        assertTrue(rnsEntry.version.contains("1.6.2"))
        assertTrue(rnsEntry.version.contains("1.3.2"))

        val lxstEntry = SharedOpenSourceNotices.coreLibraries.first { it.name.contains("LXST") }
        assertEquals(SharedLicenseType.CC_BY_NC_ND_4, lxstEntry.license)
        assertTrue(lxstEntry.version.contains("0.6.2"))
    }
}
