package fr.sakemaer.relais.features.contacts

import fr.sakemaer.relais.features.advanced.domain.model.AnnounceModel
import fr.sakemaer.relais.features.advanced.domain.model.InterfaceConfigModel
import fr.sakemaer.relais.features.advanced.domain.model.InterfaceStatusModel
import fr.sakemaer.relais.features.calls.domain.model.CallHistoryModel
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.features.contacts.domain.model.ContactTrustLevel
import fr.sakemaer.relais.features.contacts.presentation.ContactProfileUiState
import fr.sakemaer.relais.features.contacts.presentation.buildContactProfileUiStateFlow
import fr.sakemaer.relais.features.groups.domain.model.GroupMemberModel
import fr.sakemaer.relais.features.groups.domain.model.GroupModel
import fr.sakemaer.relais.features.location.domain.model.ContactLocationPoint
import fr.sakemaer.relais.features.location.domain.model.ContactLocationTrack
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryOverview
import fr.sakemaer.relais.features.location.domain.model.LiveLocationInterval
import fr.sakemaer.relais.features.location.domain.model.LiveLocationSession
import fr.sakemaer.relais.features.messaging.domain.model.ConversationPreview
import fr.sakemaer.relais.features.messaging.domain.model.ConversationSettings
import fr.sakemaer.relais.features.messaging.domain.model.MessageModel
import fr.sakemaer.relais.features.messaging.domain.model.MessageReactionModel
import fr.sakemaer.relais.features.messaging.domain.model.MessageRequestPreview
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo
import fr.sakemaer.relais.features.messaging.domain.model.PeerTypingState
import fr.sakemaer.relais.features.messaging.domain.model.TypingKind
import fr.sakemaer.relais.features.messaging.domain.repository.MessagingQueryPort
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.features.settings.domain.model.AppSettingsSnapshot
import fr.sakemaer.relais.features.settings.domain.repository.NomadPageResult
import fr.sakemaer.relais.features.settings.domain.repository.ProfileNetworkQueryPort
import fr.sakemaer.relais.ui.navigation.RefCountedSelection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ContactProfileBlankAndSlowFixTest {

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null && !(File(dir, "settings.gradle.kts").isFile && File(dir, "app/build.gradle.kts").isFile)) {
            dir = dir.parentFile
        }
        return dir ?: error("Unable to locate repo root")
    }

    @Test
    fun refCountedSelectionPreventsOverlappingDisposeFromWipingActiveScreen() {
        val sel = RefCountedSelection<String>()
        assertNull(sel.current.value)
        assertEquals(0, sel.holderCount)

        // Normal open/close
        sel.acquire("alice")
        assertEquals("alice", sel.current.value)
        assertEquals(1, sel.holderCount)
        sel.release()
        assertNull(sel.current.value)
        assertEquals(0, sel.holderCount)

        // Transition overlap: B opens before A disposes
        sel.acquire("alice")
        sel.acquire("bob")
        assertEquals("bob", sel.current.value)
        assertEquals(2, sel.holderCount)
        sel.release()
        assertEquals("bob", sel.current.value)
        assertEquals(1, sel.holderCount)

        // Predictive-back underlay opens same target A/B while top screen is already mounted
        sel.acquire("bob")
        assertEquals("bob", sel.current.value)
        assertEquals(2, sel.holderCount)
        sel.release()
        assertEquals("bob", sel.current.value)
        assertEquals(1, sel.holderCount)

        // Final exit clears to null, and extra release is a safe no-op
        sel.release()
        assertNull(sel.current.value)
        assertEquals(0, sel.holderCount)
        sel.release()
        assertNull(sel.current.value)
        assertEquals(0, sel.holderCount)
    }

    @Test
    fun contactProfileStateEmitsContactImmediatelyWhileTelemetryIsSlowAndSurvivesOverlap() = runBlocking {
        val dest = "0123456789abcdef0123456789abcdef"
        val telemetryGate = CompletableDeferred<ContactTelemetryOverview>()
        val contact = ContactModel(
            destHash = dest,
            displayName = "Alice",
            avatarPath = "",
            identityHash = "id",
            publicKeyHex = "pk",
            trustLevel = ContactTrustLevel.TRUSTED,
            verifiedAtMs = 1L,
            createdAtMs = 1L,
            updatedAtMs = 1L,
            supportsReadReceipts = true,
            announcedName = "Alice",
            customName = "",
        )
        val sel = RefCountedSelection<String>()
        val stateScope = CoroutineScope(coroutineContext + Job())
        try {
            val stateFlow = buildContactProfileUiStateFlow(
                targetDestHash = sel.current,
                messagingRepo = FakeMessagingPort(),
                profileRepo = FakeProfilePort(contact = contact, telemetryGate = telemetryGate),
            ).stateIn(stateScope)

            sel.acquire(dest)
            val initialReady = withTimeout(2_000L) {
                stateFlow.first { it.targetDestHash == dest && it.contact != null && it.contactLoaded }
            }
            assertEquals("Alice", initialReady.contact?.displayName)
            assertFalse(initialReady.contactTelemetry.hasAnyTelemetry)

            // Overlapping predictive-back / transition acquire + release must NOT wipe contact
            sel.acquire(dest)
            sel.release()
            assertEquals(dest, stateFlow.value.targetDestHash)
            assertNotNull(stateFlow.value.contact)

            // When slow telemetry resolves later, UI updates reactively
            val resolvedOverview = ContactTelemetryOverview(
                track = ContactLocationTrack(
                    listOf(ContactLocationPoint(latitude = 45.6, longitude = 5.44, timestampMs = 1_700_000_000_000L)),
                ),
            )
            telemetryGate.complete(resolvedOverview)
            val withTelemetry = withTimeout(2_000L) {
                stateFlow.first { it.contactTelemetry.hasAnyTelemetry }
            }
            assertEquals(45.6, withTelemetry.contactTelemetry.track.latest?.latitude ?: 0.0, 0.001)

            // Last holder release clears selection cleanly
            sel.release()
            val cleared = withTimeout(2_000L) {
                stateFlow.first { it.targetDestHash.isEmpty() && it.contact == null && !it.contactLoaded }
            }
            assertEquals(ContactProfileUiState(), cleared)
        } finally {
            stateScope.cancel()
        }
    }

    @Test
    fun wiringInvariantsForSelectionLifecycleFrameZeroContactAndTelemetryCache() {
        val root = findRepoRoot()
        val appSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais")
        val runtimeSrc = File(root, "android-reticulum-runtime/src/main/kotlin/fr/sakemaer/relais")

        for (vmPath in listOf(
            "features/contacts/presentation/ContactProfileViewModel.kt",
            "features/groups/presentation/GroupInfoViewModel.kt",
            "features/media/presentation/SharedMediaViewModel.kt",
            "features/messaging/presentation/ConversationViewModel.kt",
        )) {
            val src = File(appSrc, vmPath).readText()
            assertTrue("$vmPath must use RefCountedSelection", src.contains("RefCountedSelection<"))
        }

        val profileOverlaySrc = File(appSrc, "ui/ContactProfileLocationOverlay.kt").readText()
        assertTrue(profileOverlaySrc.contains("trustedContacts: List<ContactModel> = emptyList()"))
        assertTrue(profileOverlaySrc.contains("isUnderlayPreview"))
        assertTrue(profileOverlaySrc.contains("DisposableEffect(contactDestHash)"))
        assertTrue(profileOverlaySrc.contains("viewModel.select(contactDestHash)"))
        assertTrue(profileOverlaySrc.contains("viewModel.clearSelection()"))

        val overlayHostSrc = File(appSrc, "ui/RelaisOverlayHost.kt").readText()
        assertTrue(overlayHostSrc.contains("trustedContacts = trustedContacts"))
        assertTrue(overlayHostSrc.contains("DisposableEffect(id)"))
        assertTrue(overlayHostSrc.contains("DisposableEffect(gid)"))

        val convHostSrc = File(appSrc, "ui/RelaisConversationHost.kt").readText()
        assertTrue(convHostSrc.contains("DisposableEffect(conversationId, isGroup)"))

        val telemetryDaoSrc = File(appSrc, "data/db/ContactTelemetryDao.kt").readText()
        assertTrue(telemetryDaoSrc.contains("ORDER BY timestamp_ms DESC LIMIT ?"))
        assertTrue(telemetryDaoSrc.contains("out.reverse()"))

        val vaultSrc = File(runtimeSrc, "reticulum/security/AndroidKeystoreVault.kt").readText()
        assertTrue(vaultSrc.contains("MAX_DECRYPT_CACHE_ENTRIES = 4096"))
    }

    private class FakeMessagingPort : MessagingQueryPort {
        override fun observeSharedMediaCount(conversationId: String): Flow<Int> = flowOf(3)
        override fun observeConversationPreviews(): Flow<Map<String, ConversationPreview>> = flowOf(emptyMap())
        override fun observeConversationSettings(): Flow<Map<String, ConversationSettings>> = flowOf(emptyMap())
        override fun observeGroups(): Flow<List<GroupModel>> = flowOf(emptyList())
        override fun observeGroup(groupId: String): Flow<GroupModel?> = flowOf(null)
        override fun observeGroupMembers(groupId: String, activeOnly: Boolean): Flow<List<GroupMemberModel>> = flowOf(emptyList())
        override fun observeMessages(conversationId: String, limit: Int): Flow<List<MessageModel>> = flowOf(emptyList())
        override fun observeReactions(conversationId: String): Flow<Map<String, List<MessageReactionModel>>> = flowOf(emptyMap())
        override fun observeUploadProgress(): Flow<Map<String, Float?>> = flowOf(emptyMap())
        override fun observePeerRoute(destHash: String): Flow<PeerRouteInfo?> = flowOf(null)
        override fun requestPeerRouteIfMissing(destHash: String) {}
        override fun observeTypingIndicators(): Flow<Map<String, List<PeerTypingState>>> = flowOf(emptyMap())
        override fun notifyTypingActivity(conversationId: String, isGroup: Boolean, activity: TypingKind?) {}
        override fun observeSharedMedia(conversationId: String, limit: Int): Flow<List<MessageModel>> = flowOf(emptyList())
        override fun observePendingRequestPreviews(): Flow<List<MessageRequestPreview>> = flowOf(emptyList())
        override suspend fun setPinned(conversationId: String, pinned: Boolean) {}
        override suspend fun setMuted(conversationId: String, muted: Boolean) {}
        override suspend fun setArchived(conversationId: String, archived: Boolean) {}
        override suspend fun markConversationReadOnly(conversationId: String) {}
        override suspend fun markConversationRead(conversationId: String, isGroup: Boolean, isSelfNote: Boolean) {}
        override suspend fun clearConversation(conversationId: String) {}
        override suspend fun deleteMessage(messageHash: String) {}
        override suspend fun sendText(conversationId: String, isGroup: Boolean, body: String, replyToHash: String, replyQuote: String) {}
        override suspend fun toggleReaction(conversationId: String, isGroup: Boolean, targetHash: String, emoji: String, currentlyMine: Boolean) {}
    }

    private class FakeProfilePort(
        private val contact: ContactModel?,
        private val telemetryGate: CompletableDeferred<ContactTelemetryOverview>,
    ) : ProfileNetworkQueryPort {
        override fun observeContact(destHash: String): Flow<ContactModel?> = flowOf(contact)
        override fun observeContactTelemetry(destHash: String): Flow<ContactTelemetryOverview> = flow {
            emit(telemetryGate.await())
        }
        override fun observeSettings(): Flow<AppSettingsSnapshot> = flowOf(
            AppSettingsSnapshot(
                displayName = "Me",
                lxmfDestHash = "me",
                identityHash = "id",
                publicKeyHex = "pk",
                onboardingDone = true,
                themeModeCode = "system",
                dynamicColors = false,
                liveLocationInterval = LiveLocationInterval.ONE_MIN,
                privacySettings = PrivacySettings(),
                ecoEnergyMode = false,
                propagationMode = "auto",
                propagationNode = "",
                callModeId = 0,
                callProfileId = 0,
            ),
        )
        override fun observeContactsByTrust(trustLevel: ContactTrustLevel): Flow<List<ContactModel>> = flowOf(emptyList())
        override fun observeLatestAnnouncedName(destHash: String): Flow<String?> = flowOf("Alice")
        override fun observeContactLocationTrack(destHash: String): Flow<ContactLocationTrack> = flowOf(ContactLocationTrack(emptyList()))
        override fun observeActiveLiveLocationSessions(): Flow<List<LiveLocationSession>> = flowOf(emptyList())
        override fun observeCallHistory(limit: Int): Flow<List<CallHistoryModel>> = flowOf(emptyList())
        override fun observeUnreadMissedCalls(): Flow<Int> = flowOf(0)
        override fun observeInterfaces(): Flow<List<InterfaceConfigModel>> = flowOf(emptyList())
        override fun observeInterfaceStatuses(): Flow<List<InterfaceStatusModel>> = flowOf(emptyList())
        override fun observeAnnounces(limit: Int): Flow<List<AnnounceModel>> = flowOf(emptyList())
        override suspend fun updateDisplayName(newName: String) {}
        override suspend fun setThemeMode(modeCode: String) {}
        override suspend fun setDynamicColorsEnabled(enabled: Boolean) {}
        override suspend fun setLiveLocationInterval(interval: LiveLocationInterval) {}
        override suspend fun setMediaQualityMode(
            mode: fr.sakemaer.relais.features.media.domain.MediaQualityMode,
            disableLoraIfNeeded: Boolean,
        ): Boolean = true
        override suspend fun setAllowUnknownMessages(allowed: Boolean) {}
        override suspend fun setAllowUnknownCalls(allowed: Boolean) {}
        override suspend fun setTypingIndicatorsEnabled(enabled: Boolean) {}
        override suspend fun setEcoEnergyMode(eco: Boolean) {}
        override suspend fun unblockContact(destHash: String) {}
        override suspend fun upsertInterface(config: InterfaceConfigModel) {}
        override suspend fun deleteInterface(id: String) {}
        override suspend fun setPropagationConfig(mode: String, nodeHex: String) {}
        override suspend fun selectManualPropagationNode(nodeHex: String) {}
        override suspend fun syncPropagationNow() {}
        override suspend fun announceNow() {}
        override suspend fun setCallMode(modeId: Int) {}
        override suspend fun setCallProfile(profileId: Int) {}
        override suspend fun fetchNomadPage(rawAddress: String, currentNodeHex: String, formValues: Map<String, String>): NomadPageResult =
            NomadPageResult(false, "", currentNodeHex, "", null)
        override suspend fun markMissedCallsRead() {}
        override suspend fun enableBleInterface() {}
    }
}
