package fr.sakemaer.relais.features.messaging.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.media.domain.repository.AttachmentContentReader
import fr.sakemaer.relais.features.media.presentation.ForceLightSystemBarIconsEffect
import fr.sakemaer.relais.features.messaging.domain.PendingAttachmentKind
import fr.sakemaer.relais.features.messaging.domain.PendingAttachmentPolicy
import fr.sakemaer.relais.features.messaging.domain.ReplyQuoteVisualKind
import fr.sakemaer.relais.features.messaging.domain.model.MessageModel
import fr.sakemaer.relais.shared.ui.components.SharedPendingAttachment
import fr.sakemaer.relais.shared.ui.components.SharedPendingAttachmentBanner
import fr.sakemaer.relais.shared.ui.components.SharedPendingImagePreviewDialog
import fr.sakemaer.relais.shared.ui.components.SharedReplyComposerBanner
import fr.sakemaer.relais.shared.ui.components.SharedReplyFileIcon
import fr.sakemaer.relais.shared.ui.components.SharedReplyMediaThumbnail
import fr.sakemaer.relais.shared.ui.components.SharedReplyVoiceBadge
import fr.sakemaer.relais.shared.ui.components.sharedReplyRichDisplay
import kotlinx.coroutines.delay

@Composable
fun ComposerBar(
    draft: String,
    replyTarget: MessageModel?,
    isPreparingMedia: Boolean,
    isRecordingVoice: Boolean,
    onDraftChange: (String) -> Unit,
    onCancelReply: () -> Unit,
    onOpenAttachPicker: () -> Unit,
    onSendText: () -> Unit,
    onStartVoiceRecord: () -> Unit,
    onStopVoiceRecord: (cancelled: Boolean) -> Unit,
    attachmentReader: AttachmentContentReader? = null,
    pendingAttachment: SharedPendingAttachment? = null,
    onRemovePendingAttachment: () -> Unit = {},
) {
    var recordStartMs by remember { mutableLongStateOf(0L) }
    var elapsedSec by remember { mutableLongStateOf(0L) }
    var dragCancelTriggered by remember { mutableStateOf(false) }
    var showPendingImagePreview by remember(pendingAttachment) { mutableStateOf(false) }
    val canSend = PendingAttachmentPolicy.canSendComposer(draft, pendingAttachment != null)

    LaunchedEffect(isRecordingVoice) {
        if (isRecordingVoice) {
            recordStartMs = System.currentTimeMillis()
            while (isRecordingVoice) {
                elapsedSec = (System.currentTimeMillis() - recordStartMs) / 1000L
                delay(250L)
            }
        } else {
            elapsedSec = 0L
        }
    }

    Surface(
        tonalElevation = 3.dp,
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (isPreparingMedia) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            if (replyTarget != null) {
                val rich = sharedReplyRichDisplay(
                    kindCode = replyTarget.messageKind.name,
                    body = replyTarget.body,
                    attachmentName = replyTarget.attachmentName,
                    attachmentMime = replyTarget.attachmentMime,
                    attachmentSizeBytes = replyTarget.attachmentSizeBytes,
                    mediaDurationMs = replyTarget.mediaDurationMs,
                )
                val leading: (@Composable () -> Unit)? = when {
                    attachmentReader != null && (
                        rich.visualKind == ReplyQuoteVisualKind.IMAGE ||
                            rich.visualKind == ReplyQuoteVisualKind.VIDEO ||
                            rich.visualKind == ReplyQuoteVisualKind.AUDIO ||
                            rich.visualKind == ReplyQuoteVisualKind.FILE
                        ) -> {
                        { AndroidReplyQuoteLeading(replyTarget, attachmentReader, rich.visualKind, isPlayingAudio = false) }
                    }
                    rich.visualKind == ReplyQuoteVisualKind.IMAGE || rich.visualKind == ReplyQuoteVisualKind.VIDEO -> {
                        { SharedReplyMediaThumbnail(bitmap = null, isVideo = rich.visualKind == ReplyQuoteVisualKind.VIDEO) }
                    }
                    rich.visualKind == ReplyQuoteVisualKind.AUDIO -> { { SharedReplyVoiceBadge() } }
                    rich.visualKind == ReplyQuoteVisualKind.FILE -> { { SharedReplyFileIcon() } }
                    else -> null
                }
                SharedReplyComposerBanner(
                    replyPreview = rich.title,
                    supportingText = rich.subtitle,
                    leadingContent = leading,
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
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                IconButton(onClick = onOpenAttachPicker) {
                    Icon(Icons.Default.Add, contentDescription = stringResource(R.string.attach_file))
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(24.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    if (isRecordingVoice) {
                        val timeText = "%d:%02d".format(elapsedSec / 60L, elapsedSec % 60L)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.composer_recording, timeText),
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = stringResource(R.string.composer_slide_cancel),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        if (draft.isEmpty()) {
                            Text(
                                text = stringResource(if (pendingAttachment != null) R.string.composer_caption_hint else R.string.composer_hint),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        BasicTextField(
                            value = draft,
                            onValueChange = onDraftChange,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Sentences,
                                autoCorrectEnabled = true,
                            ),
                            maxLines = 5,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                if (canSend) {
                    FilledIconButton(
                        onClick = onSendText,
                        modifier = Modifier.size(44.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.action_send))
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(
                                if (isRecordingVoice) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primaryContainer,
                            )
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val startX = down.position.x
                                    dragCancelTriggered = false
                                    onStartVoiceRecord()
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull() ?: break
                                        if (!change.pressed) {
                                            if (!dragCancelTriggered) onStopVoiceRecord(false)
                                            break
                                        }
                                        if (change.position.x - startX < -110f && !dragCancelTriggered) {
                                            dragCancelTriggered = true
                                            onStopVoiceRecord(true)
                                            break
                                        }
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Mic,
                            contentDescription = stringResource(R.string.composer_hold_to_record),
                            tint = if (isRecordingVoice) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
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
                dialogEffect = { ForceLightSystemBarIconsEffect() },
            )
        }
    }
}
