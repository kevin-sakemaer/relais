package fr.sakemaer.relais.ui

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.advanced.presentation.AdvancedSubRoute
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.features.contacts.presentation.ContactsPickerSheet
import fr.sakemaer.relais.features.contacts.presentation.QrCodeSheet
import fr.sakemaer.relais.features.groups.domain.usecase.CreateGroupUseCase
import fr.sakemaer.relais.features.groups.presentation.CreateGroupScreen
import fr.sakemaer.relais.features.groups.presentation.GroupInfoScreen
import fr.sakemaer.relais.features.groups.presentation.GroupInfoViewModel
import fr.sakemaer.relais.features.location.data.LiveLocationCoordinator
import fr.sakemaer.relais.features.media.domain.repository.AttachmentContentReader
import fr.sakemaer.relais.features.media.presentation.SharedMediaScreen
import fr.sakemaer.relais.features.media.presentation.SharedMediaViewModel
import fr.sakemaer.relais.features.messaging.domain.model.MessageRequestPreview
import fr.sakemaer.relais.features.messaging.domain.model.SelfNoteConversation
import fr.sakemaer.relais.features.messaging.presentation.ArchivedChatsScreen
import fr.sakemaer.relais.features.messaging.presentation.ConversationListItemUi
import fr.sakemaer.relais.features.onboarding.domain.repository.PermissionStatusReader
import fr.sakemaer.relais.features.privacy.presentation.MessageRequestsScreen
import fr.sakemaer.relais.features.settings.presentation.BackgroundReliabilityScreen
import fr.sakemaer.relais.features.settings.presentation.BackupScreen
import fr.sakemaer.relais.features.settings.presentation.ChangelogScreen
import fr.sakemaer.relais.features.settings.presentation.OpenSourceLicensesScreen
import fr.sakemaer.relais.features.settings.presentation.PrivacySettingsScreen
import fr.sakemaer.relais.features.settings.presentation.SettingsScreen
import fr.sakemaer.relais.features.settings.presentation.SettingsViewModel
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.service.RelaisNodeService
import fr.sakemaer.relais.service.RelaisRuntimeState
import fr.sakemaer.relais.ui.navigation.RelaisOverlayDestination
import fr.sakemaer.relais.ui.navigation.SettingsSubRoute
import fr.sakemaer.relais.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

