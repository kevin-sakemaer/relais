package fr.sakemaer.relais.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.desktop.engine.DesktopAppController
import fr.sakemaer.relais.desktop.engine.DesktopUiState
import fr.sakemaer.relais.features.messaging.domain.ConversationCallEvent
import fr.sakemaer.relais.features.messaging.domain.ConversationHeaderTitlePolicy
import fr.sakemaer.relais.features.messaging.domain.ConversationTimelinePolicy
import fr.sakemaer.relais.features.messaging.domain.ForwardTarget
import fr.sakemaer.relais.features.messaging.domain.model.PeerTransportKind
import fr.sakemaer.relais.shared.core.SharedConstants
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.i18n.SharedStringsCatalog
import fr.sakemaer.relais.shared.ui.components.formatSharedReplyPreview
import fr.sakemaer.relais.shared.ui.screens.SharedActiveCallReturnBanner
import fr.sakemaer.relais.shared.ui.screens.SharedCallsListPane
import fr.sakemaer.relais.shared.ui.screens.SharedChatsListPane
import fr.sakemaer.relais.shared.ui.screens.SharedChatsSearchPane
import fr.sakemaer.relais.shared.ui.components.SharedPendingAttachment
import fr.sakemaer.relais.shared.ui.screens.SharedConversationPane
import fr.sakemaer.relais.shared.ui.screens.SharedForwardPickerDialog
import fr.sakemaer.relais.shared.ui.screens.SharedImageLightboxDialog
import fr.sakemaer.relais.shared.ui.screens.SharedOnboardingPane
import fr.sakemaer.relais.shared.ui.screens.SharedTelemetryDialog
import fr.sakemaer.relais.shared.ui.shell.SharedLayoutPolicy
import fr.sakemaer.relais.shared.ui.shell.SharedMainTab
import fr.sakemaer.relais.shared.ui.shell.SharedSettingsSubRoute
import fr.sakemaer.relais.ui.navigation.RelaisOverlayDestination
import fr.sakemaer.relais.shared.ui.shell.SharedSplitDetailContent
import fr.sakemaer.relais.shared.ui.shell.SharedSplitEmptyPlaceholder
import fr.sakemaer.relais.shared.ui.shell.SharedSplitNavigationRail
import fr.sakemaer.relais.shared.ui.shell.SharedWindowMode
import fr.sakemaer.relais.shared.ui.theme.RelaisSharedTheme
import fr.sakemaer.relais.shared.ui.theme.SharedThemeMode
import fr.sakemaer.relais.shared.ui.theme.tr

@Composable
fun DesktopRootApp(controller: DesktopAppController) {
    val state by controller.state.collectAsState()
    DesktopRootContent(state = state, controller = controller)
}

