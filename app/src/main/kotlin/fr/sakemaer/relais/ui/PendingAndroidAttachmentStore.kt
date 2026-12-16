package fr.sakemaer.relais.ui

import android.content.Context
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import fr.sakemaer.relais.R
import fr.sakemaer.relais.data.db.RelaisDatabase
import fr.sakemaer.relais.features.media.data.RelaisMediaHelper
import fr.sakemaer.relais.features.media.data.RelaisVideoPreviewExtractor
import fr.sakemaer.relais.features.media.presentation.decodeScaledImageBitmap
import fr.sakemaer.relais.features.messaging.domain.PendingAttachmentDisplay
import fr.sakemaer.relais.features.messaging.domain.PendingAttachmentKind
import fr.sakemaer.relais.features.messaging.domain.PendingAttachmentPolicy
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.service.RelaisOutboundGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class PendingAndroidAttachment(
    val conversationId: String,
    val isGroup: Boolean,
    val uri: Uri,
    val isDocumentFile: Boolean,
    val display: PendingAttachmentDisplay,
    val previewBitmap: ImageBitmap? = null,
    val tempSourceFile: File? = null,
)

internal object PendingAndroidAttachmentStore {

    private const val PREVIEW_MAX_DIM_PX = 1280
    private const val MAX_INLINE_IMAGE_BYTES = 64L * 1024L * 1024L

    private val _byConversation = MutableStateFlow<Map<String, PendingAndroidAttachment>>(emptyMap())
    val byConversation: StateFlow<Map<String, PendingAndroidAttachment>> = _byConversation.asStateFlow()

    private val _preparingConversations = MutableStateFlow<Set<String>>(emptySet())
    val preparingConversations: StateFlow<Set<String>> = _preparingConversations.asStateFlow()

    private val prefillDrafts = ConcurrentHashMap<String, String>()

    fun setPreparing(conversationId: String, preparing: Boolean) {
        val key = conversationId.trim().lowercase()
        _preparingConversations.update { cur -> if (preparing) cur + key else cur - key }
    }

    fun queuePrefillDraft(conversationId: String, text: String) {
        val key = conversationId.trim().lowercase()
        if (text.isNotBlank()) prefillDrafts[key] = text
    }

    fun consumePrefillDraft(conversationId: String): String? =
        prefillDrafts.remove(conversationId.trim().lowercase())

    fun stageFromUri(
        context: Context,
        uri: Uri,
        conversationId: String,
        isGroup: Boolean,
        isDocumentFile: Boolean,
        db: RelaisDatabase,
        tempSourceFile: File? = null,
    ): Boolean {
        val mime = runCatching { context.contentResolver.getType(uri).orEmpty() }.getOrDefault("")
        val defaultName = tempSourceFile?.name ?: if (mime.startsWith("image/")) "photo.jpg" else "file.bin"
        val fileName = RelaisMediaHelper.readFileName(context, uri, defaultName)
        val sizeBytes = RelaisMediaHelper.readFileSize(context, uri) ?: tempSourceFile?.length() ?: 0L
        var kind = PendingAttachmentPolicy.classifyKind(
            mimeType = mime,
            fileName = fileName,
            isImageHint = LxmfAttachmentsCodec.isImageFileName(fileName),
            isVideoHint = LxmfAttachmentsCodec.isVideoFileName(fileName),
        )
        val profile = RelaisMediaPickerHelper.resolveEffectiveMediaProfile(conversationId, isGroup, db)
        if (kind == PendingAttachmentKind.VIDEO && !profile.videoEnabled) {
            tempSourceFile?.delete()
            toastOnMain(context, R.string.attach_video_blocked_toast)
            return false
        }
        if (kind == PendingAttachmentKind.IMAGE && isDocumentFile && sizeBytes > MAX_INLINE_IMAGE_BYTES) {
            kind = PendingAttachmentKind.FILE
        }
        if (kind == PendingAttachmentKind.FILE && sizeBytes > profile.maxFileBytes) {
            tempSourceFile?.delete()
            toastOnMain(
                context,
                if (profile.isLoraConstrained) R.string.attach_file_too_large_lora_toast else R.string.media_file_too_large,
            )
            return false
        }
        var durationMs = 0L
        val previewBmp: ImageBitmap? = when (kind) {
            PendingAttachmentKind.IMAGE -> if (sizeBytes <= MAX_INLINE_IMAGE_BYTES) decodePreviewImage(context, uri) else null
            PendingAttachmentKind.VIDEO -> {
                val preview = RelaisVideoPreviewExtractor.extractFromUri(context, uri)
                durationMs = preview.durationMs
                preview.thumbJpegBytes?.let { decodeScaledImageBitmap(it, PREVIEW_MAX_DIM_PX)?.asImageBitmap() }
            }
            PendingAttachmentKind.FILE -> null
        }
        val key = conversationId.trim().lowercase()
        val entry = PendingAndroidAttachment(
            conversationId = key,
            isGroup = isGroup,
            uri = uri,
            isDocumentFile = isDocumentFile,
            display = PendingAttachmentDisplay(kind, fileName, sizeBytes, durationMs),
            previewBitmap = previewBmp,
            tempSourceFile = tempSourceFile,
        )
        var evictedFile: File? = null
        _byConversation.update { cur ->
            val prev = cur[key]
            if (prev?.tempSourceFile != null && prev.tempSourceFile != tempSourceFile) {
                evictedFile = prev.tempSourceFile
            }
            cur + (key to entry)
        }
        evictedFile?.delete()
        return true
    }