@Composable
fun RelaisOverlayHost(
    context: Context,
    overlay: RelaisOverlayDestination,
    trustedContacts: List<ContactModel>,
    pendingRequestPreviews: List<MessageRequestPreview>,
    archivedChats: List<ConversationListItemUi> = emptyList(),
    runtime: RelaisRuntimeState.Snapshot,
    hasCameraPermission: Boolean,
    activityBridge: RelaisActivityBridge,
    permissionEpoch: Int = 0,
    onNavigateOverlay: (RelaisOverlayDestination) -> Unit,
    onOpenConv: (id: String, isGroup: Boolean) -> Unit,
    onLongPressConversation: (ConversationListItemUi) -> Unit = {},
    onClearConv: () -> Unit,
    onRequestCameraPermission: () -> Unit,
    onRequestBlePermissions: () -> Unit,
    onCopyText: (String, String) -> Unit,
    onShareText: (String) -> Unit,
    onAddScannedContact: (LxmaUriCodec.ParsedLxmaUri) -> Unit,
    onAcceptRequest: (String) -> Unit,
    onDeleteRequest: (String) -> Unit,
    onBlockContact: (String) -> Unit,
    onIntroduceTwoContacts: (String, String, String) -> Unit,
    onStartCall: (destHash: String, label: String) -> Unit,
    isSideInspectorPanel: Boolean = false,
    isSplitLayout: Boolean = false,
    hideSettingsRootBack: Boolean = false,
    settingsViewModel: SettingsViewModel = koinViewModel(),
    groupInfoViewModel: GroupInfoViewModel = koinViewModel(),
    sharedMediaViewModel: SharedMediaViewModel = koinViewModel(),
) {
    val scope = rememberCoroutineScope()
    val localContext = LocalContext.current
    val attachmentReader: AttachmentContentReader = koinInject()
    val permissionStatusReader: PermissionStatusReader = koinInject()
    val createGroupUseCase: CreateGroupUseCase = koinInject()
    val liveLocationCoordinator: LiveLocationCoordinator = koinInject()

    val settingsSnapshot by settingsViewModel.settings.collectAsStateWithLifecycle()
    val hasEnabledLora by settingsViewModel.hasEnabledLoraInterface.collectAsStateWithLifecycle()
    val blockedContacts by settingsViewModel.blockedContacts.collectAsStateWithLifecycle()
    val useTrailingClose = isSplitLayout || isSideInspectorPanel

    when (overlay) {
        RelaisOverlayDestination.None -> Unit
        is RelaisOverlayDestination.Qr -> QrCodeSheet(
            displayName = runtime.displayName.ifBlank { settingsSnapshot.displayName.ifBlank { "Relais" } },
            lxmfDestHex = runtime.lxmfDestHex,
            publicKeyHex = runtime.publicKeyHex,
            hasCameraPermission = hasCameraPermission,
            initialTab = overlay.initialTab,
            onRequestCameraPermission = onRequestCameraPermission,
            onCopyUri = { uri -> onCopyText(uri, context.getString(R.string.qr_link_copied)) },
            onShareUri = onShareText,
            onConfirmAddScanned = { parsed ->
                onAddScannedContact(parsed)
                onNavigateOverlay(RelaisOverlayDestination.None)
                onOpenConv(parsed.destHashHex, false)
            },
            onInvalidQr = {},
            onClose = { onNavigateOverlay(RelaisOverlayDestination.None) },
            showCloseButton = !hideSettingsRootBack,
        )

        is RelaisOverlayDestination.ContactsPicker -> {
            val forCall = overlay.forCall
            ContactsPickerSheet(
                contacts = trustedContacts,
                forCallOnly = forCall,
                onSelectSelfNote = if (!forCall) {
                    { onNavigateOverlay(RelaisOverlayDestination.None); onOpenConv(SelfNoteConversation.CONVERSATION_ID, false) }
                } else null,
                onSelectContact = { c ->
                    onNavigateOverlay(RelaisOverlayDestination.None)
                    if (forCall) onStartCall(c.destHash, c.displayName) else onOpenConv(c.destHash, false)
                },
                onNewGroup = { onNavigateOverlay(RelaisOverlayDestination.CreateGroup) },
                onScanQr = { onNavigateOverlay(RelaisOverlayDestination.Qr(1)) },
                onShowMyQr = { onNavigateOverlay(RelaisOverlayDestination.Qr(0)) },
                useTrailingCloseButton = useTrailingClose,
                onBack = { onNavigateOverlay(RelaisOverlayDestination.None) },
            )
        }

        RelaisOverlayDestination.Requests -> MessageRequestsScreen(
            requests = pendingRequestPreviews,
            onAccept = { dest -> scope.launch(Dispatchers.IO) { onAcceptRequest(dest) } },
            onDelete = { dest -> scope.launch(Dispatchers.IO) { onDeleteRequest(dest) } },
            onBlock = { dest -> scope.launch(Dispatchers.IO) { onBlockContact(dest) } },
            useTrailingCloseButton = useTrailingClose,
            onBack = { onNavigateOverlay(RelaisOverlayDestination.None) },
        )

        RelaisOverlayDestination.ArchivedChats -> ArchivedChatsScreen(
            items = archivedChats,
            onOpenConversation = { id, isGrp -> onNavigateOverlay(RelaisOverlayDestination.None); onOpenConv(id, isGrp) },
            onLongPressConversation = onLongPressConversation,
            useTrailingCloseButton = useTrailingClose,
            onBack = { onNavigateOverlay(RelaisOverlayDestination.None) },
        )

        is RelaisOverlayDestination.ContactProfile -> key(overlay.destHash) {
            ContactProfileLocationOverlay(
                context = context,
                contactDestHash = overlay.destHash,
                activityBridge = activityBridge,
                permissionEpoch = permissionEpoch,
                onNavigateOverlay = onNavigateOverlay,
                onClearConv = onClearConv,
                onDeleteRequest = onDeleteRequest,
                onBlockContact = onBlockContact,
                onIntroduceTwoContacts = onIntroduceTwoContacts,
                onStartCall = onStartCall,
                trustedContacts = trustedContacts,
                isSideInspectorPanel = useTrailingClose,
            )
        }

        is RelaisOverlayDestination.SharedMedia -> key(overlay.targetId, overlay.isSelfNote) {
            val id = overlay.targetId
            val expectedTargetId = if (overlay.isSelfNote) SelfNoteConversation.CONVERSATION_ID else id.trim().lowercase()
            DisposableEffect(id) {
                sharedMediaViewModel.select(id)
                onDispose { sharedMediaViewModel.clearSelection() }
            }
            val mediaState by sharedMediaViewModel.uiState.collectAsStateWithLifecycle()
            val mediaReady = mediaState.targetId.equals(expectedTargetId, ignoreCase = true)
            val c = if (mediaReady) mediaState.contact else null
            if (mediaReady && (overlay.isSelfNote || c != null)) {
                SharedMediaScreen(
                    contactName = if (overlay.isSelfNote) localContext.getString(R.string.self_note_title) else c!!.displayName,
                    mediaMessages = mediaState.mediaMessages,
                    attachmentReader = attachmentReader,
                    onBack = {
                        onNavigateOverlay(
                            if (overlay.isSelfNote) RelaisOverlayDestination.None else RelaisOverlayDestination.ContactProfile(id),
                        )
                    },
                    useTrailingCloseButton = isSideInspectorPanel && overlay.isSelfNote,
                    onClosePanel = if (isSideInspectorPanel && !overlay.isSelfNote) {
                        { onNavigateOverlay(RelaisOverlayDestination.None) }
                    } else null,
                )
            } else {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {}
            }
        }

        RelaisOverlayDestination.CreateGroup -> CreateGroupScreen(
            trustedContacts = trustedContacts,
            onCreateGroup = { name, memberDests ->
                scope.launch(Dispatchers.IO) {
                    val gid = createGroupUseCase.execute(name, memberDests)
                    if (gid != null) {
                        onNavigateOverlay(RelaisOverlayDestination.None)
                        onOpenConv(gid, true)
                    }
                }
            },
            useTrailingCloseButton = useTrailingClose,
            onBack = { onNavigateOverlay(RelaisOverlayDestination.None) },
        )

        is RelaisOverlayDestination.GroupInfo -> key(overlay.groupId) {
            val gid = overlay.groupId
            val cleanGid = gid.trim().lowercase()
            DisposableEffect(gid) {
                groupInfoViewModel.select(gid)
                onDispose { groupInfoViewModel.clearSelection() }
            }
            val groupState by groupInfoViewModel.uiState.collectAsStateWithLifecycle()
            val groupReady = groupState.targetGroupId.equals(cleanGid, ignoreCase = true)
            val group = if (groupReady) groupState.group else null
            if (group != null) {
                val members = groupState.members
                val memberDests = remember(members) { members.map { it.memberDestHash.lowercase() }.toSet() }
                val trustedSet = remember(trustedContacts) { trustedContacts.map { it.destHash.lowercase() }.toSet() }
                GroupInfoScreen(
                    group = group,
                    members = members,
                    myDestHash = runtime.lxmfDestHex.lowercase(),
                    trustedDests = trustedSet,
                    availableContactsToAdd = trustedContacts.filter { it.destHash.lowercase() !in memberDests },
                    onAddNonContactMemberToContacts = { m -> groupInfoViewModel.addNonContactMemberToContacts(m) },
                    onAddContactToGroup = { dest -> groupInfoViewModel.addContactToGroup(group.groupId, dest) },
                    onRenameGroup = { newName -> groupInfoViewModel.renameGroup(group.groupId, newName) },
                    onLeaveGroup = {
                        groupInfoViewModel.leaveGroup(group.groupId)
                        onNavigateOverlay(RelaisOverlayDestination.None)
                        onClearConv()
                    },
                    onBack = { onNavigateOverlay(RelaisOverlayDestination.None) },
                    activeOutboundLiveSession = groupState.activeOutboundLiveSession,
                    onStopLiveLocation = {
                        scope.launch(Dispatchers.IO) {
                            liveLocationCoordinator.stopSharing(group.groupId)
                            RelaisNodeService.sendAction(context, RelaisNodeService.ACTION_REFRESH_LIVE_LOCATION)
                        }
                    },
                    useTrailingCloseButton = useTrailingClose,
                )
            } else {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {}
            }
        }

        is RelaisOverlayDestination.Settings -> when (overlay.sub) {
            SettingsSubRoute.MAIN -> SettingsScreen(
                displayName = runtime.displayName.ifBlank { settingsSnapshot.displayName.ifBlank { "Relais" } },
                lxmfDestHex = runtime.lxmfDestHex,
                themeMode = ThemeMode.fromCode(settingsSnapshot.themeModeCode),
                dynamicColors = settingsSnapshot.dynamicColors,
                liveLocationInterval = settingsSnapshot.liveLocationInterval,
                onChangeLiveLocationInterval = { settingsViewModel.setLiveLocationInterval(it) },
                mediaQualityMode = settingsSnapshot.mediaQualityMode,
                hasEnabledLoraInterface = hasEnabledLora,
                onChangeMediaQualityMode = { mode, disableLora -> settingsViewModel.setMediaQualityMode(mode, disableLora) },
                trustedContacts = trustedContacts,
                onSendApkToContact = { c -> settingsViewModel.sendInstalledApkToContact(c.destHash) },
                onShareApkOther = { settingsViewModel.shareInstalledApk() },
                onOpenConversationAfterApkSend = { dest ->
                    onNavigateOverlay(RelaisOverlayDestination.None)
                    onOpenConv(dest, false)
                },
                onSaveDisplayName = { settingsViewModel.updateDisplayName(it) },
                onOpenMyQr = { onNavigateOverlay(RelaisOverlayDestination.Qr(0)) },
                onOpenPrivacy = { onNavigateOverlay(RelaisOverlayDestination.Settings(SettingsSubRoute.PRIVACY)) },
                onOpenBackground = { onNavigateOverlay(RelaisOverlayDestination.Settings(SettingsSubRoute.BACKGROUND)) },
                onChangeThemeMode = { settingsViewModel.setThemeMode(it.code) },
                onToggleDynamicColors = { settingsViewModel.setDynamicColorsEnabled(it) },
                onOpenBackup = { onNavigateOverlay(RelaisOverlayDestination.Settings(SettingsSubRoute.BACKUP)) },
                onOpenAdvanced = { onNavigateOverlay(RelaisOverlayDestination.Advanced(AdvancedSubRoute.HUB)) },
                onOpenLicenses = { onNavigateOverlay(RelaisOverlayDestination.Settings(SettingsSubRoute.LICENSES)) },
                onOpenChangelog = { onNavigateOverlay(RelaisOverlayDestination.Settings(SettingsSubRoute.CHANGELOG)) },
                onBack = { onNavigateOverlay(RelaisOverlayDestination.None) },
                showBackButton = !hideSettingsRootBack,
            )

            SettingsSubRoute.PRIVACY -> PrivacySettingsScreen(
                settings = settingsSnapshot.privacySettings,
                blockedContacts = blockedContacts,
                onToggleAllowUnknownMessages = { settingsViewModel.setAllowUnknownMessages(it) },
                onToggleAllowUnknownCalls = { settingsViewModel.setAllowUnknownCalls(it) },
                onToggleTypingIndicators = { settingsViewModel.setTypingIndicatorsEnabled(it) },
                onUnblockContact = { settingsViewModel.unblockContact(it) },
                onBack = { onNavigateOverlay(RelaisOverlayDestination.Settings(SettingsSubRoute.MAIN)) },
            )

            SettingsSubRoute.BACKGROUND -> BackgroundReliabilityScreen(
                isEcoMode = settingsSnapshot.ecoEnergyMode,
                onSetEcoMode = { eco ->
                    settingsViewModel.setEcoEnergyMode(eco)
                    if (!eco && !permissionStatusReader.captureOnboardingSnapshot().batteryOptimizationIgnored) {
                        activityBridge.onOpenBatterySettings()
                    }
                },
                onOpenBatterySettings = activityBridge.onOpenBatterySettings,
                onOpenFullScreenCallSettings = { RelaisMediaPickerHelper.openFullScreenIntentSettings(context) },
                onOpenOverlayCallSettings = { RelaisMediaPickerHelper.openOverlayPermissionSettings(context) },
                onRequestNotificationPermission = activityBridge.onRequestNotificationPermission,
                onBack = { onNavigateOverlay(RelaisOverlayDestination.Settings(SettingsSubRoute.MAIN)) },
            )

            SettingsSubRoute.BACKUP -> BackupScreen(
                onExportBackup = activityBridge.onExportBackup,
                onImportBackup = activityBridge.onImportBackup,
                onBack = { onNavigateOverlay(RelaisOverlayDestination.Settings(SettingsSubRoute.MAIN)) },
            )

            SettingsSubRoute.LICENSES -> OpenSourceLicensesScreen(
                onBack = { onNavigateOverlay(RelaisOverlayDestination.Settings(SettingsSubRoute.MAIN)) },
            )

            SettingsSubRoute.CHANGELOG -> ChangelogScreen(
                onBack = { onNavigateOverlay(RelaisOverlayDestination.Settings(SettingsSubRoute.MAIN)) },
            )
        }

        is RelaisOverlayDestination.Advanced -> RelaisAdvancedOverlayHost(
            context = context,
            advSub = overlay.sub,
            runtime = runtime,
            onSetAdvSub = { onNavigateOverlay(RelaisOverlayDestination.Advanced(it)) },
            onOpenConv = { id, isGrp -> onNavigateOverlay(RelaisOverlayDestination.None); onOpenConv(id, isGrp) },
            onCloseAdvanced = { onNavigateOverlay(RelaisOverlayDestination.Settings(SettingsSubRoute.MAIN)) },
            onRequestBlePermissions = onRequestBlePermissions,
            onCopyText = onCopyText,
        )
    }
}
