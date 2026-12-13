package fr.sakemaer.relais.features.messaging

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.core.time.WallClock
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.lxmf.LxmfReadReceiptCodec
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundMessageToPersist
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundStoragePort
import fr.sakemaer.relais.features.messaging.domain.usecase.ProcessInboundLxmfUseCase
import fr.sakemaer.relais.features.messaging.presentation.OutgoingReadDisplay
import fr.sakemaer.relais.features.messaging.presentation.resolveOutgoingReadDisplay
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
import java.io.File

class ReadReceiptAndDeleteConfirmTest {

    private class FakeReceiptStorage(
        var settings: PrivacySettings = PrivacySettings(),
    ) : InboundStoragePort {
        val contacts = HashMap<String, Pair<TrustVerdict?, String?>>()
        val readCapablePeers = HashSet<String>()
        val recordedReceipts = ArrayList<Triple<String, List<String>, Long>>()
        val persistedMessages = ArrayList<InboundMessageToPersist>()
        val createdRequests = ArrayList<String>()

        override fun getPrivacySettings() = settings
        override fun getContactTrust(destHash: String) = contacts[destHash.lowercase()] ?: (null to null)
        override fun createPendingRequestContact(destHash: String, displayName: String) {
            createdRequests += destHash.lowercase()
            contacts[destHash.lowercase()] = TrustVerdict.REQUEST_PENDING to displayName
        }
        override fun getGroupState(groupIdHex: String, senderDestHash: String) = GroupMembershipVerdict.JOINED to true
        override fun upsertGroupInvite(groupIdHex: String, groupName: String, invitedByHash: String, members: List<LxmfGroupCodec.GroupMemberDescriptor>) {}
        override fun applyGroupMutation(envelope: LxmfGroupCodec.GroupEnvelope, senderDestHash: String) {}
        override fun storeInboundReaction(targetHash: String, conversationId: String, senderHash: String, emoji: String, tsMs: Long) {}
        override fun storeInboundMessage(msg: InboundMessageToPersist) { persistedMessages += msg }
        override fun rememberContactPublicKeyIfVerified(destHash: String, publicKeyHex: String) {}
        override fun getGroupDisplayName(groupIdHex: String) = null

        override fun markPeerSupportsReadReceipts(destHash: String) {
            readCapablePeers += destHash.lowercase()
        }

        override fun recordInboundReadReceipt(senderDestHash: String, targetMessageHashes: List<String>, readAtMs: Long) {
            recordedReceipts += Triple(senderDestHash.lowercase(), targetMessageHashes, readAtMs)
        }
    }

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile &&
                File(dir, "app/build.gradle.kts").isFile
            ) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Unable to locate repo root")
    }

    private fun destBytes(id: RnsIdentity) =
        RnsDestination.destinationHash(id, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)

    @Test
    fun deleteConfirmAndCapabilityGatedReadReceiptsAreImplemented() {
        val repoRoot = findRepoRoot()
        val mainSrc = File(repoRoot, "app/src/main/kotlin/fr/sakemaer/relais")

        val convSrc = File(mainSrc, "features/messaging/presentation/ConversationScreen.kt").readText()
        val infoSrc = File(mainSrc, "features/messaging/presentation/MessageInfoDialog.kt").readText()
        val schemaSrc = File(mainSrc, "data/db/RelaisDatabaseSchema.kt").readText()
        val gwSrc = File(mainSrc, "service/RelaisOutboundGateway.kt").readText()

        assertTrue("ConversationScreen must track pendingDeleteMsg", convSrc.contains("pendingDeleteMsg"))
        assertTrue("ConversationScreen must display msg_delete_confirm_title dialog", convSrc.contains("msg_delete_confirm_title"))
        assertFalse("MessageInfoDialog must not render msg_info_read_unsupported", infoSrc.contains("msg_info_read_unsupported"))
        assertTrue("MessageInfoDialog must use resolveOutgoingReadDisplay(", infoSrc.contains("resolveOutgoingReadDisplay("))
        val dbVer = Regex("""const\s+val\s+DB_VERSION\s*=\s*(\d+)""").find(schemaSrc)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        assertTrue("RelaisDatabaseSchema DB_VERSION must be >= 3 for read receipts", dbVer >= 3)
        assertTrue("RelaisDatabaseSchema must include peer_read_at_ms", schemaSrc.contains("peer_read_at_ms"))
        assertTrue("RelaisDatabaseSchema must include supports_read_receipts", schemaSrc.contains("supports_read_receipts"))
        assertTrue("RelaisDatabaseSchema must include message_wire_hashes", schemaSrc.contains("message_wire_hashes"))
        assertTrue("RelaisOutboundGateway.sendReadReceipt must guard on supportsReadReceipts", gwSrc.contains("fun sendReadReceipt(") && gwSrc.contains("supportsReadReceipts"))
    }

    @Test
    fun resolveOutgoingReadDisplayHidesRowForUnsupportedApps() {
        assertEquals(
            OutgoingReadDisplay.HIDDEN,
            resolveOutgoingReadDisplay(peerSupportsReadReceipts = false, peerReadAtMs = 0L),
        )
        assertEquals(
            OutgoingReadDisplay.UNREAD,
            resolveOutgoingReadDisplay(peerSupportsReadReceipts = true, peerReadAtMs = 0L),
        )
        assertEquals(
            OutgoingReadDisplay.TIMESTAMP,
            resolveOutgoingReadDisplay(peerSupportsReadReceipts = true, peerReadAtMs = 1_733_000_000_000L),
        )
        assertEquals(
            OutgoingReadDisplay.TIMESTAMP,
            resolveOutgoingReadDisplay(peerSupportsReadReceipts = false, peerReadAtMs = 1_733_000_000_000L),
        )
    }

    @Test
    fun inboundProcessorDetectsCapabilitiesAndHandlesSilentReadReceipts() {
        val me = RnsIdentity.generate()
        val relaisPeer = RnsIdentity.generate()
        val sidebandPeer = RnsIdentity.generate()
        val stranger = RnsIdentity.generate()

        val meDest = destBytes(me)
        val relaisDest = destBytes(relaisPeer)
        val relaisHex = RelaisCryptoPrimitives.toHexLower(relaisDest)
        val sidebandDest = destBytes(sidebandPeer)
        val sidebandHex = RelaisCryptoPrimitives.toHexLower(sidebandDest)

        val storage = FakeReceiptStorage(PrivacySettings(allowUnknownMessages = true)).apply {
            contacts[relaisHex] = TrustVerdict.TRUSTED to "RelaisPeer"
            contacts[sidebandHex] = TrustVerdict.TRUSTED to "SidebandPeer"
        }
        val clock = object : WallClock {
            override fun currentTimeMillis(): Long = 1_733_500_000_000L
        }
        val useCase = ProcessInboundLxmfUseCase(storage, clock)

        // 1. Plain message from non-Relais peer -> does NOT mark supportsReadReceipts
        val sidebandNotif = useCase.execute(
            LxmfMessage(
                destinationHash = meDest,
                sourceHash = sidebandDest,
                timestampSeconds = 1_733_500_000.0,
                title = "",
                content = "Salut depuis Sideband",
                fields = emptyMap(),
            ),
        )
        assertNotNull(sidebandNotif)
        assertFalse(sidebandHex in storage.readCapablePeers)

        // 2. Message from Relais peer carrying FIELD_CLIENT_CAPABILITIES -> marks supportsReadReceipts
        val relaisNotif = useCase.execute(
            LxmfMessage(
                destinationHash = meDest,
                sourceHash = relaisDest,
                timestampSeconds = 1_733_500_001.0,
                title = "",
                content = "Salut depuis Relais",
                fields = LxmfReadReceiptCodec.encodeCapabilityFields(),
            ),
        )
        assertNotNull(relaisNotif)
        assertTrue(relaisHex in storage.readCapablePeers)

        // 3. Pure read receipt from trusted peer -> silent (null notif, 0 new chat bubbles) and records receipt
        val targetHash = "ef".repeat(32)
        val receiptTs = 1_733_500_010_000L
        val beforeMsgCount = storage.persistedMessages.size
        val receiptNotif = useCase.execute(
            LxmfMessage(
                destinationHash = meDest,
                sourceHash = relaisDest,
                timestampSeconds = 1_733_500_010.0,
                title = "",
                content = "",
                fields = LxmfReadReceiptCodec.encodeReadReceiptFields(listOf(targetHash), receiptTs),
            ),
        )
        assertNull(receiptNotif)
        assertEquals(beforeMsgCount, storage.persistedMessages.size)
        assertEquals(1, storage.recordedReceipts.size)
        assertEquals(Triple(relaisHex, listOf(targetHash), receiptTs), storage.recordedReceipts.first())

        // 4. Unsolicited pure read receipt from unknown sender -> silently ignored (no contact request spam)
        val strangerReceiptNotif = useCase.execute(
            LxmfMessage(
                destinationHash = meDest,
                sourceHash = destBytes(stranger),
                timestampSeconds = 1_733_500_020.0,
                title = "",
                content = "",
                fields = LxmfReadReceiptCodec.encodeReadReceiptFields(listOf(targetHash), receiptTs),
            ),
        )
        assertNull(strangerReceiptNotif)
        assertTrue(storage.createdRequests.isEmpty())
        assertEquals(1, storage.recordedReceipts.size)
    }
}
