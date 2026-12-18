package fr.sakemaer.relais.shared.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.features.messaging.domain.MessageForwardPolicy
import fr.sakemaer.relais.features.messaging.domain.MessageReactionPolicy
import fr.sakemaer.relais.features.messaging.domain.MessageUploadPolicy
import fr.sakemaer.relais.features.messaging.domain.ReplyQuoteVisualKind
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.ui.components.SharedMenuActionItem
import fr.sakemaer.relais.shared.ui.components.SharedMessageReactionPills
import fr.sakemaer.relais.shared.ui.components.SharedOutgoingStatusIcon
import fr.sakemaer.relais.shared.ui.components.SharedQuickReactionBar
import fr.sakemaer.relais.shared.ui.components.SharedReplyFileIcon
import fr.sakemaer.relais.shared.ui.components.SharedReplyMediaThumbnail
import fr.sakemaer.relais.shared.ui.components.SharedReplyQuoteBlock
import fr.sakemaer.relais.shared.ui.components.SharedReplyVoicePlayButton
import fr.sakemaer.relais.shared.ui.components.SharedSectionDivider
import fr.sakemaer.relais.shared.ui.components.SharedUploadProgressBar
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.components.onSecondaryClick
import fr.sakemaer.relais.shared.ui.components.resolveSharedOutgoingTick
import fr.sakemaer.relais.shared.ui.components.sharedMessageBubbleShape
import fr.sakemaer.relais.shared.ui.components.sharedReplyRichDisplay
import fr.sakemaer.relais.shared.ui.theme.tr
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SharedMessageBubble(
    message: SharedMessage,
    senderLabel: String?,
    isPlayingVoice: Boolean,
    imageLoader: (String) -> ImageBitmap?,
    videoThumbLoader: ((String) -> ImageBitmap?)? = null,
    cachedVideoThumbLoader: ((String) -> ImageBitmap?)? = null,
    displayReplyQuote: String = message.replyQuote,
    quotedMessage: SharedMessage? = null,
    isPlayingQuotedVoice: Boolean = false,
    onToggleQuotedVoicePlay: () -> Unit = {},
    isHighlighted: Boolean = false,
    myDestHash: String = "",
    isUploading: Boolean = false,
    uploadProgress: Float? = null,
    onCancelUpload: () -> Unit = {},
    onRetry: () -> Unit = {},
    onShowInfo: () -> Unit = {},
    onJumpToReply: (replyToHash: String, replyQuote: String) -> Unit = { _, _ -> },
    onToggleVoicePlay: () -> Unit,
    onOpenImage: () -> Unit,
    onOpenAttachment: () -> Unit,
    onSaveAttachment: () -> Unit,
    onOpenLocation: () -> Unit,
    onAddSharedContact: () -> Unit,
    onOpenUrl: (String) -> Unit = {},
    onReply: () -> Unit,
    onForward: (() -> Unit)? = null,
    onReact: (String) -> Unit,
    onCopyText: () -> Unit,
    onDelete: () -> Unit,
    searchQuery: String = "",
    onSearchResultClick: (() -> Unit)? = null,
) {
    val isSearchMode = onSearchResultClick != null
    var showMenu by remember { mutableStateOf(false) }
    val rowInteractionSource = remember { MutableInteractionSource() }
    val isRowHovered by rowInteractionSource.collectIsHoveredAsState()
    val showActionsButton = isRowHovered || showMenu
    val bgColor = if (message.outgoing) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    val fgColor = if (message.outgoing) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    val highlightColor by animateColorAsState(
        targetValue = if (isHighlighted) MaterialTheme.colorScheme.primary.copy(alpha = 0.20f) else Color.Transparent,
        animationSpec = tween(durationMillis = 250),
        label = "replyHighlight",
    )
    val timeLabel = remember(message.timestampMs) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(message.timestampMs))
    }
    val retryAction = if (MessageUploadPolicy.canRetryFailedMessage(message.outgoing, message.deliveryState == SharedDeliveryState.FAILED)) {
        onRetry
    } else null

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .hoverable(rowInteractionSource)
            .background(highlightColor)
            .padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalAlignment = if (message.outgoing) Alignment.End else Alignment.Start,
    ) {
        val bubbleShape = sharedMessageBubbleShape(outgoing = message.outgoing)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = if (message.outgoing) Arrangement.End else Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (message.outgoing && !isSearchMode) {
                SharedMessageActionsTrigger(
                    message = message,
                    myDestHash = myDestHash,
                    visible = showActionsButton,
                    showMenu = showMenu,
                    onOpenMenu = { showMenu = true },
                    onDismissMenu = { showMenu = false },
                    onRetry = retryAction,
                    onReply = onReply,
                    onForward = onForward,
                    onReact = onReact,
                    onCopyText = onCopyText,
                    onSaveAttachment = onSaveAttachment,
                    onShowInfo = onShowInfo,
                    onDelete = onDelete,
                )
            }
            Surface(
                color = bgColor,
                contentColor = fgColor,
                shape = bubbleShape,
                modifier = Modifier.weight(1f, fill = false).widthIn(max = 460.dp),
            ) {
                Box(
                    modifier = if (isSearchMode) {
                        Modifier
                            .clip(bubbleShape)
                            .handCursor()
                            .clickable(onClick = onSearchResultClick!!)
                    } else {
                        Modifier
                            .clip(bubbleShape)
                            .onSecondaryClick { showMenu = true }
                            .combinedClickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {},
                                onLongClick = { showMenu = true },
                            )
                    },
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!senderLabel.isNullOrBlank() && !message.outgoing) {
                        Text(senderLabel, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                    }
                    if (quotedMessage != null || displayReplyQuote.isNotBlank() || message.replyToHash.isNotBlank()) {
                        if (quotedMessage != null) {
                            val rich = sharedReplyRichDisplay(
                                kindCode = quotedMessage.kind.name,
                                body = quotedMessage.body,
                                attachmentName = quotedMessage.attachmentName,
                                attachmentMime = quotedMessage.attachmentMime,
                                attachmentSizeBytes = quotedMessage.attachmentSizeBytes,
                                mediaDurationMs = quotedMessage.mediaDurationMs,
                            )
                            val leading: (@Composable () -> Unit)? = when (rich.visualKind) {
                                ReplyQuoteVisualKind.IMAGE -> {
                                    {
                                        val bmp = remember(quotedMessage.attachmentPath) {
                                            if (quotedMessage.attachmentPath.isNotBlank()) imageLoader(quotedMessage.attachmentPath) else null
                                        }
                                        SharedReplyMediaThumbnail(bitmap = bmp, isVideo = false)
                                    }
                                }
                                ReplyQuoteVisualKind.VIDEO -> {
                                    { SharedReplyMediaThumbnail(bitmap = null, isVideo = true) }
                                }
                                ReplyQuoteVisualKind.AUDIO -> {
                                    { SharedReplyVoicePlayButton(isPlaying = isPlayingQuotedVoice, onTogglePlay = onSearchResultClick ?: onToggleQuotedVoicePlay) }
                                }
                                ReplyQuoteVisualKind.FILE -> { { SharedReplyFileIcon() } }
                                else -> null
                            }
                            SharedReplyQuoteBlock(
                                quoteText = rich.title,
                                supportingText = rich.subtitle,
                                leadingContent = leading,
                                onClick = onSearchResultClick ?: { onJumpToReply(message.replyToHash, displayReplyQuote.ifBlank { rich.title }) },
                            )
                        } else {
                            SharedReplyQuoteBlock(
                                quoteText = displayReplyQuote.ifBlank { tr("action_reply") },
                                onClick = onSearchResultClick ?: { onJumpToReply(message.replyToHash, displayReplyQuote) },
                            )
                        }
                    }

                    SharedMessageBodyContent(
                        message = message,
                        fgColor = fgColor,
                        isPlayingVoice = isPlayingVoice,
                        imageLoader = imageLoader,
                        videoThumbLoader = videoThumbLoader,
                        cachedVideoThumbLoader = cachedVideoThumbLoader,
                        onToggleVoicePlay = onToggleVoicePlay,
                        onOpenImage = onOpenImage,
                        onOpenAttachment = onOpenAttachment,
                        onSaveAttachment = onSaveAttachment,
                        onOpenLocation = onOpenLocation,
                        onAddSharedContact = onAddSharedContact,
                        onOpenUrl = onOpenUrl,
                        onLongPress = { if (!isSearchMode) showMenu = true },
                        searchQuery = searchQuery,
                        onSearchResultClick = onSearchResultClick,
                    )

                    val hasAttachment = message.attachmentPath.isNotBlank() || message.attachmentSizeBytes > 0L
                    val uploadDisplay = MessageUploadPolicy.resolveUploadDisplay(message.outgoing, hasAttachment, isUploading, uploadProgress)
                    val showCancelCross = MessageUploadPolicy.canCancelUpload(message.outgoing, hasAttachment, isUploading, message.deliveryState == SharedDeliveryState.SENDING)
                    if (uploadDisplay != null) {
                        SharedUploadProgressBar(display = uploadDisplay, contentColor = fgColor, onCancelUpload = onCancelUpload)
                    }

                    Row(
                        modifier = Modifier.align(Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (uploadDisplay == null && showCancelCross) {
                            IconButton(onClick = onCancelUpload, modifier = Modifier.size(22.dp).handCursor()) {
                                Icon(Icons.Default.Close, contentDescription = tr("action_cancel_upload"), modifier = Modifier.size(14.dp), tint = fgColor.copy(alpha = 0.8f))
                            }
                        }
                        Text(timeLabel, style = MaterialTheme.typography.labelSmall, color = fgColor.copy(alpha = 0.7f))
                        if (message.outgoing) {
                            SharedOutgoingStatusIcon(
                                tick = resolveSharedOutgoingTick(message.deliveryState, message.peerReadAtMs),
                                contentColor = fgColor,
                            )
                        }
                    }
                }
                }
            }

            if (!message.outgoing && !isSearchMode) {
                SharedMessageActionsTrigger(
                    message = message,
                    myDestHash = myDestHash,
                    visible = showActionsButton,
                    showMenu = showMenu,
                    onOpenMenu = { showMenu = true },
                    onDismissMenu = { showMenu = false },
                    onRetry = retryAction,
                    onReply = onReply,
                    onForward = onForward,
                    onReact = onReact,
                    onCopyText = onCopyText,
                    onSaveAttachment = onSaveAttachment,
                    onShowInfo = onShowInfo,
                    onDelete = onDelete,
                )
            }
        }

        SharedMessageReactionPills(
            reactions = message.reactions,
            isOutgoing = message.outgoing,
            myDestHash = myDestHash,
            onReact = onReact,
            onOverrideClick = onSearchResultClick,
        )
    }
}

