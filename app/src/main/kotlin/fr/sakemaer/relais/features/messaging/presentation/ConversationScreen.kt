package fr.sakemaer.relais.features.messaging.presentation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.calls.domain.CallHistoryRecordPolicy
import fr.sakemaer.relais.features.media.domain.EffectiveMediaProfile
import fr.sakemaer.relais.features.media.domain.MediaQualityMode
import fr.sakemaer.relais.features.media.domain.MediaQualityPolicy
import fr.sakemaer.relais.features.media.domain.repository.AttachmentContentReader
import fr.sakemaer.relais.features.media.presentation.RelaisImageLightboxHost
import fr.sakemaer.relais.features.media.presentation.VideoPlayerDialog
import fr.sakemaer.relais.features.media.presentation.VoiceNotePlayerController
import fr.sakemaer.relais.features.messaging.domain.ConversationCallEvent
import fr.sakemaer.relais.features.messaging.domain.ConversationDateHeaderPolicy
import fr.sakemaer.relais.features.messaging.domain.ConversationMessageSearchPolicy
import fr.sakemaer.relais.features.messaging.domain.ConversationTimelineEntry
import fr.sakemaer.relais.features.messaging.domain.ConversationTimelinePolicy
import fr.sakemaer.relais.features.messaging.domain.MessageForwardPolicy
import fr.sakemaer.relais.features.messaging.domain.MessageUploadPolicy
import fr.sakemaer.relais.features.messaging.domain.PendingAttachmentPolicy
import fr.sakemaer.relais.features.messaging.domain.ReplyJumpPolicy
import fr.sakemaer.relais.features.messaging.domain.TypingIndicatorPolicy
import fr.sakemaer.relais.features.messaging.domain.model.ConversationTypingSummary
import fr.sakemaer.relais.features.messaging.domain.model.MessageContentKind
import fr.sakemaer.relais.features.messaging.domain.model.MessageDeliveryStatus
import fr.sakemaer.relais.features.messaging.domain.model.MessageModel
import fr.sakemaer.relais.features.messaging.domain.model.MessageReactionModel
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo
import fr.sakemaer.relais.features.messaging.domain.model.PeerTransportKind
import fr.sakemaer.relais.features.messaging.domain.model.TypingKind
import fr.sakemaer.relais.shared.ui.components.SharedConversationActiveCallBanner
import fr.sakemaer.relais.shared.ui.components.SharedConversationAutoScrollEffect
import fr.sakemaer.relais.shared.ui.components.SharedConversationCallBannerState
import fr.sakemaer.relais.shared.ui.components.SharedConversationCallEventRow
import fr.sakemaer.relais.shared.ui.components.SharedConversationDateDividerRow
import fr.sakemaer.relais.shared.ui.components.SharedConversationFloatingDatePill
import fr.sakemaer.relais.shared.ui.components.SharedConversationHeader
import fr.sakemaer.relais.shared.ui.components.SharedConversationSearchTopBar
import fr.sakemaer.relais.shared.ui.components.SharedDestructiveConfirmDialog
import fr.sakemaer.relais.shared.ui.components.SharedLoraMediaConstraintsDialog
import fr.sakemaer.relais.shared.ui.components.SharedPendingAttachment
import fr.sakemaer.relais.shared.ui.components.formatConversationDateLabel
import fr.sakemaer.relais.shared.ui.components.formatSharedReplyPreview
import fr.sakemaer.relais.shared.ui.components.localCalendarDayOf
import fr.sakemaer.relais.ui.navigation.relaisSharedAvatar
import fr.sakemaer.relais.ui.navigation.relaisSharedTitle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationScreen(
    conversationId: String,
    title: String,
    isGroup: Boolean,
    myDestHash: String,
    messages: List<MessageModel>,
    callEvents: List<ConversationCallEvent> = emptyList(),
    reactionsByMessage: Map<String, List<MessageReactionModel>>,
    uploadProgressByMessage: Map<String, Float?> = emptyMap(),
    senderNames: Map<String, String>,
    trustedDests: Set<String>,
    isSharingLiveLocation: Boolean = false,
    isPreparingMedia: Boolean,
    isRecordingVoice: Boolean,
    peerSupportsReadReceipts: Boolean = false,
    isSelfNote: Boolean = false,
    peerRoute: PeerRouteInfo? = null,
    effectiveMediaProfile: EffectiveMediaProfile = MediaQualityPolicy.resolveProfile(MediaQualityMode.AUTO, null, emptyList()),
    typingSummary: ConversationTypingSummary? = null,
    attachmentReader: AttachmentContentReader,
    onLocalTypingActivity: (TypingKind?) -> Unit = {},
    onSendText: (body: String, replyToHash: String, replyQuote: String) -> Unit,
    onToggleReaction: (targetHash: String, emoji: String, currentlyMine: Boolean) -> Unit,
    onStartVoiceRecord: () -> Unit,
    onStopVoiceRecord: (cancelled: Boolean) -> Unit,
    onPickPhotoOrVideo: () -> Unit,
    onTakePhoto: () -> Unit,
    onPickFile: () -> Unit,
    onOpenLocationPicker: () -> Unit,
    onOpenShareContactPicker: () -> Unit,
    onOpenLocationViewer: (lat: Double, lon: Double, isLive: Boolean) -> Unit,
    onAddSharedContact: (destHash: String, name: String, pk: String) -> Unit,
    onSaveMediaToDevice: (MessageModel) -> Unit,
    onOpenFile: (MessageModel) -> Unit = onSaveMediaToDevice,
    onDeleteMessage: (MessageModel) -> Unit,
    onCopyText: (String) -> Unit,
    onOpenUrl: (String) -> Unit = {},
    onStartCall: (() -> Unit)?,
    onStartVideoCall: (() -> Unit)? = null,
    callActionsEnabled: Boolean = true,
    activeCallBanner: SharedConversationCallBannerState? = null,
    onOpenHeaderInfo: () -> Unit,
    onBack: () -> Unit,
    showBackButton: Boolean = true,
        onCancelUpload: (MessageModel) -> Unit = {},
    onRetryMessage: (MessageModel) -> Unit = {},
    onForwardMessage: (MessageModel) -> Unit = {},
    draft: String? = null,
    onDraftChange: ((String) -> Unit)? = null,
    pendingAttachment: SharedPendingAttachment? = null,
    onRemovePendingAttachment: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val searchListState = rememberLazyListState()
    val voicePlayer = remember(attachmentReader, context) { VoiceNotePlayerController(context, attachmentReader, scope) }
    val messagesByHash = remember(messages) { messages.associateBy { it.messageHash.trim().lowercase() } }
    val baseTimeline = remember(messages, callEvents) {
        ConversationTimelinePolicy.buildReversedTimeline(messages, callEvents, { it.messageHash }, { it.timestampMs })
    }
    val timelineEntries = remember(baseTimeline) {
        ConversationDateHeaderPolicy.withDayDividers(baseTimeline, ::localCalendarDayOf)
    }
    val timelineKeys = remember(timelineEntries) { timelineEntries.mapTo(HashSet()) { it.itemKey } }
    val todayLabel = stringResource(R.string.date_today)
    val yesterdayLabel = stringResource(R.string.date_yesterday)
    val currentTodayDay = remember(timelineEntries.size) { localCalendarDayOf(System.currentTimeMillis()) }

    var localDraft by remember(conversationId) { mutableStateOf("") }
    val currentDraft = draft ?: localDraft
    val setDraft: (String) -> Unit = onDraftChange ?: { localDraft = it }
    var replyTarget by remember(conversationId) { mutableStateOf<MessageModel?>(null) }
    var selectedMessage by remember(conversationId) { mutableStateOf<MessageModel?>(null) }
    var showAttachSheet by remember(conversationId) { mutableStateOf(false) }
    var showLoraMediaHelp by remember(conversationId) { mutableStateOf(false) }
    var lightboxMsg by remember(conversationId) { mutableStateOf<MessageModel?>(null) }
    var videoMsg by remember(conversationId) { mutableStateOf<MessageModel?>(null) }
    var infoMsg by remember(conversationId) { mutableStateOf<MessageModel?>(null) }
    var pendingDeleteMsg by remember(conversationId) { mutableStateOf<MessageModel?>(null) }
    var highlightedMessageHash by remember(conversationId) { mutableStateOf<String?>(null) }
    var highlightNonce by remember(conversationId) { mutableStateOf(0) }
    var isSearchActive by remember(conversationId) { mutableStateOf(false) }
    var searchQuery by remember(conversationId) { mutableStateOf("") }
    var pendingJumpMessageHash by remember(conversationId) { mutableStateOf<String?>(null) }
    val searchMatchCount = remember(messages, searchQuery, isGroup, senderNames, isSearchActive) {
        if (!isSearchActive) 0
        else ConversationMessageSearchPolicy.filterMessages(
            messages, searchQuery, { it.body }, { it.attachmentName },
            { m -> if (isGroup && !m.outgoing) senderNames[m.senderDestHash.lowercase()] ?: m.senderDestHash.take(8) else null },
            ::extractContactCardName,
        ).size
    }
    BackHandler(enabled = isSearchActive) { isSearchActive = false; searchQuery = "" }
    LaunchedEffect(highlightedMessageHash, highlightNonce) {
        if (highlightedMessageHash != null) { delay(1400L); highlightedMessageHash = null }
    }
    LaunchedEffect(isSearchActive, pendingJumpMessageHash, timelineEntries) {
        val targetHash = pendingJumpMessageHash ?: return@LaunchedEffect
        if (isSearchActive) return@LaunchedEffect
        val targetIdx = ConversationMessageSearchPolicy.findMessageLazyIndex(
            timelineEntries, targetHash, hasLeadingItem = typingSummary != null,
        ) { (it as? ConversationTimelineEntry.Message)?.message?.messageHash }
        pendingJumpMessageHash = null
        if (targetIdx != null) { highlightedMessageHash = targetHash; highlightNonce++; listState.scrollToItem(targetIdx) }
    }
    LaunchedEffect(isRecordingVoice) {
        while (isRecordingVoice) {
            delay(TypingIndicatorPolicy.SEND_THROTTLE_MS)
            if (isRecordingVoice) onLocalTypingActivity(TypingKind.VOICE)
        }
    }

    val topEntry = timelineEntries.firstOrNull()
    val lastTopMessageHash = remember(conversationId, topEntry?.itemKey) { topEntry?.itemKey }
    val newestIsOutgoing = when (topEntry) {
        is ConversationTimelineEntry.Message -> topEntry.message.outgoing
        is ConversationTimelineEntry.Call -> topEntry.call.direction == CallHistoryRecordPolicy.DIR_OUTGOING
        is ConversationTimelineEntry.DateDivider, null -> false
    }
    SharedConversationAutoScrollEffect(
        conversationKey = conversationId, listState = listState, newestMessageHash = lastTopMessageHash,
        newestMessageIsOutgoing = newestIsOutgoing, knownMessageHashes = timelineKeys, hasTypingIndicator = typingSummary != null,
    )

    RelaisImageLightboxHost(
        activeMessage = lightboxMsg,
        attachmentReader = attachmentReader,
        onSaveToDevice = onSaveMediaToDevice,
        onDismiss = { lightboxMsg = null },
    ) {
        Scaffold(
            topBar = {
                if (isSearchActive) {
                    SharedConversationSearchTopBar(query = searchQuery, matchCount = searchMatchCount, onQueryChange = { searchQuery = it }, onClose = { isSearchActive = false; searchQuery = "" })
                } else {
                    TopAppBar(
                        title = {
                            val routeText = if (!isGroup && !isSelfNote && peerRoute != null) {
                                val transportLabel = stringResource(when (peerRoute.transportKind) {
                                    PeerTransportKind.LOCAL -> R.string.route_transport_local
                                    PeerTransportKind.INTERNET -> R.string.route_transport_internet
                                    PeerTransportKind.BLE -> R.string.route_transport_ble
                                    PeerTransportKind.LORA -> R.string.route_transport_lora
                                    PeerTransportKind.OTHER -> R.string.route_transport_other
                                })
                                if (peerRoute.hops <= 1) stringResource(R.string.conv_route_single_hop, transportLabel)
                                else stringResource(R.string.conv_route_multi_hops, transportLabel, peerRoute.hops)
                            } else null
                            val routeColor = if (peerRoute?.transportKind == PeerTransportKind.LOCAL) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            SharedConversationHeader(
                                conversationId = conversationId, title = title, isSelfNote = isSelfNote,
                                isSharingLiveLocation = isSharingLiveLocation, liveLocationContentDescription = stringResource(R.string.location_sharing_badge_cd),
                                routeSummary = routeText, routeSummaryColor = routeColor, avatarSize = 36.dp, onClick = onOpenHeaderInfo,
                                avatarModifier = Modifier.relaisSharedAvatar(conversationId), titleModifier = Modifier.relaisSharedTitle(conversationId),
                            )
                        },
                        navigationIcon = {
                            if (showBackButton) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_close)) }
                        },
                        actions = {
                            if (onStartCall != null && !isGroup) IconButton(onClick = onStartCall, enabled = callActionsEnabled) { Icon(Icons.Default.Call, contentDescription = stringResource(R.string.contact_call)) }
                            if (onStartVideoCall != null && !isGroup) IconButton(onClick = onStartVideoCall, enabled = callActionsEnabled) { Icon(Icons.Default.Videocam, contentDescription = stringResource(R.string.calls_video_call)) }
                            IconButton(onClick = { isSearchActive = true }) { Icon(Icons.Default.Search, contentDescription = stringResource(R.string.action_search)) }
                        },
                    )
                }
            },
            bottomBar = {
                if (!isSearchActive) ComposerBar(
                    draft = currentDraft, replyTarget = replyTarget, isPreparingMedia = isPreparingMedia, isRecordingVoice = isRecordingVoice,
                    onDraftChange = { newText -> setDraft(newText); onLocalTypingActivity(if (newText.isNotBlank()) TypingKind.TEXT else null) },
                    onCancelReply = { replyTarget = null }, onOpenAttachPicker = { showAttachSheet = true },
                    onSendText = {
                        if (PendingAttachmentPolicy.canSendComposer(currentDraft, pendingAttachment != null)) {
                            val rt = replyTarget
                            onSendText(PendingAttachmentPolicy.resolveCaptionToSend(currentDraft), rt?.messageHash.orEmpty(), rt?.let { formatSharedReplyPreview(it.messageKind.name, it.body, it.attachmentName) }.orEmpty())
                            setDraft(""); replyTarget = null
                        }
                    },
                    onStartVoiceRecord = onStartVoiceRecord, onStopVoiceRecord = onStopVoiceRecord,
                    attachmentReader = attachmentReader, pendingAttachment = pendingAttachment, onRemovePendingAttachment = onRemovePendingAttachment,
                )
            },
        ) { innerPadding ->
            Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                if (activeCallBanner != null) SharedConversationActiveCallBanner(state = activeCallBanner)
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (isSearchActive) {
                        ConversationSearchView(
                            listState = searchListState, messages = messages, searchQuery = searchQuery, isGroup = isGroup,
                            title = title, myDestHash = myDestHash, senderNames = senderNames, trustedDests = trustedDests,
                            reactionsByMessage = reactionsByMessage, messagesByHash = messagesByHash, attachmentReader = attachmentReader,
                            currentTodayDay = currentTodayDay, todayLabel = todayLabel, yesterdayLabel = yesterdayLabel,
                            onSelectMessage = { msg -> pendingJumpMessageHash = msg.messageHash; isSearchActive = false; searchQuery = "" },
                        )
                    } else {
                        LazyColumn(
                    state = listState, reverseLayout = true, contentPadding = PaddingValues(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxSize(),
                ) {
                    if (typingSummary != null) {
                        item(key = "typing_indicator") { TypingIndicatorBubble(summary = typingSummary) }
                    }
                    items(timelineEntries, key = { it.itemKey }) { entry ->
                        when (entry) {
                            is ConversationTimelineEntry.DateDivider -> SharedConversationDateDividerRow(
                                label = formatConversationDateLabel(entry.day, currentTodayDay, todayLabel, yesterdayLabel),
                            )
                            is ConversationTimelineEntry.Call -> SharedConversationCallEventRow(call = entry.call)
                            is ConversationTimelineEntry.Message -> {
                                val msg = entry.message
                                val senderKey = msg.senderDestHash.lowercase()
                                val senderName = if (isGroup && !msg.outgoing) senderNames[senderKey] ?: senderKey.take(8) else null
                                val isUnknownMember = isGroup && !msg.outgoing && senderKey !in trustedDests
                                val quotedMsg = msg.replyToHash.trim().lowercase().takeIf { it.isNotEmpty() }?.let { messagesByHash[it] }
                                MessageBubble(
                                    message = msg, peerLabel = title, senderDisplayName = senderName,
                                    isUnknownGroupMember = isUnknownMember, myDestHash = myDestHash,
                                    reactions = reactionsByMessage[msg.messageHash].orEmpty(),
                                    isUploading = msg.messageHash in uploadProgressByMessage,
                                    uploadProgress = uploadProgressByMessage[msg.messageHash],
                                    attachmentReader = attachmentReader,
                                    isPlayingAudio = voicePlayer.playingMessageHash == msg.messageHash,
                                    isContactAlreadyAdded = { dest -> dest.lowercase() in trustedDests },
                                    onLongPress = { selectedMessage = it }, onToggleReaction = onToggleReaction,
                                    onOpenImage = { lightboxMsg = it }, onOpenVideo = { videoMsg = it },
                                    onToggleVoicePlay = { m ->
                                        if (m.attachmentPath.isNotBlank()) voicePlayer.togglePlay(m.messageHash, m.attachmentPath, m.attachmentMime, m.attachmentName)
                                    },
                                    onSaveOrOpenFile = { onOpenFile(it) }, onOpenLocation = onOpenLocationViewer,
                                    onAddSharedContact = onAddSharedContact, onOpenUrl = onOpenUrl,
                                    quotedMessage = quotedMsg,
                                    isPlayingQuotedAudio = quotedMsg != null && voicePlayer.playingMessageHash == quotedMsg.messageHash,
                                    isHighlighted = highlightedMessageHash == msg.messageHash,
                                    onJumpToReply = { replyHash, replyQuote ->
                                        val hasLeading = typingSummary != null
                                        val targetIdx = ReplyJumpPolicy.findTargetLazyIndex(
                                            messages = timelineEntries, replyToHash = replyHash, replyQuote = replyQuote,
                                            excludeHash = msg.messageHash, hasLeadingItem = hasLeading,
                                            hashOf = { e -> if (e is ConversationTimelineEntry.Message) e.message.messageHash else e.itemKey },
                                            bodyOf = { e -> if (e is ConversationTimelineEntry.Message) e.message.body else "" },
                                            attachmentNameOf = { e -> if (e is ConversationTimelineEntry.Message) e.message.attachmentName else "" },
                                        ) ?: return@MessageBubble
                                        val listIdx = if (hasLeading) targetIdx - 1 else targetIdx
                                        highlightedMessageHash = (timelineEntries.getOrNull(listIdx) as? ConversationTimelineEntry.Message)?.message?.messageHash
                                        highlightNonce++
                                        scope.launch { listState.animateScrollToItem(targetIdx) }
                                    },
                                    onSwipeReply = { replyTarget = it }, onCancelUpload = onCancelUpload,
                                )
                            }
                        }
                    }
                }
                SharedConversationFloatingDatePill(
                    conversationKey = conversationId, listState = listState, entries = timelineEntries,
                    hasLeadingItem = typingSummary != null, todayLabel = todayLabel, yesterdayLabel = yesterdayLabel,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
                )
                    }
                }
            }
        }
    }

    if (showAttachSheet) {
        AttachmentPickerSheet(
            onPickPhotoOrVideo = onPickPhotoOrVideo, onTakePhoto = onTakePhoto, onPickFile = onPickFile,
            onShareLocation = onOpenLocationPicker, onShareContact = onOpenShareContactPicker,
            onDismiss = { showAttachSheet = false },
            loraFallbackReason = effectiveMediaProfile.fallbackReason, onShowLoraHelp = { showLoraMediaHelp = true },
        )
    }

    if (showLoraMediaHelp) SharedLoraMediaConstraintsDialog(effectiveMediaProfile.fallbackReason) { showLoraMediaHelp = false }

    selectedMessage?.let { msg ->
        MessageActionsSheet(
            message = msg, myDestHash = myDestHash, reactions = reactionsByMessage[msg.messageHash].orEmpty(),
            onToggleReaction = { emoji, mine -> onToggleReaction(msg.messageHash, emoji, mine) },
            onRetry = if (MessageUploadPolicy.canRetryFailedMessage(msg.outgoing, msg.deliveryStatus == MessageDeliveryStatus.FAILED)) { { onRetryMessage(msg) } } else null,
            onReply = { replyTarget = msg },
            onForward = if (MessageForwardPolicy.canForward(msg.messageKind.name, msg.body, msg.attachmentPath, msg.metadataJson)) { { onForwardMessage(msg) } } else null,
            onCopy = { onCopyText(msg.body) },
            onSave = if (msg.attachmentPath.isNotBlank() && msg.messageKind != MessageContentKind.AUDIO) { { onSaveMediaToDevice(msg) } } else null,
            onInfo = { infoMsg = msg }, onDelete = { pendingDeleteMsg = msg }, onDismiss = { selectedMessage = null },
        )
    }

    pendingDeleteMsg?.let { toDelete ->
        SharedDestructiveConfirmDialog(
            title = stringResource(R.string.msg_delete_confirm_title), body = stringResource(R.string.msg_delete_confirm_body),
            confirmLabel = stringResource(R.string.action_delete), cancelLabel = stringResource(R.string.action_cancel),
            onConfirm = { pendingDeleteMsg = null; onDeleteMessage(toDelete) }, onDismiss = { pendingDeleteMsg = null },
        )
    }

    infoMsg?.let { snapshot ->
        val liveMsg = messages.firstOrNull { it.messageHash == snapshot.messageHash } ?: snapshot
        MessageInfoDialog(liveMsg, title, myDestHash, reactionsByMessage[liveMsg.messageHash].orEmpty(), senderNames, peerSupportsReadReceipts, onCopyText) { infoMsg = null }
    }

    videoMsg?.let { vidMsg ->
        VideoPlayerDialog(vidMsg.attachmentPath, attachmentReader, vidMsg.attachmentName, { onSaveMediaToDevice(vidMsg) }) { videoMsg = null }
    }
}