@Composable
fun DesktopRootContent(
    state: DesktopUiState,
    controller: DesktopAppController,
) {
    val snackbar = remember { SnackbarHostState() }
    var forwardSource by remember { mutableStateOf<SharedMessage?>(null) }
    var videoPlayerMessage by remember { mutableStateOf<SharedMessage?>(null) }
    LaunchedEffect(state.toastMessage) {
        val m = state.toastMessage ?: return@LaunchedEffect
        snackbar.showSnackbar(m)
        controller.clearToast()
    }

    RelaisSharedTheme(themeMode = SharedThemeMode.fromCode(state.settings.themeModeCode)) {
        Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { pad ->
            Box(modifier = Modifier.fillMaxSize().padding(pad)) {
                if (!state.runtime.onboardingDone) {
                    SharedOnboardingPane(
                        initialName = state.runtime.displayName,
                        onContinue = controller::completeOnboarding,
                    )
                } else {
                    DesktopSplitShell(
                        state = state,
                        controller = controller,
                        onForwardMessage = { forwardSource = it },
                        onOpenVideo = { videoPlayerMessage = it },
                    )
                }
            }
        }

        state.telemetryDialog?.let { overview ->
            SharedTelemetryDialog(
                overview = overview,
                tileLoader = { z, x, y -> controller.media.fetchOsmTile(z, x, y) },
                onOpenExternalMap = { la, lo -> controller.platform.openUrl("https://www.openstreetmap.org/?mlat=$la&mlon=$lo#map=15/$la/$lo") },
                onDismiss = controller::dismissTelemetry,
            )
        }

        state.lightboxMessage?.let { msg ->
            SharedImageLightboxDialog(
                message = msg,
                imageLoader = controller.media::loadVaultImageBitmap,
                onSave = { m ->
                    val target = controller.platform.pickSaveFile(m.attachmentName.ifBlank { "image.jpg" }) ?: return@SharedImageLightboxDialog
                    controller.saveVaultFileTo(m, target)
                },
                onDismiss = { controller.setLightbox(null) },
            )
        }

        videoPlayerMessage?.let { msg ->
            DesktopVideoPlayerHost(
                message = msg,
                controller = controller,
                onDismiss = { videoPlayerMessage = null },
            )
        }

        forwardSource?.let { src ->
            val groupLabel = tr("forward_group_subtitle")
            val selfTitle = tr("self_note_title")
            val targets = remember(state.chats, state.archivedChats, state.trustedContacts, groupLabel, selfTitle) {
                buildList {
                    add(ForwardTarget(SharedConstants.SELF_NOTE_ID, isGroup = false, displayName = selfTitle))
                    (state.chats + state.archivedChats).filter { it.isGroup }.forEach { g ->
                        add(ForwardTarget(g.id, isGroup = true, displayName = g.title, subtitle = groupLabel))
                    }
                    state.trustedContacts.forEach { c ->
                        add(ForwardTarget(c.destHash, isGroup = false, displayName = c.displayName))
                    }
                }
            }
            val preview = remember(src) { formatSharedReplyPreview(src.kind.name, src.body, src.attachmentName) }
            SharedForwardPickerDialog(
                targets = targets,
                previewText = preview,
                onConfirm = { chosen ->
                    forwardSource = null
                    controller.forwardMessage(src.messageHash, chosen.map { it.conversationId to it.isGroup }) { count ->
                        val toast = when {
                            count <= 0 -> SharedStringsCatalog.resolve("forward_failed")
                            count == 1 -> SharedStringsCatalog.resolve("forward_sent")
                            else -> SharedStringsCatalog.format("forward_sent_count", count)
                        }
                        controller.showToast(toast)
                    }
                },
                onDismiss = { forwardSource = null },
            )
        }
    }
}