@Composable
private fun SharedMessageActionsTrigger(
    message: SharedMessage,
    myDestHash: String,
    visible: Boolean,
    showMenu: Boolean,
    onOpenMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    onRetry: (() -> Unit)?,
    onReply: () -> Unit,
    onForward: (() -> Unit)?,
    onReact: (String) -> Unit,
    onCopyText: () -> Unit,
    onSaveAttachment: () -> Unit,
    onShowInfo: () -> Unit,
    onDelete: () -> Unit,
) {
    val forwardAction = onForward?.takeIf {
        MessageForwardPolicy.canForward(message.kind.name, message.body, message.attachmentPath, message.metadataJson)
    }
    Box(modifier = Modifier.padding(horizontal = 4.dp).size(32.dp), contentAlignment = Alignment.Center) {
        if (visible) {
            Box(
                modifier = Modifier.size(32.dp).clip(CircleShape).handCursor().clickable(onClick = onOpenMenu),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.MoreVert, contentDescription = tr("action_message_options"), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
        }
        DropdownMenu(expanded = showMenu, onDismissRequest = onDismissMenu, shape = RoundedCornerShape(14.dp)) {
            if (MessageReactionPolicy.canAddReactionToMessage(message.outgoing)) {
                val mySelected = message.reactions.filter { it.senderHash.equals(myDestHash, ignoreCase = true) }.map { it.emoji }.toSet()
                SharedQuickReactionBar(
                    onSelectEmoji = { emoji -> onDismissMenu(); onReact(emoji) },
                    selectedEmojis = mySelected,
                    showUnselectedSurface = true,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                )
                SharedSectionDivider(verticalPadding = 4.dp)
            }
            if (onRetry != null) {
                SharedMenuActionItem(text = tr("action_retry"), leadingIcon = Icons.Default.Refresh, onClick = { onDismissMenu(); onRetry() })
            }
            SharedMenuActionItem(text = tr("action_reply"), leadingIcon = Icons.AutoMirrored.Filled.Reply, onClick = { onDismissMenu(); onReply() })
            if (forwardAction != null) {
                SharedMenuActionItem(text = tr("action_forward"), leadingIcon = Icons.AutoMirrored.Filled.Forward, onClick = { onDismissMenu(); forwardAction() })
            }
            if (message.body.isNotBlank()) {
                SharedMenuActionItem(text = tr("action_copy"), leadingIcon = Icons.Default.ContentCopy, onClick = { onDismissMenu(); onCopyText() })
            }
            if (message.attachmentPath.isNotBlank() && message.kind != SharedMessageKind.AUDIO) {
                SharedMenuActionItem(
                    text = tr(if (message.kind == SharedMessageKind.FILE) "action_download" else "action_save"),
                    leadingIcon = Icons.Default.Download,
                    onClick = { onDismissMenu(); onSaveAttachment() },
                )
            }
            SharedMenuActionItem(text = tr("action_info"), leadingIcon = Icons.Default.Info, onClick = { onDismissMenu(); onShowInfo() })
            SharedMenuActionItem(text = tr("action_delete"), leadingIcon = Icons.Default.Delete, destructive = true, onClick = { onDismissMenu(); onDelete() })
        }
    }
}
