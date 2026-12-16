package fr.sakemaer.relais.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.features.calls.presentation.ActiveCallReturnBanner
import fr.sakemaer.relais.features.calls.presentation.CallActivityViewModel
import fr.sakemaer.relais.features.calls.presentation.RelaisEmbeddedCallPane
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.features.messaging.domain.model.SelfNoteConversation
import fr.sakemaer.relais.features.messaging.presentation.ChatsHomeUiState
import fr.sakemaer.relais.features.messaging.presentation.ChatsViewModel
import fr.sakemaer.relais.features.messaging.presentation.ConversationListItemUi
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.service.RelaisAppForegroundTracker
import fr.sakemaer.relais.service.RelaisRuntimeState
import fr.sakemaer.relais.ui.navigation.RelaisAdaptiveLayoutPolicy
import fr.sakemaer.relais.ui.navigation.RelaisMainTab
import fr.sakemaer.relais.ui.navigation.RelaisNavState
import fr.sakemaer.relais.ui.navigation.RelaisOverlayDestination
import fr.sakemaer.relais.ui.navigation.RelaisWindowMode
import fr.sakemaer.relais.ui.navigation.SettingsSubRoute
import fr.sakemaer.relais.ui.navigation.SplitDetailContent
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

@Composable
fun RelaisSplitShell(
    context: Context,
    windowMode: RelaisWindowMode,
    navState: RelaisNavState,
    onNavStateChange: (RelaisNavState) -> Unit,
    runtime: RelaisRuntimeState.Snapshot,
    homeState: ChatsHomeUiState,
    activeChats: List<ConversationListItemUi>,
    archivedChats: List<ConversationListItemUi>,
    allSearchItems: List<ConversationListItemUi>,
    trustedContacts: List<ContactModel>,
    totalUnread: Int,
    permissionEpoch: Int,
    hasCameraPermission: Boolean,
    isPreparingMedia: Boolean,
    activityBridge: RelaisActivityBridge,
    chatsViewModel: ChatsViewModel,
    onLongPressConversation: (ConversationListItemUi) -> Unit,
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
    callViewModel: CallActivityViewModel = koinViewModel(),
) {
    val foregroundTracker: RelaisAppForegroundTracker = koinInject()
    var prevCallState by remember { mutableStateOf(runtime.callSnapshot.state) }
    var showCallInDetail by remember {
        mutableStateOf(RelaisAdaptiveLayoutPolicy.isCallOngoing(runtime.callSnapshot.state))
    }
    LaunchedEffect(runtime.callSnapshot.state) {
        val current = runtime.callSnapshot.state
        val ongoingNow = RelaisAdaptiveLayoutPolicy.isCallOngoing(current)
        val ongoingBefore = RelaisAdaptiveLayoutPolicy.isCallOngoing(prevCallState)
        if (!ongoingNow) {
            showCallInDetail = false
        } else if (!ongoingBefore) {
            showCallInDetail = true
        }
        prevCallState = current
    }

    val callOngoing = RelaisAdaptiveLayoutPolicy.isCallOngoing(runtime.callSnapshot.state)
    val detailContent = RelaisAdaptiveLayoutPolicy.resolveSplitDetailContent(
        mode = windowMode,
        navState = navState,
        callState = runtime.callSnapshot.state,
        showCallInDetail = showCallInDetail,
    )
    val splitVisibleConvId = RelaisAdaptiveLayoutPolicy.resolveVisibleConversation(
        windowMode, navState, runtime.callSnapshot.state, showCallInDetail,
    )?.id
    LaunchedEffect(splitVisibleConvId) { foregroundTracker.setActiveConversation(splitVisibleConvId) }
    val showSideInspector = RelaisAdaptiveLayoutPolicy.showInspectorBesideConversation(
        mode = windowMode,
        overlay = navState.overlay,
        hasActiveConversation = navState.selectedTab == RelaisMainTab.MESSAGES && navState.activeConversation != null,
    )
    val showReturnBanner = RelaisAdaptiveLayoutPolicy.shouldShowCompactReturnToCallBanner(
        callState = runtime.callSnapshot.state,
        detailContent = detailContent,
    )
    val showFullWorkspace = RelaisAdaptiveLayoutPolicy.isFullWorkspaceOverlay(navState.overlay) &&
        detailContent != SplitDetailContent.ACTIVE_CALL
    val isSettingsWorkspace = showFullWorkspace && RelaisAdaptiveLayoutPolicy.isSettingsOverlay(navState.overlay)
    val isQrWorkspace = showFullWorkspace && RelaisAdaptiveLayoutPolicy.isQrOverlay(navState.overlay)

    BackHandler(enabled = showCallInDetail || navState.canNavigateBack) {
        when {
            navState.overlay != RelaisOverlayDestination.None -> onNavStateChange(navState.navigateBack())
            showCallInDetail && callOngoing -> showCallInDetail = false
            else -> onNavStateChange(navState.navigateBack())
        }
    }

    val openOverlayInShell: (RelaisOverlayDestination) -> Unit = { dest ->
        showCallInDetail = false
        onNavStateChange(navState.openOverlay(dest))
    }
    val openConvInShell: (String, Boolean) -> Unit = { id, isGrp ->
        showCallInDetail = false
        onNavStateChange(
            navState.openConversation(id, isGrp).copy(selectedTab = RelaisMainTab.MESSAGES),
        )
    }
    val startCallInShell: (String, String) -> Unit = { dest, label ->
        showCallInDetail = true
        onStartCall(dest, label)
    }

    val renderOverlayHost: @Composable (Boolean) -> Unit = { asSideInspector ->
        RelaisOverlayHost(
            context = context,
            overlay = navState.overlay,
            trustedContacts = trustedContacts,
            pendingRequestPreviews = homeState.pendingRequestPreviews,
            archivedChats = archivedChats,
            runtime = runtime,
            hasCameraPermission = hasCameraPermission,
            activityBridge = activityBridge,
            permissionEpoch = permissionEpoch,
            onNavigateOverlay = { onNavStateChange(navState.openOverlay(it)) },
            onOpenConv = openConvInShell,
            onLongPressConversation = onLongPressConversation,
            onClearConv = { onNavStateChange(navState.copy(activeConversation = null)) },
            onRequestCameraPermission = onRequestCameraPermission,
            onRequestBlePermissions = onRequestBlePermissions,
            onCopyText = onCopyText,
            onShareText = onShareText,
            onAddScannedContact = onAddScannedContact,
            onAcceptRequest = onAcceptRequest,
            onDeleteRequest = onDeleteRequest,
            onBlockContact = onBlockContact,
            onIntroduceTwoContacts = onIntroduceTwoContacts,
            onStartCall = startCallInShell,
            isSideInspectorPanel = asSideInspector,
            isSplitLayout = true,
            hideSettingsRootBack = !asSideInspector && showFullWorkspace,
        )
    }

    val masterWidth = if (windowMode == RelaisWindowMode.EXPANDED_SPLIT) 360.dp else 320.dp

    Row(modifier = Modifier.fillMaxSize()) {
        RelaisSplitNavigationRail(
            selectedTab = navState.selectedTab,
            totalUnread = totalUnread,
            missedCallsCount = homeState.missedCallsCount,
            hasOngoingCall = callOngoing,
            userDisplayName = runtime.displayName,
            userDestHex = runtime.lxmfDestHex,
            inboundMessageSeq = runtime.inboundMessageSeq,
            isSettingsSelected = isSettingsWorkspace,
            isQrSelected = isQrWorkspace,
            onSelectTab = { tab ->
                val switchingToNewTab = navState.selectedTab != tab || showFullWorkspace
                if (switchingToNewTab) {
                    showCallInDetail = callOngoing && tab == RelaisMainTab.CALLS
                }
                onNavStateChange(RelaisAdaptiveLayoutPolicy.selectSplitRailTab(navState, tab))
            },
            onOpenQr = { openOverlayInShell(RelaisOverlayDestination.Qr(1)) },
            onOpenSettings = { openOverlayInShell(RelaisOverlayDestination.Settings(SettingsSubRoute.MAIN)) },
        )

        VerticalDivider()

        if (!showFullWorkspace) {
            SplitMasterListPane(
                navState = navState,
                runtime = runtime,
                homeState = homeState,
                activeChats = activeChats,
                archivedChats = archivedChats,
                allSearchItems = allSearchItems,
                chatsViewModel = chatsViewModel,
                onNavStateChange = onNavStateChange,
                onSelectConversation = openConvInShell,
                onLongPressConversation = onLongPressConversation,
                onOpenOverlay = openOverlayInShell,
                onStartCall = startCallInShell,
                onRequestBlePermissions = onRequestBlePermissions,
                modifier = Modifier.width(masterWidth).fillMaxHeight(),
            )

            VerticalDivider()
        }

        Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
            if (showReturnBanner) {
                ActiveCallReturnBanner(
                    callerLabel = runtime.activeCallLabel,
                    callSnapshot = runtime.callSnapshot,
                    onReturnToCall = {
                        if (navState.overlay != RelaisOverlayDestination.None) {
                            onNavStateChange(navState.closeOverlay())
                        }
                        showCallInDetail = true
                    },
                    onHangup = { callViewModel.hangupCall() },
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .let { if (showReturnBanner) it.consumeWindowInsets(WindowInsets.statusBars) else it },
            ) {
                when (detailContent) {
                    SplitDetailContent.ACTIVE_CALL -> RelaisEmbeddedCallPane(
                        callerLabel = runtime.activeCallLabel,
                        isUnknownCaller = runtime.activeCallIsUnknown,
                        callSnapshot = runtime.callSnapshot,
                        activityBridge = activityBridge,
                        callViewModel = callViewModel,
                    )
                    SplitDetailContent.GLOBAL_OVERLAY,
                    SplitDetailContent.INSPECTOR_ONLY,
                    -> renderOverlayHost(false)
                    SplitDetailContent.CONVERSATION -> {
                        val openConv = navState.activeConversation!!
                        key(openConv.id, openConv.isGroup) {
                            RelaisConversationHost(
                                conversationId = openConv.id,
                                isGroup = openConv.isGroup,
                                activityBridge = activityBridge,
                                isPreparingMedia = isPreparingMedia,
                                permissionEpoch = permissionEpoch,
                                onCopyText = onCopyText,
                                onStartCall = startCallInShell,
                                onOpenHeaderInfo = {
                                    val isSelf = SelfNoteConversation.isSelfNote(openConv.id)
                                    onNavStateChange(
                                        RelaisAdaptiveLayoutPolicy.toggleHeaderInfo(
                                            navState = navState,
                                            convId = openConv.id,
                                            isGroup = openConv.isGroup,
                                            isSelfNote = isSelf,
                                            mode = windowMode,
                                        ),
                                    )
                                },
                                onBack = { onNavStateChange(navState.copy(activeConversation = null)) },
                                showBackButton = false,
                                initialTitle = allSearchItems.firstOrNull { it.id.equals(openConv.id, true) }?.title ?: trustedContacts.firstOrNull { it.destHash.equals(openConv.id, true) }?.displayName,
                            )
                        }
                    }
                    SplitDetailContent.EMPTY_PLACEHOLDER -> SplitEmptyPlaceholder(
                        selectedTab = navState.selectedTab,
                        inboundMessageSeq = runtime.inboundMessageSeq,
                        onPrimaryAction = {
                            openOverlayInShell(
                                RelaisOverlayDestination.ContactsPicker(
                                    forCall = navState.selectedTab == RelaisMainTab.CALLS,
                                ),
                            )
                        },
                    )
                }
            }
        }

        if (showSideInspector) {
            VerticalDivider()
            Box(modifier = Modifier.width(360.dp).fillMaxHeight()) {
                renderOverlayHost(true)
            }
        }
    }
}
