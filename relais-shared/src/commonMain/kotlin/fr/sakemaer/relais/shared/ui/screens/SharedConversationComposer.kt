package fr.sakemaer.relais.shared.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.features.media.domain.MediaFallbackReason
import fr.sakemaer.relais.features.messaging.domain.PendingAttachmentKind
import fr.sakemaer.relais.features.messaging.domain.PendingAttachmentPolicy
import fr.sakemaer.relais.features.messaging.domain.ReplyQuoteVisualKind
import fr.sakemaer.relais.features.messaging.domain.SentenceCapitalizationPolicy
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.ui.components.SharedPendingAttachment
import fr.sakemaer.relais.shared.ui.components.SharedPendingAttachmentBanner
import fr.sakemaer.relais.shared.ui.components.SharedPendingImagePreviewDialog
import fr.sakemaer.relais.shared.ui.components.SharedReplyComposerBanner
import fr.sakemaer.relais.shared.ui.components.SharedReplyFileIcon
import fr.sakemaer.relais.shared.ui.components.SharedReplyMediaThumbnail
import fr.sakemaer.relais.shared.ui.components.SharedReplyVoiceBadge
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.components.sharedReplyRichDisplay
import fr.sakemaer.relais.shared.ui.theme.tr

@Composable
internal fun SharedConversationComposer(
    draft: String,
    replyTarget: SharedMessage?,
    pendingAttachment: SharedPendingAttachment?,
    isPreparingMedia: Boolean,
    isRecordingVoice: Boolean,
    loraMediaFallbackReason: MediaFallbackReason,
    imageLoader: (String) -> ImageBitmap?,
    onDraftChange: (String) -> Unit,
    onCancelReply: () -> Unit,
    onRemovePendingAttachment: () -> Unit,
    onAttachFile: () -> Unit,
    onShowLoraHelp: () -> Unit,
    onTypingChanged: (Boolean) -> Unit,
    onSend: () -> Unit,
    onToggleVoiceRecord: () -> Unit,
) {
    var suppressAutoCapAt by remember { mutableStateOf<Int?>(null) }
    var showPendingImagePreview by remember(pendingAttachment) { mutableStateOf(false) }
    val canSend = PendingAttachmentPolicy.canSendComposer(draft, pendingAttachment != null)

    Column(modifier = Modifier.fillMaxWidth()) {
        if (isPreparingMedia) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        replyTarget?.let { target ->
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
                onCancel = onCancelReply,
            )
        }
        pendingAttachment?.let { staged ->
            SharedPendingAttachmentBanner(
                attachment = staged,
                onRemove = onRemovePendingAttachment,
                onPreviewImage = if (staged.display.kind == PendingAttachmentKind.IMAGE && staged.previewBitmap != null) {
                    { showPendingImagePreview = true }
                } else null,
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
                IconButton(onClick = onShowLoraHelp, modifier = Modifier.handCursor()) {
                    Icon(Icons.AutoMirrored.Filled.HelpOutline, contentDescription = tr("lora_media_help_cd"), tint = MaterialTheme.colorScheme.primary)
                }
            }
            OutlinedTextField(
                value = draft,
                onValueChange = { raw ->
                    val cap = SentenceCapitalizationPolicy.applyInputChange(draft, raw, suppressAutoCapAt)
                    onDraftChange(cap.text)
                    suppressAutoCapAt = cap.suppressIndex
                    onTypingChanged(cap.text.isNotBlank())
                },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    autoCorrectEnabled = true,
                ),
                placeholder = { Text(tr(if (pendingAttachment != null) "composer_caption_hint" else "composer_hint")) },
                maxLines = 5,
                modifier = Modifier
                    .weight(1f)
                    .testTag("composer_input")
                    .onPreviewKeyEvent { evt ->
                        if (evt.type == KeyEventType.KeyDown && evt.key == Key.Enter && !evt.isShiftPressed && canSend) {
                            suppressAutoCapAt = null
                            onSend()
                            true
                        } else false
                    },
            )
            if (canSend) {
                FilledIconButton(
                    onClick = {
                        suppressAutoCapAt = null
                        onSend()
                    },
                    modifier = Modifier.handCursor().testTag("composer_send_btn"),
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

    if (showPendingImagePreview) {
        pendingAttachment?.previewBitmap?.let { bmp ->
            SharedPendingImagePreviewDialog(
                bitmap = bmp,
                fileName = pendingAttachment.display.fileName,
                onDismiss = { showPendingImagePreview = false },
            )
        }
    }
}