    fun remove(conversationId: String) {
        val key = conversationId.trim().lowercase()
        var removedFile: File? = null
        _byConversation.update { cur ->
            removedFile = cur[key]?.tempSourceFile
            cur - key
        }
        removedFile?.delete()
    }

    fun take(conversationId: String): PendingAndroidAttachment? {
        val key = conversationId.trim().lowercase()
        var taken: PendingAndroidAttachment? = null
        _byConversation.update { cur ->
            taken = cur[key]
            if (taken == null) cur else cur - key
        }
        return taken
    }

    fun dispatchIfStaged(
        scope: CoroutineScope,
        context: Context,
        conversationId: String,
        isGroup: Boolean,
        caption: String,
        replyHash: String,
        replyQuote: String,
        db: RelaisDatabase,
        outboundGateway: RelaisOutboundGateway,
    ): Boolean {
        val staged = take(conversationId) ?: return false
        setPreparing(conversationId, true)
        scope.launch(Dispatchers.IO) {
            try {
                if (staged.isDocumentFile) {
                    RelaisMediaPickerHelper.sendArbitraryFileUri(context, staged.uri, conversationId, isGroup, db, outboundGateway, caption, replyHash, replyQuote)
                } else {
                    RelaisMediaPickerHelper.sendPickedMediaUri(context, staged.uri, conversationId, isGroup, db, outboundGateway, caption, replyHash, replyQuote)
                }
            } finally {
                staged.tempSourceFile?.delete()
                setPreparing(conversationId, false)
            }
        }
        return true
    }

    fun clearAll() {
        prefillDrafts.clear()
        val existing = _byConversation.value.values.toList()
        _byConversation.value = emptyMap()
        _preparingConversations.value = emptySet()
        existing.forEach { it.tempSourceFile?.delete() }
    }

    private fun decodePreviewImage(context: Context, uri: Uri): ImageBitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val bmp = runCatching {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val maxSide = maxOf(info.size.width, info.size.height)
                    if (maxSide > PREVIEW_MAX_DIM_PX) {
                        val ratio = PREVIEW_MAX_DIM_PX.toFloat() / maxSide.toFloat()
                        decoder.setTargetSize(
                            (info.size.width * ratio).toInt().coerceAtLeast(1),
                            (info.size.height * ratio).toInt().coerceAtLeast(1),
                        )
                    }
                }
            }.getOrNull()
            if (bmp != null) return bmp.asImageBitmap()
        }
        val raw = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            ?: return null
        return decodeScaledImageBitmap(raw, PREVIEW_MAX_DIM_PX)?.asImageBitmap()
    }

    private fun toastOnMain(context: Context, resId: Int) {
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(context, context.getString(resId), Toast.LENGTH_SHORT).show()
        }
    }
}
