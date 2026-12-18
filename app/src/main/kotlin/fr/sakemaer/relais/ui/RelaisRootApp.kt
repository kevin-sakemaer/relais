package fr.sakemaer.relais.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.calls.presentation.CallsListScreen
import fr.sakemaer.relais.features.contacts.presentation.ContactsPickerSheet
import fr.sakemaer.relais.features.messaging.domain.ConversationListStatusPolicy
import fr.sakemaer.relais.features.messaging.domain.model.SelfNoteConversation
import fr.sakemaer.relais.features.messaging.presentation.ChatsListScreen
import fr.sakemaer.relais.features.messaging.presentation.ChatsSearchScreen
import fr.sakemaer.relais.features.messaging.presentation.ChatsViewModel
import fr.sakemaer.relais.features.messaging.presentation.ConversationActionsOverlay
import fr.sakemaer.relais.features.messaging.presentation.ConversationListItemUi
import fr.sakemaer.relais.features.messaging.presentation.buildPartitionedConversations
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.service.RelaisAppForegroundTracker
import fr.sakemaer.relais.service.RelaisRuntimeState
import fr.sakemaer.relais.ui.components.ConnectivityStatusPill
import fr.sakemaer.relais.ui.components.RelaisAnimatedBrandLogo
import fr.sakemaer.relais.ui.components.RelaisAvatar
import fr.sakemaer.relais.ui.navigation.RelaisAdaptiveLayoutPolicy
import fr.sakemaer.relais.ui.navigation.RelaisMainTab
import fr.sakemaer.relais.ui.navigation.RelaisNavState
import fr.sakemaer.relais.ui.navigation.RelaisOverlayDestination
import fr.sakemaer.relais.ui.navigation.RelaisPredictiveBackHost
import fr.sakemaer.relais.ui.navigation.SettingsSubRoute
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RelaisRootApp(
    runtime: RelaisRuntimeState.Snapshot,
    permissionEpoch: Int,
    hasCameraPermission: Boolean,
    isPreparingMedia: Boolean,
    pendingDeepLinkUri: String?,
    pendingOpenConvId: String?,
    pendingSharedPayload: SharedPayload?,
    activityBridge: RelaisActivityBridge,
    onClearDeepLink: () -> Unit,
    onClearOpenConvId: () -> Unit,
    onConsumeSharedPayload: (convId: String, isGroup: Boolean, payload: SharedPayload) -> Unit,
    onDismissSharedPayload: () -> Unit,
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
    chatsViewModel: ChatsViewModel = koinViewModel(),
) {
    val context = LocalContext.current
    val foregroundTracker: RelaisAppForegroundTracker = koinInject()
    val homeState by chatsViewModel.uiState.collectAsStateWithLifecycle()
    DisposableEffect(foregroundTracker) { onDispose { foregroundTracker.setActiveConversation(null) } }

    var navState by remember { mutableStateOf(RelaisNavState()) }
    var actionTargetConv by remember { mutableStateOf<ConversationListItemUi?>(null) }
    var pendingDeleteConv by remember { mutableStateOf<ConversationListItemUi?>(null) }

    LaunchedEffect(pendingDeepLinkUri) {
        val raw = pendingDeepLinkUri ?: return@LaunchedEffect
        LxmaUriCodec.parseUriOrHex(raw)?.let { parsed ->
            onAddScannedContact(parsed)
            navState = navState.openConversation(parsed.destHashHex, isGroup = false)
        }
        onClearDeepLink()
    }
    LaunchedEffect(pendingOpenConvId) {
        val cid = pendingOpenConvId ?: return@LaunchedEffect
        val isGrp = chatsViewModel.isGroupConversation(cid)
        navState = navState.openConversation(cid, isGroup = isGrp)
        onClearOpenConvId()
    }
    LaunchedEffect(navState.selectedTab) {
        if (navState.selectedTab == RelaisMainTab.CALLS) {
            chatsViewModel.markMissedCallsRead()
        }
    }

    val trustedContacts = homeState.trustedContacts
    val selfNoteTitle = stringResource(R.string.self_note_title)
    val typingMap = if (homeState.typingIndicatorsEnabled) homeState.typingByConversation else emptyMap()
    val callOngoingNow = RelaisAdaptiveLayoutPolicy.isCallOngoing(runtime.callSnapshot.state)
    val callIsVideoNow = runtime.videoCallSnapshot.let { ConversationListStatusPolicy.isVideoCallActive(it.hasHadVideoInSession, it.localVideoEnabled, it.remoteVideoEnabled, it.remoteRequestedVideoOnRing) }
    val (activeChats, archivedChats) = remember(
        trustedContacts, homeState.pendingRequestPreviews, homeState.allowUnknownMessages,
        homeState.groups, homeState.summaries, homeState.convPrefs, homeState.activeLiveIds,
        selfNoteTitle, typingMap, callOngoingNow, runtime.activeCallDestHash, runtime.callSnapshot.peerIdentityHex, callIsVideoNow,
    ) {
        buildPartitionedConversations(
            trustedContacts = if (homeState.allowUnknownMessages) trustedContacts + homeState.pendingRequestPreviews.map { it.contact } else trustedContacts,
            groups = homeState.groups, summaries = homeState.summaries, prefs = homeState.convPrefs,
            activeLiveConversationIds = homeState.activeLiveIds, selfNoteTitle = selfNoteTitle, typingByConversation = typingMap,
            callOngoing = callOngoingNow, activeCallDestHash = runtime.activeCallDestHash,
            activeCallPeerIdentityHash = runtime.callSnapshot.peerIdentityHex, activeCallIsVideo = callIsVideoNow,
        )
    }
    val allSearchItems = remember(activeChats, archivedChats) { activeChats + archivedChats }
    val totalUnread = remember(activeChats) { activeChats.sumOf { it.unreadCount } }

    ConversationActionsOverlay(
        actionTarget = actionTargetConv,
        pendingDelete = pendingDeleteConv,
        hasNotificationPermission = { chatsViewModel.hasNotificationPermission() },
        onTogglePin = { target -> chatsViewModel.setPinned(target.id, !target.isPinned) },
        onToggleMute = { target -> chatsViewModel.setMuted(target.id, !target.isMuted) },
        onMarkAsRead = { target -> chatsViewModel.markAsRead(target.id) },
        onToggleArchive = { target -> chatsViewModel.setArchived(target.id, !target.isArchived) },
        onConfirmDelete = { toDelete -> chatsViewModel.clearConversation(toDelete.id) },
        onDismissActions = { actionTargetConv = null },
        onRequestDelete = { pendingDeleteConv = it },
        onDismissDelete = { pendingDeleteConv = null },
        onClearedActiveConversation = { deletedId ->
            if (navState.activeConversation?.id == deletedId) {
                navState = navState.copy(activeConversation = null)
            }
        },
        onRequestNotificationPermission = activityBridge.onRequestNotificationPermission,
    )

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val windowMode = RelaisAdaptiveLayoutPolicy.resolveWindowMode(maxWidth.value.toInt())
        val isSplitLayout = RelaisAdaptiveLayoutPolicy.isSplitLayout(windowMode)
        DisposableEffect(isSplitLayout) {
            RelaisRuntimeState.isSplitLayoutActive = isSplitLayout
            onDispose { RelaisRuntimeState.isSplitLayoutActive = false }
        }

        if (isSplitLayout) {
            RelaisSplitShell(
                context = context,
                windowMode = windowMode,
                navState = navState,
                onNavStateChange = { navState = it },
                runtime = runtime,
                homeState = homeState,
                activeChats = activeChats,
                archivedChats = archivedChats,
                allSearchItems = allSearchItems,
                trustedContacts = trustedContacts,
                totalUnread = totalUnread,
                permissionEpoch = permissionEpoch,
                hasCameraPermission = hasCameraPermission,
                isPreparingMedia = isPreparingMedia,
                activityBridge = activityBridge,
                chatsViewModel = chatsViewModel,
                onLongPressConversation = { actionTargetConv = it },
                onRequestCameraPermission = onRequestCameraPermission,
                onRequestBlePermissions = onRequestBlePermissions,
                onCopyText = onCopyText,
                onShareText = onShareText,
                onAddScannedContact = onAddScannedContact,
                onAcceptRequest = onAcceptRequest,
                onDeleteRequest = onDeleteRequest,
                onBlockContact = onBlockContact,
                onIntroduceTwoContacts = onIntroduceTwoContacts,
                onStartCall = onStartCall,
            )
        } else {
            val compactVisibleConvId = RelaisAdaptiveLayoutPolicy.resolveVisibleConversation(
                windowMode, navState, runtime.callSnapshot.state, showCallInDetail = false,
            )?.id
            LaunchedEffect(compactVisibleConvId) { foregroundTracker.setActiveConversation(compactVisibleConvId) }
            RelaisPredictiveBackHost(
                navState = navState,
                overrideBackEnabled = pendingSharedPayload != null,
                onOverrideBack = onDismissSharedPayload,
                onCommitNavBack = { navState = navState.navigateBack() },
            ) { screenNav ->
            val openConv = screenNav.activeConversation
            when {
                screenNav.overlay != RelaisOverlayDestination.None -> {
                    RelaisOverlayHost(
                        context = context,
                        overlay = screenNav.overlay,
                        trustedContacts = trustedContacts,
                        pendingRequestPreviews = homeState.pendingRequestPreviews,
                        archivedChats = archivedChats,
                        runtime = runtime,
                        hasCameraPermission = hasCameraPermission,
                        activityBridge = activityBridge,
                        permissionEpoch = permissionEpoch,
                        onNavigateOverlay = { navState = navState.openOverlay(it) },
                        onOpenConv = { id, isGrp -> navState = navState.openConversation(id, isGrp) },
                        onLongPressConversation = { actionTargetConv = it },
                        onClearConv = { navState = navState.copy(activeConversation = null) },
                        onRequestCameraPermission = onRequestCameraPermission,
                        onRequestBlePermissions = onRequestBlePermissions,
                        onCopyText = onCopyText,
                        onShareText = onShareText,
                        onAddScannedContact = onAddScannedContact,
                        onAcceptRequest = onAcceptRequest,
                        onDeleteRequest = onDeleteRequest,
                        onBlockContact = onBlockContact,
                        onIntroduceTwoContacts = onIntroduceTwoContacts,
                        onStartCall = onStartCall,
                    )
                }
                openConv != null -> {
                    key(openConv.id, openConv.isGroup) {
                        RelaisConversationHost(
                            conversationId = openConv.id,
                            isGroup = openConv.isGroup,
                            activityBridge = activityBridge,
                            isPreparingMedia = isPreparingMedia,
                            permissionEpoch = permissionEpoch,
                            onCopyText = onCopyText,
                            onStartCall = onStartCall,
                            onOpenHeaderInfo = {
                                val isSelfNote = SelfNoteConversation.isSelfNote(openConv.id)
                                navState = navState.openHeaderInfo(openConv.id, openConv.isGroup, isSelfNote)
                            },
                            onBack = { navState = navState.copy(activeConversation = null) },
                            initialTitle = allSearchItems.firstOrNull { it.id.equals(openConv.id, true) }?.title ?: trustedContacts.firstOrNull { it.destHash.equals(openConv.id, true) }?.displayName,
                        )
                    }
                }
                screenNav.showSearch -> {
                    ChatsSearchScreen(
                        items = allSearchItems,
                        onSelectConversation = { id, isGrp -> navState = navState.openConversation(id, isGrp) },
                        onBack = { navState = navState.copy(showSearch = false) },
                    )
                }
                else -> {
                    val callOngoing = RelaisAdaptiveLayoutPolicy.isCallOngoing(runtime.callSnapshot.state)
                    val fabBlockedForCall = screenNav.selectedTab == RelaisMainTab.CALLS && callOngoing
                    Scaffold(
                        topBar = {
                            TopAppBar(
                                title = {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        RelaisAnimatedBrandLogo(inboundMessagePulseSeq = runtime.inboundMessageSeq)
                                        ConnectivityStatusPill(badge = runtime.connectivityBadge)
                                    }
                                },
                                actions = {
                                    IconButton(onClick = { navState = navState.copy(showSearch = true) }) {
                                        Icon(Icons.Default.Search, contentDescription = stringResource(R.string.action_search))
                                    }
                                    IconButton(onClick = { navState = navState.openOverlay(RelaisOverlayDestination.Qr(1)) }) {
                                        Icon(Icons.Default.QrCodeScanner, contentDescription = stringResource(R.string.contacts_scan_qr))
                                    }
                                    IconButton(onClick = { navState = navState.openOverlay(RelaisOverlayDestination.Settings(SettingsSubRoute.MAIN)) }) {
                                        RelaisAvatar(name = runtime.displayName.ifBlank { "R" }, idHint = runtime.lxmfDestHex.ifBlank { "local" }, size = 32.dp)
                                    }
                                },
                            )
                        },
                        floatingActionButton = {
                            FloatingActionButton(
                                onClick = {
                                    if (!fabBlockedForCall) {
                                        navState = navState.openOverlay(RelaisOverlayDestination.ContactsPicker(forCall = screenNav.selectedTab == RelaisMainTab.CALLS))
                                    }
                                },
                                containerColor = if (fabBlockedForCall) MaterialTheme.colorScheme.surfaceVariant else FloatingActionButtonDefaults.containerColor,
                                contentColor = if (fabBlockedForCall) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f) else MaterialTheme.colorScheme.onPrimaryContainer,
                            ) {
                                Icon(
                                    imageVector = if (screenNav.selectedTab == RelaisMainTab.MESSAGES) Icons.Default.Add else Icons.Default.Call,
                                    contentDescription = stringResource(
                                        if (screenNav.selectedTab == RelaisMainTab.MESSAGES) R.string.contacts_new_chat else R.string.calls_new_call,
                                    ),
                                )
                            }
                        },
                        bottomBar = {
                            NavigationBar {
                                NavigationBarItem(
                                    selected = screenNav.selectedTab == RelaisMainTab.MESSAGES,
                                    onClick = { navState = navState.copy(selectedTab = RelaisMainTab.MESSAGES) },
                                    icon = {
                                        BadgedBox(badge = { if (totalUnread > 0) Badge { Text(totalUnread.toString()) } }) {
                                            Icon(Icons.Default.ChatBubble, contentDescription = null)
                                        }
                                    },
                                    label = { Text(stringResource(R.string.tab_messages)) },
                                )
                                NavigationBarItem(
                                    selected = screenNav.selectedTab == RelaisMainTab.CALLS,
                                    onClick = { navState = navState.copy(selectedTab = RelaisMainTab.CALLS) },
                                    icon = {
                                        BadgedBox(badge = { if (homeState.missedCallsCount > 0) Badge { Text(homeState.missedCallsCount.toString()) } }) {
                                            Icon(Icons.Default.Call, contentDescription = null)
                                        }
                                    },
                                    label = { Text(stringResource(R.string.tab_calls)) },
                                )
                            }
                        },
                    ) { innerPadding ->
                        AnimatedContent(
                            targetState = screenNav.selectedTab,
                            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(130)) },
                            label = "HomeTabCrossfade",
                        ) { tab ->
                            when (tab) {
                                RelaisMainTab.MESSAGES -> ChatsListScreen(
                                    items = activeChats,
                                    pendingRequestsCount = if (homeState.allowUnknownMessages) 0 else homeState.pendingRequestPreviews.size,
                                    pendingGroupInvites = homeState.pendingGroupInvites,
                                    showOfflineBleBanner = runtime.showOfflineBlePrompt,
                                    archivedCount = archivedChats.size,
                                    archivedUnreadCount = archivedChats.sumOf { it.unreadCount },
                                    onOpenConversation = { id, isGroup -> navState = navState.openConversation(id, isGroup) },
                                    onLongPressConversation = { actionTargetConv = it },
                                    onOpenArchived = { navState = navState.openOverlay(RelaisOverlayDestination.ArchivedChats) },
                                    onOpenRequests = { navState = navState.openOverlay(RelaisOverlayDestination.Requests) },
                                    onAcceptGroupInvite = { chatsViewModel.acceptGroupInvite(it) },
                                    onDeclineGroupInvite = { chatsViewModel.declineGroupInvite(it) },
                                    onEnableBle = {
                                        chatsViewModel.enableBleInterface()
                                        onRequestBlePermissions()
                                    },
                                    modifier = Modifier.padding(innerPadding),
                                )
                                RelaisMainTab.CALLS -> CallsListScreen(
                                    calls = homeState.callHistory,
                                    onCallPeer = onStartCall,
                                    onOpenChat = { dest -> navState = navState.copy(selectedTab = RelaisMainTab.MESSAGES).openConversation(dest, false) },
                                    callActionsEnabled = !callOngoing,
                                    modifier = Modifier.padding(innerPadding),
                                )
                            }
                        }
                    }
                }
            }
            }
        }

        if (pendingSharedPayload != null) {
            ContactsPickerSheet(
                contacts = trustedContacts,
                forCallOnly = true,
                titleOverride = stringResource(R.string.share_to_title),
                useTrailingCloseButton = isSplitLayout,
                onSelectSelfNote = {
                    onConsumeSharedPayload(SelfNoteConversation.CONVERSATION_ID, false, pendingSharedPayload)
                    navState = navState.openConversation(SelfNoteConversation.CONVERSATION_ID, isGroup = false)
                },
                onSelectContact = { c ->
                    onConsumeSharedPayload(c.destHash, false, pendingSharedPayload)
                    navState = navState.openConversation(c.destHash, isGroup = false)
                },
                onBack = onDismissSharedPayload,
            )
        }
    }
}
