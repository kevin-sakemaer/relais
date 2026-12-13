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
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.features.messaging.domain.ReplyJumpPolicy
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedTypingSummary
import fr.sakemaer.relais.shared.ui.components.SharedConversationHeader
import fr.sakemaer.relais.shared.ui.components.SharedEmptyState
import fr.sakemaer.relais.shared.ui.components.SharedReplyComposerBanner
import fr.sakemaer.relais.shared.ui.components.handCursor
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
    isSharingLiveLocation: Boolean,
    messages: List<SharedMessage>,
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
) {
    var draft by remember(conversationId) { mutableStateOf("") }
    var replyTarget by remember(conversationId) { mutableStateOf<SharedMessage?>(null) }
    var highlightedMessageHash by remember(conversationId) { mutableStateOf<String?>(null) }
    var highlightNonce by remember(conversationId) { mutableStateOf(0) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(highlightedMessageHash, highlightNonce) {
        if (highlightedMessageHash != null) {
            delay(1400L)
            highlightedMessageHash = null
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.scrollToItem(messages.lastIndex)
        }
    }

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
                replyTarget?.let { target ->
                    SharedReplyComposerBanner(
                        replyPreview = sharedReplyPreviewText(target.kind.name, target.body, target.attachmentName),
                        onCancel = { replyTarget = null },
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
                    OutlinedTextField(
                        value = draft,
                        onValueChange = {
                            draft = it
                            onTypingChanged(it.isNotBlank())
                        },
                        placeholder = { Text(tr("composer_hint")) },
                        maxLines = 5,
                        modifier = Modifier
                            .weight(1f)
                            .onPreviewKeyEvent { evt ->
                                if (evt.type == KeyEventType.KeyDown && evt.key == Key.Enter && !evt.isShiftPressed && draft.isNotBlank()) {
                                    onSendText(draft.trim(), replyTarget)
                                    draft = ""
                                    replyTarget = null
                                    onTypingChanged(false)
                                    true
                                } else false
                            },
                    )
                    if (draft.isNotBlank()) {
                        FilledIconButton(
                            onClick = {
                                onSendText(draft.trim(), replyTarget)
                                draft = ""
                                replyTarget = null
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
            if (messages.isEmpty()) {
                SharedEmptyState(title = tr("empty_chats_title"))
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 10.dp),
                ) {
                    items(messages, key = { it.messageHash }) { msg ->
                        val senderLabel = if (isGroup && !msg.outgoing) senderNameResolver(msg.senderDestHash) else null
                        val resolvedReplyQuote = when {
                            msg.replyQuote.isNotBlank() -> msg.replyQuote
                            msg.replyToHash.isNotBlank() -> {
                                val target = messages.firstOrNull { it.messageHash.equals(msg.replyToHash, ignoreCase = true) }
                                if (target != null) {
                                    sharedReplyPreviewText(target.kind.name, target.body, target.attachmentName)
                                } else {
                                    tr("action_reply")
                                }
                            }
                            else -> ""
                        }
                        SharedMessageBubble(
                            message = msg,
                            senderLabel = senderLabel,
                            isPlayingVoice = playingMessageHash == msg.messageHash,
                            imageLoader = imageLoader,
                            displayReplyQuote = resolvedReplyQuote,
                            isHighlighted = highlightedMessageHash == msg.messageHash,
                            onJumpToReply = { replyHash, replyQuote ->
                                val targetIdx = ReplyJumpPolicy.findTargetLazyIndex(
                                    messages = messages,
                                    replyToHash = replyHash,
                                    replyQuote = replyQuote,
                                    excludeHash = msg.messageHash,
                                    hasLeadingItem = false,
                                    hashOf = { it.messageHash },
                                    bodyOf = { it.body },
                                    attachmentNameOf = { it.attachmentName },
                                ) ?: return@SharedMessageBubble
                                highlightedMessageHash = messages.getOrNull(targetIdx)?.messageHash
                                highlightNonce++
                                scope.launch { listState.animateScrollToItem(targetIdx) }
                            },
                            onToggleVoicePlay = { onToggleVoicePlay(msg) },
                            onOpenImage = { onOpenImage(msg) },
                            onOpenAttachment = { onOpenAttachment(msg) },
                            onSaveAttachment = { onSaveAttachment(msg) },
                            onOpenLocation = { onOpenLocation(msg) },
                            onAddSharedContact = { onAddSharedContact(msg) },
                            onReply = { replyTarget = msg },
                            onReact = { emoji -> onReact(msg, emoji) },
                            onCopyText = { onCopyText(msg.body) },
                            onDelete = { onDeleteMessage(msg) },
                        )
                    }
                    if (typingSummary != null) {
                        item(key = "typing_indicator") {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            ) {
                                val text = if (typingSummary.activeSenderNames.size > 1) {
                                    tr("typing_group_many", typingSummary.activeSenderNames.size)
                                } else {
                                    "${typingSummary.activeSenderNames.firstOrNull().orEmpty()} …"
                                }
                                Text(text, style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
