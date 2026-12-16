package fr.sakemaer.relais.features.media

import fr.sakemaer.relais.features.advanced.domain.model.AnnounceModel
import fr.sakemaer.relais.features.advanced.domain.model.InterfaceConfigModel
import fr.sakemaer.relais.features.advanced.domain.model.InterfaceStatusModel
import fr.sakemaer.relais.features.calls.domain.model.CallHistoryModel
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.features.contacts.domain.model.ContactTrustLevel
import fr.sakemaer.relais.features.groups.domain.model.GroupMemberModel
import fr.sakemaer.relais.features.groups.domain.model.GroupModel
import fr.sakemaer.relais.features.location.domain.model.ContactLocationTrack
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryOverview
import fr.sakemaer.relais.features.location.domain.model.LiveLocationInterval
import fr.sakemaer.relais.features.location.domain.model.LiveLocationSession
import fr.sakemaer.relais.features.media.domain.MediaQualityMode
import fr.sakemaer.relais.features.messaging.domain.model.ConversationPreview
import fr.sakemaer.relais.features.messaging.domain.model.ConversationSettings
import fr.sakemaer.relais.features.messaging.domain.model.MessageModel
import fr.sakemaer.relais.features.messaging.domain.model.MessageReactionModel
import fr.sakemaer.relais.features.messaging.domain.model.MessageRequestPreview
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo
import fr.sakemaer.relais.features.messaging.domain.model.PeerTypingState
import fr.sakemaer.relais.features.messaging.domain.model.TypingKind
import fr.sakemaer.relais.features.messaging.domain.repository.MessagingQueryPort
import fr.sakemaer.relais.features.settings.domain.model.AppSettingsSnapshot
import fr.sakemaer.relais.features.settings.domain.repository.NomadPageResult
import fr.sakemaer.relais.features.settings.domain.repository.ProfileNetworkQueryPort
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MediaQualityAndLoraGuardTest {

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "app/build.gradle.kts").isFile) return dir
            dir = dir.parentFile
        }
        error("Unable to locate repo root")
    }

    @Test
    fun exifStripperVideoTranscoderAndPickersEnforceMediaQualityProfile() {
        val root = findRepoRoot()
        val exifSrc = File(root, "android-reticulum-runtime/src/main/kotlin/fr/sakemaer/relais/reticulum/media/ExifStripper.kt").readText()
        val txSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/media/data/VideoTranscoder.kt").readText()
        val pickerSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/ui/RelaisMediaPickerHelper.kt").readText()
        val activitySrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/RelaisMainActivity.kt").readText()
        val sheetSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/AttachmentPickerSheet.kt").readText()

        assertTrue(exifSrc.contains("quality.coerceIn(35, 96)"))
        assertTrue(txSrc.contains("DefaultEncoderFactory.Builder"))
        assertTrue(txSrc.contains("VideoEncoderSettings.Builder"))
        assertTrue(txSrc.contains("if (!profile.videoEnabled) return null"))
        assertTrue(pickerSrc.contains("resolveEffectiveMediaProfile("))
        assertTrue(pickerSrc.contains("attach_video_blocked_toast"))
        assertTrue(pickerSrc.contains("attach_file_too_large_lora_toast"))
        assertTrue(activitySrc.contains("PickVisualMedia.ImageOnly"))
        assertTrue(sheetSrc.contains("attach_photo_only"))
        assertTrue(sheetSrc.contains("attach_video_disabled_lora"))
        assertTrue(sheetSrc.contains("onShowLoraHelp"))
    }

    @Test
    fun settingsAndInterfacesEnforceBidirectionalLoraGuardrailsAndHelpDialogs() {
        val root = findRepoRoot()
        val repoSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/data/repository/RelaisProfileAndSettingsQueryRepository.kt").readText()
        val settingsSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/settings/presentation/SettingsScreen.kt").readText()
        val ifacesSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/advanced/presentation/AdvancedInterfacesScreen.kt").readText()
        val desktopPanesSrc = File(root, "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/ui/screens/SharedInterfacesPane.kt").readText()
        val desktopSettingsSrc = File(root, "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/ui/screens/SharedSettingsPanes.kt").readText()

        assertTrue(repoSrc.contains("MediaQualityPolicy.requiresDisablingLoraForMode"))
        assertTrue(repoSrc.contains("MediaQualityPolicy.canEnableLoraInterface"))
        assertTrue(settingsSrc.contains("SharedHighQualityBlockedByLoraDialog"))
        assertTrue(ifacesSrc.contains("SharedLoraBlockedByHighQualityDialog"))
        assertTrue(ifacesSrc.contains("MediaQualityPolicy.isLoraInterfaceType"))
        assertTrue(desktopPanesSrc.contains("SharedLoraBlockedByHighQualityDialog"))
        assertTrue(desktopSettingsSrc.contains("SharedHighQualityBlockedByLoraDialog"))
        assertTrue(desktopSettingsSrc.contains("SharedMediaQualityPickerDialog"))

        val enStrings = File(root, "app/src/main/res/values/strings.xml").readText()
        val frStrings = File(root, "app/src/main/res/values-fr/strings.xml").readText()
        assertTrue(enStrings.contains("name=\"media_quality_auto_sub\">4K"))
        assertTrue(frStrings.contains("name=\"media_quality_auto_sub\">4K"))

        val profileScreenSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/contacts/presentation/ContactProfileScreen.kt").readText()
        val sharedProfileSrc = File(root, "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/ui/screens/SharedContactProfileScreen.kt").readText()
        val desktopOverlaySrc = File(root, "desktop/src/main/kotlin/fr/sakemaer/relais/desktop/ui/DesktopOverlayPane.kt").readText()
        val groupAdapterSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/service/RelaisGroupMediaAdapter.kt").readText()
        val dispSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/service/RelaisOutboundDispatcher.kt").readText()
        assertTrue(sharedProfileSrc.contains("SharedContactMediaQualityCard"))
        assertTrue(profileScreenSrc.contains("SharedContactProfileScreen("))
        assertTrue(desktopOverlaySrc.contains("SharedContactProfilePane("))
        assertTrue(groupAdapterSrc.contains("buildAdaptedFieldsForTarget"))
        assertTrue(dispSrc.contains("shouldDeferTargetOnLora"))

        val pickerHelperSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/ui/RelaisMediaPickerHelper.kt").readText()
        val profileVmSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/contacts/presentation/ContactProfileViewModel.kt").readText()
        assertTrue(pickerHelperSrc.contains("ensurePeerLinkMetricsBeforeMedia("))
        assertTrue(pickerHelperSrc.indexOf("ensurePeerLinkMetricsBeforeMedia(") < pickerHelperSrc.indexOf("val profile = resolveEffectiveMediaProfile("))
        assertTrue(profileVmSrc.contains("requestPeerRouteIfMissing("))
    }

    @Test
    fun domainPortsDefaultMediaAndLinkMetricMethodsWorkCleanly() = runBlocking {
        val msgPort = object : MessagingQueryPort {
            override fun observeConversationPreviews(): Flow<Map<String, ConversationPreview>> = emptyFlow()
            override fun observeConversationSettings(): Flow<Map<String, ConversationSettings>> = emptyFlow()
            override fun observeGroups(): Flow<List<GroupModel>> = emptyFlow()
            override fun observeGroup(groupId: String): Flow<GroupModel?> = emptyFlow()
            override fun observeGroupMembers(groupId: String, activeOnly: Boolean): Flow<List<GroupMemberModel>> = emptyFlow()
            override fun observeMessages(conversationId: String, limit: Int): Flow<List<MessageModel>> = emptyFlow()
            override fun observeReactions(conversationId: String): Flow<Map<String, List<MessageReactionModel>>> = emptyFlow()
            override fun observeUploadProgress(): Flow<Map<String, Float?>> = emptyFlow()
            override fun observePeerRoute(destHash: String): Flow<PeerRouteInfo?> = emptyFlow()
            override fun requestPeerRouteIfMissing(destHash: String) {}
            override fun observeTypingIndicators(): Flow<Map<String, List<PeerTypingState>>> = emptyFlow()
            override fun notifyTypingActivity(conversationId: String, isGroup: Boolean, activity: TypingKind?) {}
            override fun observeSharedMedia(conversationId: String, limit: Int): Flow<List<MessageModel>> = emptyFlow()
            override fun observeSharedMediaCount(conversationId: String): Flow<Int> = emptyFlow()
            override fun observePendingRequestPreviews(): Flow<List<MessageRequestPreview>> = emptyFlow()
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
        assertNull(msgPort.observePeerLinkMtuAndRtt("0123456789abcdef0123456789abcdef").first())

        val profilePort = object : ProfileNetworkQueryPort {
            override fun observeSettings(): Flow<AppSettingsSnapshot> = emptyFlow()
            override fun observeContactsByTrust(trustLevel: ContactTrustLevel): Flow<List<ContactModel>> = emptyFlow()
            override fun observeContact(destHash: String): Flow<ContactModel?> = emptyFlow()
            override fun observeLatestAnnouncedName(destHash: String): Flow<String?> = emptyFlow()
            override fun observeContactLocationTrack(destHash: String): Flow<ContactLocationTrack> = emptyFlow()
            override fun observeContactTelemetry(destHash: String): Flow<ContactTelemetryOverview> = emptyFlow()
            override fun observeActiveLiveLocationSessions(): Flow<List<LiveLocationSession>> = emptyFlow()
            override fun observeCallHistory(limit: Int): Flow<List<CallHistoryModel>> = emptyFlow()
            override fun observeUnreadMissedCalls(): Flow<Int> = emptyFlow()
            override fun observeInterfaces(): Flow<List<InterfaceConfigModel>> = emptyFlow()
            override fun observeInterfaceStatuses(): Flow<List<InterfaceStatusModel>> = emptyFlow()
            override fun observeAnnounces(limit: Int): Flow<List<AnnounceModel>> = emptyFlow()
            override suspend fun updateDisplayName(newName: String) {}
            override suspend fun setThemeMode(modeCode: String) {}
            override suspend fun setDynamicColorsEnabled(enabled: Boolean) {}
            override suspend fun setLiveLocationInterval(interval: LiveLocationInterval) {}
            override suspend fun setMediaQualityMode(mode: MediaQualityMode, disableLoraIfNeeded: Boolean): Boolean = !disableLoraIfNeeded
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
                NomadPageResult(false, "", "", "", null)
            override suspend fun markMissedCallsRead() {}
            override suspend fun enableBleInterface() {}
        }
        assertTrue(profilePort.setMediaQualityMode(MediaQualityMode.AUTO))
    }
}