@Composable
private fun DesktopSplitShell(
    state: DesktopUiState,
    controller: DesktopAppController,
    onForwardMessage: (SharedMessage) -> Unit = {},
    onOpenVideo: (SharedMessage) -> Unit = {},
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val windowMode = SharedLayoutPolicy.resolveWindowMode(maxWidth.value.toInt()).let {
            if (it == SharedWindowMode.COMPACT) SharedWindowMode.MEDIUM_SPLIT else it
        }
        LaunchedEffect(windowMode) { controller.setWindowMode(windowMode) }
        val navState = state.navState
        val callOngoing = SharedLayoutPolicy.isCallOngoing(state.runtime.callSnapshot.state)
        val detailContent = SharedLayoutPolicy.resolveSplitDetailContent(
            windowMode, navState, state.runtime.callSnapshot.state, state.showCallInDetail,
        )
        val hasActiveConv = navState.selectedTab == SharedMainTab.MESSAGES && navState.activeConversation != null
        val showSideInspector = SharedLayoutPolicy.showInspectorBesideConversation(windowMode, navState.overlay, hasActiveConv)
        val showFullWorkspace = SharedLayoutPolicy.isFullWorkspaceOverlay(navState.overlay) && detailContent != SharedSplitDetailContent.ACTIVE_CALL
        val isSettingsWs = showFullWorkspace && SharedLayoutPolicy.isSettingsOverlay(navState.overlay)
        val isQrWs = showFullWorkspace && SharedLayoutPolicy.isQrOverlay(navState.overlay)
        val totalUnread = remember(state.chats) { state.chats.sumOf { if (it.isMuted) 0 else it.unreadCount } }

        Row(modifier = Modifier.fillMaxSize()) {
            SharedSplitNavigationRail(
                selectedTab = navState.selectedTab,
                totalUnread = totalUnread,
                missedCallsCount = state.missedCallsCount,
                hasOngoingCall = callOngoing,
                userDisplayName = state.runtime.displayName,
                userDestHex = state.runtime.lxmfDestHex,
                inboundMessageSeq = state.runtime.inboundMessageSeq,
                isSettingsSelected = isSettingsWs,
                isQrSelected = isQrWs,
                onSelectTab = controller::selectRailTab,
                onOpenQr = {
                    controller.setShowCallInDetail(false)
                    controller.updateNavState(navState.copy(overlay = RelaisOverlayDestination.Qr(1)))
                },
                onOpenSettings = {
                    controller.setShowCallInDetail(false)
                    controller.updateNavState(navState.copy(overlay = RelaisOverlayDestination.Settings(SharedSettingsSubRoute.MAIN)))
                },
            )
            VerticalDivider()
            if (!showFullWorkspace) {
                Box(modifier = Modifier.width(if (windowMode == SharedWindowMode.EXPANDED_SPLIT) 360.dp else 320.dp).fillMaxHeight()) {
                    if (navState.showSearch) {
                        SharedChatsSearchPane(
                            items = state.chats + state.archivedChats,
                            onSelectConversation = controller::openConversation,
                            onClose = { controller.updateNavState(navState.copy(showSearch = false)) },
                        )
                    } else when (navState.selectedTab) {
                        SharedMainTab.MESSAGES -> SharedChatsListPane(
                            items = state.chats,
                            connectivityBadge = state.runtime.connectivityBadge,
                            pendingRequestsCount = state.pendingRequests.size,
                            pendingGroupInvites = state.pendingGroupInvites,
                            archivedCount = state.archivedChats.size,
                            archivedUnreadCount = state.archivedChats.sumOf { it.unreadCount },
                            selectedConversationId = navState.activeConversation?.id,
                            onOpenSearch = { controller.updateNavState(navState.copy(showSearch = true)) },
                            onNewChat = { controller.updateNavState(navState.copy(overlay = RelaisOverlayDestination.ContactsPicker(forCall = false))) },
                            onOpenConversation = controller::openConversation,
                            onTogglePin = { controller.togglePref(it.id, "pinned", !it.isPinned) },
                            onToggleMute = { controller.togglePref(it.id, "muted", !it.isMuted) },
                            onToggleArchive = { controller.togglePref(it.id, "archived", !it.isArchived) },
                            onDeleteConversation = { controller.deleteConv(it.id) },
                            onOpenArchived = { controller.updateNavState(navState.copy(overlay = RelaisOverlayDestination.ArchivedChats)) },
                            onOpenRequests = { controller.updateNavState(navState.copy(overlay = RelaisOverlayDestination.Requests)) },
                            onAcceptGroupInvite = controller::acceptGroup,
                            onDeclineGroupInvite = controller::declineGroup,
                        )
                        SharedMainTab.CALLS -> SharedCallsListPane(
                            calls = state.calls,
                            connectivityBadge = state.runtime.connectivityBadge,
                            onOpenSearch = { controller.updateNavState(navState.copy(showSearch = true)) },
                            onNewCall = { controller.updateNavState(navState.copy(overlay = RelaisOverlayDestination.ContactsPicker(forCall = true))) },
                            onCallPeer = { dest, _ -> controller.startCall(dest) },
                            onOpenChat = { dest -> controller.openConversation(dest, false) },
                            callActionsEnabled = !callOngoing,
                        )
                    }
                }
                VerticalDivider()
            }
            Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                if (callOngoing && detailContent != SharedSplitDetailContent.ACTIVE_CALL) {
                    SharedActiveCallReturnBanner(
                        callerLabel = state.runtime.activeCallLabel,
                        callSnapshot = state.runtime.callSnapshot,
                        onReturnToCall = {
                            controller.updateNavState(navState.copy(overlay = RelaisOverlayDestination.None))
                            controller.setShowCallInDetail(true)
                        },
                        onHangup = controller::hangupCall,
                    )
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    val activeConv = navState.activeConversation
                    val keepMounted = activeConv != null && (
                        detailContent == SharedSplitDetailContent.CONVERSATION ||
                            detailContent == SharedSplitDetailContent.ACTIVE_CALL
                        )
                    if (keepMounted) {
                        val conv = activeConv!!
                        val convKey = conv.id.lowercase()
                        val convItem = state.chats.plus(state.archivedChats).firstOrNull { it.id.equals(conv.id, true) }
                        val isSelf = conv.id == SharedConstants.SELF_NOTE_ID
                        val snapshotMatches = state.activeConversationId.equals(conv.id, true)
                        val peerSupportsReadReceipts = !conv.isGroup && !isSelf && (state.trustedContacts.firstOrNull { it.destHash.equals(conv.id, true) }?.supportsReadReceipts == true)
                        val route = if (!conv.isGroup && !isSelf && snapshotMatches) state.activePeerRoute else null
                        val routeText = route?.let { r ->
                            val kindLabel = when (r.transportKind) {
                                PeerTransportKind.LOCAL -> tr("route_transport_local")
                                PeerTransportKind.INTERNET -> tr("route_transport_internet")
                                PeerTransportKind.BLE -> tr("route_transport_ble")
                                PeerTransportKind.LORA -> tr("route_transport_lora")
                                PeerTransportKind.OTHER -> tr("route_transport_other")
                            }
                            if (r.hops <= 1) tr("conv_route_single_hop", kindLabel) else tr("conv_route_multi_hops", kindLabel, r.hops)
                        }
                        val routeColor = if (route?.transportKind == PeerTransportKind.LOCAL) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        val convTitle = ConversationHeaderTitlePolicy.resolveTitle(
                            conversationId = conv.id,
                            isSelfNote = isSelf,
                            selfNoteLabel = tr("self_note_title"),
                            resolvedName = if (conv.isGroup) convItem?.title else state.trustedContacts.firstOrNull { it.destHash.equals(conv.id, true) }?.displayName ?: convItem?.title,
                            initialTitle = convItem?.title,
                            isLoaded = snapshotMatches || state.chats.isNotEmpty() || state.trustedContacts.isNotEmpty(),
                        )
                        val contactIdHash = remember(conv.id, state.trustedContacts, state.pendingContacts, state.blockedContacts) {
                            (state.trustedContacts + state.pendingContacts + state.blockedContacts)
                                .firstOrNull { it.destHash.equals(conv.id, true) }?.identityHash.orEmpty()
                        }
                        val convCalls = remember(conv.id, conv.isGroup, isSelf, contactIdHash, state.calls) {
                            state.calls.filter {
                                ConversationTimelinePolicy.matchesConversation(
                                    conv.id, conv.isGroup, isSelf, contactIdHash, it.peerDestHash, it.peerIdentityHash,
                                )
                            }.map { ConversationCallEvent(it.id, it.direction, it.startedAtMs, it.durationSec, it.hasVideo) }
                        }
                        key(conv.id, conv.isGroup) {
                            SharedConversationPane(
                                conversationId = conv.id,
                                title = convTitle,
                                isGroup = conv.isGroup,
                                isSelfNote = isSelf,
                                routeSummary = routeText,
                                routeSummaryColor = routeColor,
                                isSharingLiveLocation = false,
                                messages = if (snapshotMatches) state.activeMessages else emptyList(),
                                callEvents = if (snapshotMatches) convCalls else emptyList(),
                                myDestHash = state.runtime.lxmfDestHex,
                                peerSupportsReadReceipts = peerSupportsReadReceipts,
                                senderNameResolver = controller::resolveSenderName,
                                typingSummary = if (snapshotMatches) state.activeTypingSummary else null,
                                playingMessageHash = state.playingMessageHash,
                                isRecordingVoice = state.isRecordingVoice,
                                imageLoader = controller.media::loadVaultImageBitmap,
                                videoThumbLoader = controller.media::loadVaultVideoThumbnailBitmap,
                                cachedVideoThumbLoader = controller.media::getCachedVideoThumbnailBitmap,
                                onStartCall = if (!conv.isGroup && !isSelf) { { controller.startCall(conv.id) } } else null,
                                onStartVideoCall = if (!conv.isGroup && !isSelf) { { controller.startCall(conv.id, withVideo = true) } } else null,
                                callActionsEnabled = !callOngoing,
                                onOpenInfo = {
                                    controller.updateNavState(SharedLayoutPolicy.toggleHeaderInfo(navState, conv.id, conv.isGroup, isSelf, windowMode))
                                },
                                onSendText = { txt, rep -> controller.sendText(conv.id, conv.isGroup, txt, rep) },
                                onTypingChanged = { active -> if (!isSelf && !conv.isGroup) controller.sendTyping(conv.id, active) },
                                onAttachFile = { controller.platform.pickOpenFile("Attach file or image")?.let { controller.stageFile(conv.id, conv.isGroup, it) } },
                                onToggleVoiceRecord = { controller.toggleVoiceRecord(conv.id, conv.isGroup) },
                                onToggleVoicePlay = controller::toggleVoicePlay,
                                onOpenImage = { controller.setLightbox(it) },
                                onOpenAttachment = { m ->
                                    if (m.kind == SharedMessageKind.VIDEO) onOpenVideo(m)
                                    else controller.openVaultFileExternally(m)
                                },
                                onSaveAttachment = { m ->
                                    controller.platform.pickSaveFile(m.attachmentName.ifBlank { "file" })?.let { controller.saveVaultFileTo(m, it) }
                                },
                                onOpenLocation = { controller.openTelemetry(conv.id) },
                                onAddSharedContact = { m -> controller.addSharedContactFromMetadata(m.metadataJson) },
                                onReact = controller::toggleReaction,
                                onCopyText = { controller.platform.copyToClipboard(it); controller.showToast("Copied") },
                                onDeleteMessage = controller::deleteMessage,
                                uploadProgressByMessage = state.uploadProgressByMessage,
                                onCancelUpload = controller::cancelUpload,
                                onRetryMessage = controller::retryMessage,
                                onForwardMessage = onForwardMessage,
                                onOpenUrl = { controller.platform.openUrl(it) },
                                draft = state.draftsByConversation[convKey].orEmpty(),
                                onDraftChange = { controller.updateDraft(conv.id, it) },
                                replyTarget = state.replyTargetsByConversation[convKey],
                                onReplyTargetChange = { controller.setReplyTarget(conv.id, it) },
                                loraMediaFallbackReason = if (snapshotMatches) state.activeMediaProfile.fallbackReason else fr.sakemaer.relais.features.media.domain.MediaFallbackReason.NONE,
                                pendingAttachment = state.pendingAttachmentsByConversation[convKey]?.let { SharedPendingAttachment(it.display, it.previewBitmap) },
                                isPreparingMedia = convKey in state.preparingMediaConversations,
                                onRemovePendingAttachment = { controller.clearPendingAttachment(conv.id) },
                            )
                        }
                    }
                    when (detailContent) {
                        SharedSplitDetailContent.ACTIVE_CALL -> DesktopCallDetailHost(state = state, controller = controller)
                        SharedSplitDetailContent.GLOBAL_OVERLAY,
                        SharedSplitDetailContent.INSPECTOR_ONLY,
                        -> DesktopOverlayPane(state = state, controller = controller, isSideInspector = false, onOpenVideo = onOpenVideo)
                        SharedSplitDetailContent.CONVERSATION -> Unit
                        SharedSplitDetailContent.EMPTY_PLACEHOLDER -> SharedSplitEmptyPlaceholder(
                            selectedTab = navState.selectedTab,
                            inboundMessageSeq = state.runtime.inboundMessageSeq,
                            onPrimaryAction = {
                                controller.updateNavState(navState.copy(overlay = RelaisOverlayDestination.ContactsPicker(navState.selectedTab == SharedMainTab.CALLS)))
                            },
                        )
                    }
                }
            }
            if (showSideInspector) {
                VerticalDivider()
                Box(modifier = Modifier.width(360.dp).fillMaxHeight()) {
                    DesktopOverlayPane(state = state, controller = controller, isSideInspector = true, onOpenVideo = onOpenVideo)
                }
            }
        }
    }
}
