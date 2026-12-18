package fr.sakemaer.relais.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.calls.presentation.CallsListScreen
import fr.sakemaer.relais.features.messaging.presentation.ChatsHomeUiState
import fr.sakemaer.relais.features.messaging.presentation.ChatsListScreen
import fr.sakemaer.relais.features.messaging.presentation.ChatsSearchScreen
import fr.sakemaer.relais.features.messaging.presentation.ChatsViewModel
import fr.sakemaer.relais.features.messaging.presentation.ConversationListItemUi
import fr.sakemaer.relais.service.RelaisRuntimeState
import fr.sakemaer.relais.shared.ui.shell.SharedSplitEmptyPlaceholder
import fr.sakemaer.relais.ui.components.ConnectivityStatusPill
import fr.sakemaer.relais.ui.components.RelaisAnimatedBrandLogo
import fr.sakemaer.relais.ui.navigation.RelaisAdaptiveLayoutPolicy
import fr.sakemaer.relais.ui.navigation.RelaisMainTab
import fr.sakemaer.relais.ui.navigation.RelaisNavState
import fr.sakemaer.relais.ui.navigation.RelaisOverlayDestination

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SplitMasterListPane(
    navState: RelaisNavState,
    runtime: RelaisRuntimeState.Snapshot,
    homeState: ChatsHomeUiState,
    activeChats: List<ConversationListItemUi>,
    archivedChats: List<ConversationListItemUi>,
    allSearchItems: List<ConversationListItemUi>,
    chatsViewModel: ChatsViewModel,
    onNavStateChange: (RelaisNavState) -> Unit,
    onSelectConversation: (id: String, isGroup: Boolean) -> Unit,
    onLongPressConversation: (ConversationListItemUi) -> Unit,
    onOpenOverlay: (RelaisOverlayDestination) -> Unit,
    onStartCall: (destHash: String, label: String) -> Unit,
    onRequestBlePermissions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        if (navState.showSearch) {
            ChatsSearchScreen(
                items = allSearchItems,
                onSelectConversation = onSelectConversation,
                useTrailingCloseButton = true,
                onBack = { onNavStateChange(navState.copy(showSearch = false)) },
            )
            return@Box
        }

        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(
                                    if (navState.selectedTab == RelaisMainTab.MESSAGES) {
                                        R.string.tab_messages
                                    } else {
                                        R.string.tab_calls
                                    },
                                ),
                            )
                            ConnectivityStatusPill(badge = runtime.connectivityBadge)
                        }
                    },
                    actions = {
                        IconButton(onClick = { onNavStateChange(navState.copy(showSearch = true)) }) {
                            Icon(Icons.Default.Search, contentDescription = stringResource(R.string.action_search))
                        }
                        val callOngoing = RelaisAdaptiveLayoutPolicy.isCallOngoing(runtime.callSnapshot.state)
                        val canLaunchTabAction = navState.selectedTab == RelaisMainTab.MESSAGES || !callOngoing
                        IconButton(
                            enabled = canLaunchTabAction,
                            onClick = {
                                onOpenOverlay(RelaisOverlayDestination.ContactsPicker(forCall = navState.selectedTab == RelaisMainTab.CALLS))
                            },
                        ) {
                            Icon(
                                imageVector = if (navState.selectedTab == RelaisMainTab.MESSAGES) {
                                    Icons.Default.Add
                                } else {
                                    Icons.Default.Call
                                },
                                contentDescription = stringResource(
                                    if (navState.selectedTab == RelaisMainTab.MESSAGES) {
                                        R.string.contacts_new_chat
                                    } else {
                                        R.string.calls_new_call
                                    },
                                ),
                            )
                        }
                    },
                )
            },
        ) { innerPadding ->
            when (navState.selectedTab) {
                RelaisMainTab.MESSAGES -> ChatsListScreen(
                    items = activeChats,
                    pendingRequestsCount = if (homeState.allowUnknownMessages) 0 else homeState.pendingRequestPreviews.size,
                    pendingGroupInvites = homeState.pendingGroupInvites,
                    showOfflineBleBanner = runtime.showOfflineBlePrompt,
                    archivedCount = archivedChats.size,
                    archivedUnreadCount = archivedChats.sumOf { it.unreadCount },
                    selectedConversationId = navState.activeConversation?.id,
                    onOpenConversation = onSelectConversation,
                    onLongPressConversation = onLongPressConversation,
                    onOpenArchived = { onOpenOverlay(RelaisOverlayDestination.ArchivedChats) },
                    onOpenRequests = { onOpenOverlay(RelaisOverlayDestination.Requests) },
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
                    onOpenChat = { dest -> onSelectConversation(dest, false) },
                    callActionsEnabled = !RelaisAdaptiveLayoutPolicy.isCallOngoing(runtime.callSnapshot.state),
                    modifier = Modifier.padding(innerPadding),
                )
            }
        }
    }
}

@Composable
internal fun SplitEmptyPlaceholder(
    selectedTab: RelaisMainTab,
    inboundMessageSeq: Long,
    onPrimaryAction: () -> Unit,
) = SharedSplitEmptyPlaceholder(
    selectedTab = selectedTab,
    inboundMessageSeq = inboundMessageSeq,
    onPrimaryAction = onPrimaryAction,
    brandLogo = { RelaisAnimatedBrandLogo(inboundMessagePulseSeq = inboundMessageSeq) },
)
