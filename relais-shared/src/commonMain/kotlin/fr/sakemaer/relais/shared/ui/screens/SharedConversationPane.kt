package fr.sakemaer.relais.shared.ui.screens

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.features.calls.domain.CallHistoryRecordPolicy
import fr.sakemaer.relais.features.media.domain.MediaFallbackReason
import fr.sakemaer.relais.features.messaging.domain.ConversationCallEvent
import fr.sakemaer.relais.features.messaging.domain.ConversationDateHeaderPolicy
import fr.sakemaer.relais.features.messaging.domain.ConversationMessageSearchPolicy
import fr.sakemaer.relais.features.messaging.domain.ConversationTimelineEntry
import fr.sakemaer.relais.features.messaging.domain.ConversationTimelinePolicy
import fr.sakemaer.relais.features.messaging.domain.PendingAttachmentPolicy
import fr.sakemaer.relais.features.messaging.domain.ReplyJumpPolicy
import fr.sakemaer.relais.features.messaging.domain.model.ConversationTypingSummary
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedTypingActivity
import fr.sakemaer.relais.shared.core.SharedTypingSummary
import fr.sakemaer.relais.shared.ui.components.SharedConversationActiveCallBanner
import fr.sakemaer.relais.shared.ui.components.SharedConversationAutoScrollEffect
import fr.sakemaer.relais.shared.ui.components.SharedConversationCallBannerState
import fr.sakemaer.relais.shared.ui.components.SharedConversationCallEventRow
import fr.sakemaer.relais.shared.ui.components.SharedConversationDateDividerRow
import fr.sakemaer.relais.shared.ui.components.SharedConversationFloatingDatePill
import fr.sakemaer.relais.shared.ui.components.SharedConversationHeader
import fr.sakemaer.relais.shared.ui.components.SharedConversationSearchTopBar
import fr.sakemaer.relais.shared.ui.components.SharedDestructiveConfirmDialog
import fr.sakemaer.relais.shared.ui.components.SharedEmptyState
import fr.sakemaer.relais.shared.ui.components.SharedLoraMediaConstraintsDialog
import fr.sakemaer.relais.shared.ui.components.SharedPendingAttachment
import fr.sakemaer.relais.shared.ui.components.SharedTypingIndicatorBubble
import fr.sakemaer.relais.shared.ui.components.formatConversationDateLabel
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.components.localCalendarDayOf
import fr.sakemaer.relais.shared.ui.components.sharedReplyPreviewText
import fr.sakemaer.relais.shared.ui.theme.tr
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedConversationPane(
    conversationId: String,
    title: String,
    isGroup: Boolean,
    isSelfNote: Boolean,
    routeSummary: String?,
    routeSummaryColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    isSharingLiveLocation: Boolean,
    messages: List<SharedMessage>,
    myDestHash: String = "",
    peerSupportsReadReceipts: Boolean = false,
    senderNameResolver: (String) -> String,
    typingSummary: SharedTypingSummary?,
    playingMessageHash: String?,
    isRecordingVoice: Boolean,
    imageLoader: (String) -> ImageBitmap?,
    onStartCall: (() -> Unit)?,
    onStartVideoCall: (() -> Unit)? = null,
    onOpenInfo: () -> Unit,
    onSendText: (body: String, replyTo: SharedMessage?) -> Unit,
    onTypingChanged: (Boolean) -> Unit,
    onAttachFile: () -> Unit,
    onToggleVoiceRecord: () -> Unit,
    onToggleVoicePlay: (SharedMessage) -> Unit,
    onOpenImage: (SharedMessage) -> Unit,
    onOpenAttachment: (SharedMessage) -> Unit,
    onSaveAttachment: (SharedMessage) -> Unit,
    onOpenLocation: (SharedMessage) -> Unit,
    onAddSharedContact: (SharedMessage) -> Unit,
    onReact: (SharedMessage, String) -> Unit,
    onCopyText: (String) -> Unit,
    onDeleteMessage: (SharedMessage) -> Unit,
    uploadProgressByMessage: Map<String, Float?> = emptyMap(),
    onCancelUpload: (SharedMessage) -> Unit = {},
    onRetryMessage: (SharedMessage) -> Unit = {},
    onForwardMessage: ((SharedMessage) -> Unit)? = null,
    onOpenUrl: (String) -> Unit = {},
    videoThumbLoader: ((String) -> ImageBitmap?)? = null,
    cachedVideoThumbLoader: ((String) -> ImageBitmap?)? = null,
    draft: String? = null,
    onDraftChange: ((String) -> Unit)? = null,
    replyTarget: SharedMessage? = null,
    onReplyTargetChange: ((SharedMessage?) -> Unit)? = null,
    loraMediaFallbackReason: MediaFallbackReason = MediaFallbackReason.NONE,
    pendingAttachment: SharedPendingAttachment? = null,
    isPreparingMedia: Boolean = false,
    onRemovePendingAttachment: () -> Unit = {},
    callEvents: List<ConversationCallEvent> = emptyList(),
    callActionsEnabled: Boolean = true,
    activeCallBanner: SharedConversationCallBannerState? = null,
) {
    var localDraft by remember(conversationId) { mutableStateOf("") }
    var localReplyTarget by remember(conversationId) { mutableStateOf<SharedMessage?>(null) }
    val currentDraft = draft ?: localDraft
    val setDraft: (String) -> Unit = onDraftChange ?: { localDraft = it }
    val currentReplyTarget = if (onReplyTargetChange != null) replyTarget else localReplyTarget
    val setReplyTarget: (SharedMessage?) -> Unit = onReplyTargetChange ?: { localReplyTarget = it }
    var infoMessage by remember(conversationId) { mutableStateOf<SharedMessage?>(null) }
    var deleteConfirmMessage by remember(conversationId) { mutableStateOf<SharedMessage?>(null) }
    var showLoraMediaHelp by remember(conversationId) { mutableStateOf(false) }
    var highlightedMessageHash by remember(conversationId) { mutableStateOf<String?>(null) }
    var highlightNonce by remember(conversationId) { mutableStateOf(0) }
    var isSearchActive by remember(conversationId) { mutableStateOf(false) }
    var searchQuery by remember(conversationId) { mutableStateOf("") }
    var pendingJumpMessageHash by remember(conversationId) { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val searchListState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val displayMessages = remember(messages) { messages.asReversed() }
    val messagesByHash = remember(messages) { messages.associateBy { it.messageHash.trim().lowercase() } }
    val baseTimeline = remember(displayMessages, callEvents) {
        ConversationTimelinePolicy.buildReversedTimeline(displayMessages, callEvents, { it.messageHash }, { it.timestampMs })
    }
    val timelineEntries = remember(baseTimeline) {
        ConversationDateHeaderPolicy.withDayDividers(baseTimeline, ::localCalendarDayOf)
    }
    val filteredSearchMessages = remember(displayMessages, searchQuery, isGroup, senderNameResolver) {
        ConversationMessageSearchPolicy.filterMessages(
            messages = displayMessages, rawQuery = searchQuery,
            bodyOf = { it.body }, attachmentNameOf = { it.attachmentName },
            senderNameOf = { m -> if (isGroup && !m.outgoing) senderNameResolver(m.senderDestHash) else null },
        )
    }
    val searchEntries = remember(filteredSearchMessages, isSearchActive) {
        if (!isSearchActive) emptyList()
        else ConversationDateHeaderPolicy.withDayDividers(
            ConversationTimelinePolicy.buildReversedTimeline(filteredSearchMessages, emptyList(), { it.messageHash }, { it.timestampMs }),
            ::localCalendarDayOf,
        )
    }
    val timelineKeys = remember(timelineEntries) { timelineEntries.mapTo(HashSet()) { it.itemKey } }
    val todayLabel = tr("date_today")
    val yesterdayLabel = tr("date_yesterday")
    val currentTodayDay = remember(timelineEntries.size) { localCalendarDayOf(System.currentTimeMillis()) }

    LaunchedEffect(highlightedMessageHash, highlightNonce) {
        if (highlightedMessageHash != null) { delay(1400L); highlightedMessageHash = null }
    }
    LaunchedEffect(isSearchActive, pendingJumpMessageHash, timelineEntries) {
        val targetHash = pendingJumpMessageHash ?: return@LaunchedEffect
        if (isSearchActive) return@LaunchedEffect
        val targetIdx = ConversationMessageSearchPolicy.findMessageLazyIndex(
            entries = timelineEntries, targetMessageHash = targetHash, hasLeadingItem = typingSummary != null,
            hashOf = { (it as? ConversationTimelineEntry.Message)?.message?.messageHash },
        )
        pendingJumpMessageHash = null
        if (targetIdx != null) {
            highlightedMessageHash = targetHash; highlightNonce++
            listState.scrollToItem(targetIdx)
        }
    }

    val newestEntry = timelineEntries.firstOrNull()
    val newestIsOutgoing = when (newestEntry) {
        is ConversationTimelineEntry.Message -> newestEntry.message.outgoing
        is ConversationTimelineEntry.Call -> newestEntry.call.direction == CallHistoryRecordPolicy.DIR_OUTGOING
        is ConversationTimelineEntry.DateDivider, null -> false
    }
    SharedConversationAutoScrollEffect(
        conversationKey = conversationId,
        listState = listState,
        newestMessageHash = newestEntry?.itemKey,
        newestMessageIsOutgoing = newestIsOutgoing,
        knownMessageHashes = timelineKeys,
        hasTypingIndicator = typingSummary != null,
    )

    Scaffold(
        topBar = {
            if (isSearchActive) {
                SharedConversationSearchTopBar(
                    query = searchQuery,
                    matchCount = filteredSearchMessages.size,
                    onQueryChange = { searchQuery = it },
                    onClose = { isSearchActive = false; searchQuery = "" },
                )
            } else {
                TopAppBar(
                    title = {
                        SharedConversationHeader(
                            conversationId = conversationId, title = title, isSelfNote = isSelfNote,
                            isSharingLiveLocation = isSharingLiveLocation, routeSummary = routeSummary,
                            routeSummaryColor = routeSummaryColor, avatarSize = 38.dp, onClick = onOpenInfo,
                        )
                    },
                    actions = {
                        if (onStartCall != null) {
                            IconButton(onClick = onStartCall, enabled = callActionsEnabled, modifier = Modifier.handCursor(callActionsEnabled)) {
                                Icon(Icons.Default.Call, contentDescription = tr("calls_new_call"))
                            }
                        }
                        if (onStartVideoCall != null) {
                            IconButton(onClick = onStartVideoCall, enabled = callActionsEnabled, modifier = Modifier.handCursor(callActionsEnabled)) {
                                Icon(Icons.Default.Videocam, contentDescription = tr("calls_video_call"))
                            }
                        }
                        IconButton(onClick = { isSearchActive = true }, modifier = Modifier.handCursor()) {
                            Icon(Icons.Default.Search, contentDescription = tr("action_search"))
                        }
                    },
                )
            }
        },
        bottomBar = {
            if (!isSearchActive) {
                SharedConversationComposer(
                    draft = currentDraft, replyTarget = currentReplyTarget, pendingAttachment = pendingAttachment,
                    isPreparingMedia = isPreparingMedia, isRecordingVoice = isRecordingVoice,
                    loraMediaFallbackReason = loraMediaFallbackReason, imageLoader = imageLoader,
                    onDraftChange = setDraft, onCancelReply = { setReplyTarget(null) },
                    onRemovePendingAttachment = onRemovePendingAttachment, onAttachFile = onAttachFile,
                    onShowLoraHelp = { showLoraMediaHelp = true }, onTypingChanged = onTypingChanged,
                    onSend = {
                        onSendText(PendingAttachmentPolicy.resolveCaptionToSend(currentDraft), currentReplyTarget)
                        setDraft(""); setReplyTarget(null); onTypingChanged(false)
                    },
                    onToggleVoiceRecord = onToggleVoiceRecord,
                )
            }
        },
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            if (activeCallBanner != null) {
                SharedConversationActiveCallBanner(state = activeCallBanner)
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (isSearchActive) {
                    SharedConversationSearchList(
                        listState = searchListState, entries = searchEntries, searchQuery = searchQuery,
                        isGroup = isGroup, myDestHash = myDestHash, messagesByHash = messagesByHash,
                        senderNameResolver = senderNameResolver, imageLoader = imageLoader,
                        videoThumbLoader = videoThumbLoader, cachedVideoThumbLoader = cachedVideoThumbLoader,
                        currentTodayDay = currentTodayDay, todayLabel = todayLabel, yesterdayLabel = yesterdayLabel,
                        onSelectMessage = { msg -> pendingJumpMessageHash = msg.messageHash; isSearchActive = false; searchQuery = "" },
                    )
                } else if (timelineEntries.isEmpty() && typingSummary == null) {
                    SharedEmptyState(title = tr("empty_chats_title"))
                } else {
                    LazyColumn(
                        state = listState,
                        reverseLayout = true,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(vertical = 10.dp),
                    ) {
                        if (typingSummary != null) {
                            item(key = "typing_indicator") {
                                SharedTypingIndicatorBubble(
                                    summary = ConversationTypingSummary(
                                        activeCount = typingSummary.activeSenderNames.size,
                                        primaryName = if (isGroup) typingSummary.activeSenderNames.firstOrNull() else null,
                                        secondaryName = if (isGroup) typingSummary.activeSenderNames.getOrNull(1) else null,
                                        allVoice = typingSummary.primaryActivity == SharedTypingActivity.VOICE,
                                    ),
                                )
                            }
                        }
                        items(timelineEntries, key = { it.itemKey }) { entry ->
                            when (entry) {
                                is ConversationTimelineEntry.DateDivider -> SharedConversationDateDividerRow(
                                    label = formatConversationDateLabel(entry.day, currentTodayDay, todayLabel, yesterdayLabel),
                                )
                                is ConversationTimelineEntry.Call -> SharedConversationCallEventRow(call = entry.call)
                            is ConversationTimelineEntry.Message -> {
                                val msg = entry.message
                                val senderLabel = if (isGroup && !msg.outgoing) senderNameResolver(msg.senderDestHash) else null
                                val quotedMsg = msg.replyToHash.trim().lowercase().takeIf { it.isNotEmpty() }?.let { messagesByHash[it] }
                                val resolvedReplyQuote = when {
                                    msg.replyQuote.isNotBlank() -> msg.replyQuote
                                    quotedMsg != null -> sharedReplyPreviewText(quotedMsg.kind.name, quotedMsg.body, quotedMsg.attachmentName)
                                    msg.replyToHash.isNotBlank() -> tr("action_reply")
                                    else -> ""
                                }
                                SharedMessageBubble(
                                    message = msg,
                                    senderLabel = senderLabel,
                                    isPlayingVoice = playingMessageHash == msg.messageHash,
                                    imageLoader = imageLoader,
                                    videoThumbLoader = videoThumbLoader,
                                    cachedVideoThumbLoader = cachedVideoThumbLoader,
                                    displayReplyQuote = resolvedReplyQuote,
                                    quotedMessage = quotedMsg,
                                    isPlayingQuotedVoice = quotedMsg != null && playingMessageHash == quotedMsg.messageHash,
                                    onToggleQuotedVoicePlay = { quotedMsg?.let(onToggleVoicePlay) },
                                    isHighlighted = highlightedMessageHash == msg.messageHash,
                                    myDestHash = myDestHash,
                                    isUploading = msg.messageHash in uploadProgressByMessage,
                                    uploadProgress = uploadProgressByMessage[msg.messageHash],
                                    onCancelUpload = { onCancelUpload(msg) },
                                    onRetry = { onRetryMessage(msg) },
                                    onShowInfo = { infoMessage = msg },
                                    onJumpToReply = { replyHash, replyQuote ->
                                        val hasLeading = typingSummary != null
                                        val targetIdx = ReplyJumpPolicy.findTargetLazyIndex(
                                            messages = timelineEntries,
                                            replyToHash = replyHash,
                                            replyQuote = replyQuote,
                                            excludeHash = msg.messageHash,
                                            hasLeadingItem = hasLeading,
                                            hashOf = { e -> if (e is ConversationTimelineEntry.Message) e.message.messageHash else e.itemKey },
                                            bodyOf = { e -> if (e is ConversationTimelineEntry.Message) e.message.body else "" },
                                            attachmentNameOf = { e -> if (e is ConversationTimelineEntry.Message) e.message.attachmentName else "" },
                                        ) ?: return@SharedMessageBubble
                                        val entryIdx = if (hasLeading) targetIdx - 1 else targetIdx
                                        highlightedMessageHash = (timelineEntries.getOrNull(entryIdx) as? ConversationTimelineEntry.Message)?.message?.messageHash
                                        highlightNonce++
                                        scope.launch { listState.animateScrollToItem(targetIdx) }
                                    },
                                    onToggleVoicePlay = { onToggleVoicePlay(msg) },
                                    onOpenImage = { onOpenImage(msg) },
                                    onOpenAttachment = { onOpenAttachment(msg) },
                                    onSaveAttachment = { onSaveAttachment(msg) },
                                    onOpenLocation = { onOpenLocation(msg) },
                                    onAddSharedContact = { onAddSharedContact(msg) },
                                    onOpenUrl = onOpenUrl,
                                    onReply = { setReplyTarget(msg) },
                                    onForward = onForwardMessage?.let { cb -> { cb(msg) } },
                                    onReact = { emoji -> onReact(msg, emoji) },
                                    onCopyText = { onCopyText(msg.body) },
                                    onDelete = { deleteConfirmMessage = msg },
                                )
                            }
                        }
                    }
                    }
                    SharedConversationFloatingDatePill(
                        conversationKey = conversationId,
                        listState = listState,
                        entries = timelineEntries,
                        hasLeadingItem = typingSummary != null,
                        todayLabel = todayLabel,
                        yesterdayLabel = yesterdayLabel,
                        modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
                    )
                }
            }
        }
    }

    infoMessage?.let { msg ->
        SharedMessageInfoDialog(
            message = msg,
            peerLabel = title,
            myDestHash = myDestHash,
            senderNameResolver = senderNameResolver,
            peerSupportsReadReceipts = peerSupportsReadReceipts,
            onCopyHash = onCopyText,
            onDismiss = { infoMessage = null },
        )
    }

    deleteConfirmMessage?.let { msg ->
        SharedDestructiveConfirmDialog(
            title = tr("msg_delete_confirm_title"),
            body = tr("msg_delete_confirm_body"),
            confirmLabel = tr("action_delete"),
            onConfirm = {
                deleteConfirmMessage = null
                onDeleteMessage(msg)
            },
            onDismiss = { deleteConfirmMessage = null },
        )
    }

    if (showLoraMediaHelp) {
        SharedLoraMediaConstraintsDialog(loraMediaFallbackReason) { showLoraMediaHelp = false }
    }
}
