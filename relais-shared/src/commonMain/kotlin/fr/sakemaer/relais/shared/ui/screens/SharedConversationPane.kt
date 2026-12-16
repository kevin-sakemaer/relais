package fr.sakemaer.relais.shared.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.features.media.domain.MediaFallbackReason
import fr.sakemaer.relais.features.messaging.domain.ReplyJumpPolicy
import fr.sakemaer.relais.features.messaging.domain.ReplyQuoteVisualKind
import fr.sakemaer.relais.features.messaging.domain.SentenceCapitalizationPolicy
import fr.sakemaer.relais.features.messaging.domain.model.ConversationTypingSummary
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedTypingActivity
import fr.sakemaer.relais.shared.core.SharedTypingSummary
import fr.sakemaer.relais.shared.ui.components.SharedConversationAutoScrollEffect
import fr.sakemaer.relais.shared.ui.components.SharedConversationHeader
import fr.sakemaer.relais.shared.ui.components.SharedDestructiveConfirmDialog
import fr.sakemaer.relais.shared.ui.components.SharedEmptyState
import fr.sakemaer.relais.shared.ui.components.SharedLoraMediaConstraintsDialog
import fr.sakemaer.relais.shared.ui.components.SharedReplyComposerBanner
import fr.sakemaer.relais.shared.ui.components.SharedReplyFileIcon
import fr.sakemaer.relais.shared.ui.components.SharedReplyMediaThumbnail
import fr.sakemaer.relais.shared.ui.components.SharedReplyVoiceBadge
import fr.sakemaer.relais.shared.ui.components.SharedTypingIndicatorBubble
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.components.sharedReplyPreviewText
import fr.sakemaer.relais.shared.ui.components.sharedReplyRichDisplay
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
) {
    var localDraft by remember(conversationId) { mutableStateOf("") }
    var suppressAutoCapAt by remember(conversationId) { mutableStateOf<Int?>(null) }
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
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val displayMessages = remember(messages) { messages.asReversed() }
    val messagesByHash = remember(messages) { messages.associateBy { it.messageHash.trim().lowercase() } }

    LaunchedEffect(highlightedMessageHash, highlightNonce) {
        if (highlightedMessageHash != null) {
            delay(1400L)
            highlightedMessageHash = null
        }
    }

    val newestMessage = messages.lastOrNull()
    SharedConversationAutoScrollEffect(
        conversationKey = conversationId,
        listState = listState,
        newestMessageHash = newestMessage?.messageHash,
        newestMessageIsOutgoing = newestMessage?.outgoing == true,
        knownMessageHashes = messagesByHash.keys,
        hasTypingIndicator = typingSummary != null,
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    SharedConversationHeader(
                        conversationId = conversationId,
                        title = title,
                        isSelfNote = isSelfNote,
                        isSharingLiveLocation = isSharingLiveLocation,
                        routeSummary = routeSummary,
                        routeSummaryColor = routeSummaryColor,
                        avatarSize = 38.dp,
                        onClick = onOpenInfo,
                    )
                },
                actions = {
                    if (onStartCall != null) {
                        IconButton(onClick = onStartCall, modifier = Modifier.handCursor()) {
                            Icon(Icons.Default.Call, contentDescription = tr("calls_new_call"))
                        }
                    }
                    IconButton(onClick = onOpenInfo, modifier = Modifier.handCursor()) {
                        Icon(Icons.Default.Info, contentDescription = tr("action_info"))
                    }
                },
            )
        },
        bottomBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                currentReplyTarget?.let { target ->
                    val bannerDisplay = sharedReplyRichDisplay(
                        kindCode = target.kind.name,
                        body = target.body,
                        attachmentName = target.attachmentName,
                        attachmentMime = target.attachmentMime,
                        attachmentSizeBytes = target.attachmentSizeBytes,
                        mediaDurationMs = target.mediaDurationMs,
                    )
                    val bannerLeading: (@Composable () -> Unit)? = when (bannerDisplay.visualKind) {
                        ReplyQuoteVisualKind.IMAGE -> {
                            {
                                val bmp = remember(target.attachmentPath) {
                                    if (target.attachmentPath.isNotBlank()) imageLoader(target.attachmentPath) else null
                                }
                                SharedReplyMediaThumbnail(bitmap = bmp, isVideo = false)
                            }
                        }
                        ReplyQuoteVisualKind.VIDEO -> {
                            { SharedReplyMediaThumbnail(bitmap = null, isVideo = true) }
                        }
                        ReplyQuoteVisualKind.AUDIO -> { { SharedReplyVoiceBadge() } }
                        ReplyQuoteVisualKind.FILE -> { { SharedReplyFileIcon() } }
                        else -> null
                    }
                    SharedReplyComposerBanner(
                        replyPreview = bannerDisplay.title,
                        supportingText = bannerDisplay.subtitle,
                        leadingContent = bannerLeading,
                        onCancel = { setReplyTarget(null) },
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    IconButton(onClick = onAttachFile, modifier = Modifier.handCursor()) {
                        Icon(Icons.Default.AttachFile, contentDescription = tr("attach_file"))
                    }
                    if (loraMediaFallbackReason != MediaFallbackReason.NONE) {
                        IconButton(onClick = { showLoraMediaHelp = true }, modifier = Modifier.handCursor()) {
                            Icon(Icons.AutoMirrored.Filled.HelpOutline, contentDescription = tr("lora_media_help_cd"), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    OutlinedTextField(
                        value = currentDraft,
                        onValueChange = { raw ->
                            val cap = SentenceCapitalizationPolicy.applyInputChange(currentDraft, raw, suppressAutoCapAt)
                            setDraft(cap.text)
                            suppressAutoCapAt = cap.suppressIndex
                            onTypingChanged(cap.text.isNotBlank())
                        },
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                            autoCorrectEnabled = true,
                        ),
                        placeholder = { Text(tr("composer_hint")) },
                        maxLines = 5,
                        modifier = Modifier
                            .weight(1f)
                            .onPreviewKeyEvent { evt ->
                                if (evt.type == KeyEventType.KeyDown && evt.key == Key.Enter && !evt.isShiftPressed && currentDraft.isNotBlank()) {
                                    onSendText(currentDraft.trim(), currentReplyTarget)
                                    setDraft("")
                                    suppressAutoCapAt = null
                                    setReplyTarget(null)
                                    onTypingChanged(false)
                                    true
                                } else false
                            },
                    )
                    if (currentDraft.isNotBlank()) {
                        FilledIconButton(
                            onClick = {
                                onSendText(currentDraft.trim(), currentReplyTarget)
                                setDraft("")
                                suppressAutoCapAt = null
                                setReplyTarget(null)
                                onTypingChanged(false)
                            },
                            modifier = Modifier.handCursor(),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = tr("action_send"))
                        }
                    } else {
                        FilledIconButton(onClick = onToggleVoiceRecord, modifier = Modifier.handCursor()) {
                            Icon(if (isRecordingVoice) Icons.Default.Stop else Icons.Default.Mic, contentDescription = tr("bubble_voice_note"))
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            if (messages.isEmpty() && typingSummary == null) {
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
                    items(displayMessages, key = { it.messageHash }) { msg ->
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
                                    messages = displayMessages,
                                    replyToHash = replyHash,
                                    replyQuote = replyQuote,
                                    excludeHash = msg.messageHash,
                                    hasLeadingItem = hasLeading,
                                    hashOf = { it.messageHash },
                                    bodyOf = { it.body },
                                    attachmentNameOf = { it.attachmentName },
                                ) ?: return@SharedMessageBubble
                                val msgIdx = if (hasLeading) targetIdx - 1 else targetIdx
                                highlightedMessageHash = displayMessages.getOrNull(msgIdx)?.messageHash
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
