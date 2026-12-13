package fr.sakemaer.relais.features.messaging

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.core.time.WallClock
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.features.contacts.domain.model.ContactTrustLevel
import fr.sakemaer.relais.features.messaging.domain.TypingIndicatorPolicy
import fr.sakemaer.relais.features.messaging.domain.model.GroupTypingCandidate
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo
import fr.sakemaer.relais.features.messaging.domain.model.PeerTransportKind
import fr.sakemaer.relais.features.messaging.domain.model.PeerTypingState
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
import fr.sakemaer.relais.service.RelaisTypingStateStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TypingIndicatorTest {

    private class FakeTypingStorage(
        var privacy: PrivacySettings = PrivacySettings(),
    ) : InboundStoragePort {
        val contacts = HashMap<String, Pair<TrustVerdict?, String?>>()
        val capabilityMasks = HashMap<String, Int>()
        val readPeers = HashSet<String>()
        val persistedMessages = ArrayList<InboundMessageToPersist>()
        val typingEvents = ArrayList<Triple<String, String, TypingKind?>>()
        val clearedEvents = ArrayList<Pair<String, String>>()
        val createdRequests = ArrayList<String>()

        override fun getPrivacySettings() = privacy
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
        override fun getGroupDisplayName(groupIdHex: String) = "Family"
        override fun markPeerSupportsReadReceipts(destHash: String) { readPeers += destHash.lowercase() }
        override fun markPeerCapabilities(destHash: String, mask: Int) {
            super.markPeerCapabilities(destHash, mask)
            val key = destHash.lowercase()
            capabilityMasks[key] = (capabilityMasks[key] ?: 0) or mask
        }
        override fun recordInboundTyping(conversationId: String, senderDestHash: String, kind: TypingKind?, ttlMs: Long) {
            super.recordInboundTyping(conversationId, senderDestHash, kind, ttlMs)
            typingEvents += Triple(conversationId.lowercase(), senderDestHash.lowercase(), kind)
        }
        override fun clearInboundTyping(conversationId: String, senderDestHash: String) {
            super.clearInboundTyping(conversationId, senderDestHash)
            clearedEvents += conversationId.lowercase() to senderDestHash.lowercase()
        }
    }

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "app/build.gradle.kts").isFile) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Unable to locate repo root")
    }

    private fun destBytes(id: RnsIdentity) =
        RnsDestination.destinationHash(id, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)

    @Test
    fun typingIndicatorPolicyCoversTransportFilteringGroupCapThrottleAndSummaries() {
        val local = PeerRouteInfo(PeerTransportKind.LOCAL, 1)
        val internet = PeerRouteInfo(PeerTransportKind.INTERNET, 2)
        val lora = PeerRouteInfo(PeerTransportKind.LORA, 1)
        val ble = PeerRouteInfo(PeerTransportKind.BLE, 1)
        val other = PeerRouteInfo(PeerTransportKind.OTHER, 1)

        assertTrue(TypingIndicatorPolicy.isTransportEligible(local))
        assertTrue(TypingIndicatorPolicy.isTransportEligible(internet))
        assertFalse(TypingIndicatorPolicy.isTransportEligible(lora))
        assertFalse(TypingIndicatorPolicy.isTransportEligible(ble))
        assertFalse(TypingIndicatorPolicy.isTransportEligible(other))
        assertFalse(TypingIndicatorPolicy.isTransportEligible(null))

        assertTrue(TypingIndicatorPolicy.canSendToDirectPeer(true, false, true, local))
        assertFalse(TypingIndicatorPolicy.canSendToDirectPeer(false, false, true, local))
        assertFalse(TypingIndicatorPolicy.canSendToDirectPeer(true, true, true, local))
        assertFalse(TypingIndicatorPolicy.canSendToDirectPeer(true, false, false, local))
        assertFalse(TypingIndicatorPolicy.canSendToDirectPeer(true, false, true, lora))

        val candidates = listOf(
            GroupTypingCandidate(" AA ".repeat(1).trim(), supportsTyping = true, route = internet).copy(destHash = "aa".repeat(16)),
            GroupTypingCandidate("aa".repeat(16), supportsTyping = true, route = local),
            GroupTypingCandidate("bb".repeat(16), supportsTyping = true, route = lora),
            GroupTypingCandidate("cc".repeat(16), supportsTyping = false, route = local),
            GroupTypingCandidate("dd".repeat(16), supportsTyping = true, route = local),
        )
        assertEquals(
            listOf("aa".repeat(16), "dd".repeat(16)),
            TypingIndicatorPolicy.filterEligibleGroupTargets(true, 4, candidates),
        )
        assertTrue(TypingIndicatorPolicy.filterEligibleGroupTargets(false, 4, candidates).isEmpty())
        assertTrue(TypingIndicatorPolicy.filterEligibleGroupTargets(true, 0, candidates).isEmpty())
        assertTrue(
            TypingIndicatorPolicy.filterEligibleGroupTargets(
                true,
                TypingIndicatorPolicy.MAX_GROUP_MEMBERS_FOR_TYPING + 1,
                candidates,
            ).isEmpty(),
        )

        // Throttle rules
        assertFalse(TypingIndicatorPolicy.shouldTransmitActivity(null, null, 0L, 1_000L))
        assertTrue(TypingIndicatorPolicy.shouldTransmitActivity(null, TypingKind.TEXT, 1_000L, 1_200L))
        assertTrue(TypingIndicatorPolicy.shouldTransmitActivity(TypingKind.TEXT, null, 0L, 1_000L))
        assertFalse(TypingIndicatorPolicy.shouldTransmitActivity(TypingKind.TEXT, TypingKind.TEXT, 1_000L, 3_500L))
        assertTrue(TypingIndicatorPolicy.shouldTransmitActivity(TypingKind.TEXT, TypingKind.TEXT, 1_000L, 5_000L))
        assertTrue(TypingIndicatorPolicy.shouldTransmitActivity(TypingKind.VOICE, TypingKind.TEXT, 1_000L, 1_500L))

        // Summaries
        assertNull(TypingIndicatorPolicy.summarizeActiveTypers(emptyList(), isGroup = false) { it })

        val s1 = PeerTypingState("conv", "bbbb", TypingKind.VOICE, 999_999L)
        val s2 = PeerTypingState("conv", "aaaa", TypingKind.TEXT, 999_999L)
        val s3 = PeerTypingState("conv", "cccc", TypingKind.VOICE, 999_999L)
        val names = mapOf("aaaa" to "Alice", "bbbb" to "Bob", "cccc" to "Charlie")

        val directVoice = TypingIndicatorPolicy.summarizeActiveTypers(listOf(s1), isGroup = false) { names[it]!! }!!
        assertEquals(1, directVoice.activeCount)
        assertNull(directVoice.primaryName)
        assertTrue(directVoice.allVoice)

        val groupOne = TypingIndicatorPolicy.summarizeActiveTypers(listOf(s2), isGroup = true) { names[it]!! }!!
        assertEquals(1, groupOne.activeCount)
        assertEquals("Alice", groupOne.primaryName)
        assertNull(groupOne.secondaryName)
        assertFalse(groupOne.allVoice)

        val groupTwo = TypingIndicatorPolicy.summarizeActiveTypers(listOf(s1, s2), isGroup = true) { names[it]!! }!!
        assertEquals(2, groupTwo.activeCount)
        assertEquals("Alice", groupTwo.primaryName)
        assertEquals("Bob", groupTwo.secondaryName)
        assertFalse(groupTwo.allVoice)

        val groupThree = TypingIndicatorPolicy.summarizeActiveTypers(listOf(s1, s2, s3), isGroup = true) { names[it]!! }!!
        assertEquals(3, groupThree.activeCount)
        assertNull(groupThree.primaryName)
        assertFalse(groupThree.allVoice)

        val groupThreeVoice = TypingIndicatorPolicy.summarizeActiveTypers(
            listOf(s1, s2.copy(kind = TypingKind.VOICE), s3),
            isGroup = true,
        ) { names[it]!! }!!
        assertTrue(groupThreeVoice.allVoice)

        // ContactModel & PrivacySettings defaults
        val contact = ContactModel("d", "Name", "", "id", "pk", ContactTrustLevel.TRUSTED, 1L, 2L, 3L, true, "Name", "")
        assertFalse(contact.supportsTypingIndicators)
        assertTrue(PrivacySettings().typingIndicatorsEnabled)
    }

    @Test
    fun inboundProcessorHandlesDirectAndGroupTypingSilentlyAndClearsOnMessage() {
        val me = RnsIdentity.generate()
        val peer = RnsIdentity.generate()
        val stranger = RnsIdentity.generate()
        val meDest = destBytes(me)
        val peerDest = destBytes(peer)
        val strangerDest = destBytes(stranger)
        val peerHex = RelaisCryptoPrimitives.toHexLower(peerDest)
        val strangerHex = RelaisCryptoPrimitives.toHexLower(strangerDest)

        val storage = FakeTypingStorage(PrivacySettings(allowUnknownMessages = true, typingIndicatorsEnabled = true)).apply {
            contacts[peerHex] = TrustVerdict.TRUSTED to "Peer"
        }
        val clock = object : WallClock {
            override fun currentTimeMillis(): Long = 1_734_200_000_000L
        }
        val useCase = ProcessInboundLxmfUseCase(storage, clock)

        // Direct TEXT + VOICE + STOP -> silent and records typing + capability
        assertNull(useCase.execute(LxmfMessage(meDest, peerDest, 1_734_200_000.0, "", "", LxmfTypingCodec.encodeTypingFields(LxmfTypingCodec.TypingActivity.TEXT))))
        assertNull(useCase.execute(LxmfMessage(meDest, peerDest, 1_734_200_001.0, "", "", LxmfTypingCodec.encodeTypingFields(LxmfTypingCodec.TypingActivity.VOICE))))
        assertNull(useCase.execute(LxmfMessage(meDest, peerDest, 1_734_200_002.0, "", "", LxmfTypingCodec.encodeTypingFields(LxmfTypingCodec.TypingActivity.STOP))))

        assertEquals(
            listOf(
                Triple(peerHex, peerHex, TypingKind.TEXT),
                Triple(peerHex, peerHex, TypingKind.VOICE),
                Triple(peerHex, peerHex, null),
            ),
            storage.typingEvents,
        )
        assertEquals(LxmfConstants.CAP_DEFAULT_MASK, storage.capabilityMasks[peerHex])
        assertTrue(peerHex in storage.readPeers)
        assertTrue(storage.persistedMessages.isEmpty())

        // Stranger typing -> ignored, no request created
        assertNull(useCase.execute(LxmfMessage(meDest, strangerDest, 1_734_200_003.0, "", "", LxmfTypingCodec.encodeTypingFields(LxmfTypingCodec.TypingActivity.TEXT))))
        assertFalse(strangerHex in storage.createdRequests)
        assertEquals(3, storage.typingEvents.size)

        // Real message arrives -> clears typing indicator and stores message
        val msgNotif = useCase.execute(LxmfMessage(meDest, peerDest, 1_734_200_004.0, "", "Hello"))
        assertNotNull(msgNotif)
        assertTrue((peerHex to peerHex) in storage.clearedEvents)

        // Group typing -> silent & scoped to groupId
        val groupId = "ab".repeat(16)
        val groupEnv = LxmfGroupCodec.GroupEnvelope(
            groupIdHex = groupId,
            action = LxmfGroupCodec.GroupAction.MESSAGE,
            groupName = "Family",
            members = listOf(LxmfGroupCodec.GroupMemberDescriptor(peerHex, "Peer")),
        )
        val groupTypingFields = LinkedHashMap<Int, Any?>()
        groupTypingFields.putAll(LxmfGroupCodec.encodeFields(groupEnv))
        groupTypingFields.putAll(LxmfTypingCodec.encodeTypingFields(LxmfTypingCodec.TypingActivity.TEXT))
        assertNull(useCase.execute(LxmfMessage(meDest, peerDest, 1_734_200_005.0, "", "", groupTypingFields)))
        assertEquals(Triple(groupId, peerHex, TypingKind.TEXT), storage.typingEvents.last())

        // Disabled privacy setting suppresses inbound typing recording
        storage.privacy = PrivacySettings(typingIndicatorsEnabled = false)
        val countBefore = storage.typingEvents.size
        assertNull(useCase.execute(LxmfMessage(meDest, peerDest, 1_734_200_006.0, "", "", LxmfTypingCodec.encodeTypingFields(LxmfTypingCodec.TypingActivity.TEXT))))
        assertEquals(countBefore, storage.typingEvents.size)
    }

    @Test
    fun ephemeralTypingStoreLifecycleAndUiWiringHold() {
        RelaisTypingStateStore.clearAll()
        val now = 1_000_000L
        RelaisTypingStateStore.recordTyping("conv1", "sender1", TypingKind.TEXT, ttlMs = 5_000L, nowMs = now)
        assertEquals(1, RelaisTypingStateStore.activeByConversation.value["conv1"]?.size)

        RelaisTypingStateStore.recordTyping("conv1", "sender1", TypingKind.VOICE, ttlMs = 5_000L, nowMs = now + 100L)
        assertEquals(TypingKind.VOICE, RelaisTypingStateStore.activeByConversation.value["conv1"]?.first()?.kind)

        RelaisTypingStateStore.pruneExpired(nowMs = now + 10_000L)
        assertTrue(RelaisTypingStateStore.activeByConversation.value.isEmpty())

        RelaisTypingStateStore.recordTyping("conv2", "sender2", TypingKind.TEXT, ttlMs = 6_000L, nowMs = now)
        RelaisTypingStateStore.clearSenderInConversation("conv2", "sender2")
        assertTrue(RelaisTypingStateStore.activeByConversation.value.isEmpty())
        RelaisTypingStateStore.clearAll()

        val root = findRepoRoot()
        val mainSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais")
        val schemaSrc = File(mainSrc, "data/db/RelaisDatabaseSchema.kt").readText()
        val convScreenSrc = File(mainSrc, "features/messaging/presentation/ConversationScreen.kt").readText()
        val chatsListSrc = File(mainSrc, "features/messaging/presentation/ChatsListScreen.kt").readText()
        val privacySrc = File(mainSrc, "features/settings/presentation/PrivacySettingsScreen.kt").readText()
        val sharedSettingsSubSrc = File(root, "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/ui/screens/SharedSettingsSubScreens.kt").readText()

        val dbVer = Regex("""const\s+val\s+DB_VERSION\s*=\s*(\d+)""").find(schemaSrc)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        assertTrue("Expected DB_VERSION >= 8", dbVer >= 8)
        assertTrue(schemaSrc.contains("capabilities_mask"))
        assertTrue(convScreenSrc.contains("TypingIndicatorBubble(summary = typingSummary)"))
        assertTrue(chatsListSrc.contains("item.typingSummary"))
        assertTrue(privacySrc.contains("SharedPrivacySettingsScreen("))
        assertTrue(sharedSettingsSubSrc.contains("privacy_typing_indicators"))
    }
}
