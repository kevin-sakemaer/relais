package fr.sakemaer.relais.features.messaging.presentation

import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asImageBitmap
import fr.sakemaer.relais.features.media.domain.repository.AttachmentContentReader
import fr.sakemaer.relais.features.media.presentation.MediaThumbnailCache
import fr.sakemaer.relais.features.media.presentation.decodeScaledImageBitmap
import fr.sakemaer.relais.features.messaging.domain.ReplyQuoteVisualKind
import fr.sakemaer.relais.features.messaging.domain.model.MessageModel
import fr.sakemaer.relais.shared.ui.components.SharedReplyFileIcon
import fr.sakemaer.relais.shared.ui.components.SharedReplyMediaThumbnail
import fr.sakemaer.relais.shared.ui.components.SharedReplyVoiceBadge
import fr.sakemaer.relais.shared.ui.components.SharedReplyVoicePlayButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun AndroidReplyQuoteLeading(
    quoted: MessageModel,
    attachmentReader: AttachmentContentReader,
    visualKind: ReplyQuoteVisualKind,
    isPlayingAudio: Boolean,
    onToggleVoicePlay: (() -> Unit)? = null,
) {
    when (visualKind) {
        ReplyQuoteVisualKind.IMAGE -> {
            val cached = remember(quoted.attachmentPath) { MediaThumbnailCache.getImage(quoted.attachmentPath) }
            val thumb by produceState(cached, quoted.attachmentPath) {
                if (value == null && quoted.attachmentPath.isNotBlank()) {
                    value = withContext(Dispatchers.IO) {
                        attachmentReader.readBytes(quoted.attachmentPath)?.let { decodeScaledImageBitmap(it, maxDimPx = 180) }
                    }
                }
            }
            SharedReplyMediaThumbnail(bitmap = thumb?.asImageBitmap(), isVideo = false)
        }
        ReplyQuoteVisualKind.VIDEO -> {
            val cached = remember(quoted.attachmentPath) { MediaThumbnailCache.getVideo(quoted.attachmentPath) }
            val thumb by produceState(cached, quoted.attachmentPath) {
                if (value == null && quoted.attachmentPath.isNotBlank()) {
                    val decoded = withContext(Dispatchers.IO) {
                        val tb = attachmentReader.extractVideoThumbnailBytes(quoted.attachmentPath) ?: return@withContext null
                        BitmapFactory.decodeByteArray(tb, 0, tb.size)
                    }
                    if (decoded != null) MediaThumbnailCache.putVideo(quoted.attachmentPath, decoded)
                    value = decoded
                }
            }
            SharedReplyMediaThumbnail(bitmap = thumb?.asImageBitmap(), isVideo = true)
        }
        ReplyQuoteVisualKind.AUDIO -> {
            if (onToggleVoicePlay != null) {
                SharedReplyVoicePlayButton(isPlaying = isPlayingAudio, onTogglePlay = onToggleVoicePlay)
            } else {
                SharedReplyVoiceBadge()
            }
        }
        ReplyQuoteVisualKind.FILE -> SharedReplyFileIcon()
        else -> Unit
    }
}
