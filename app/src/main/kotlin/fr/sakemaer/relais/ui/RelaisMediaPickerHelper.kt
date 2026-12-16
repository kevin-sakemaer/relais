package fr.sakemaer.relais.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import fr.sakemaer.relais.R
import fr.sakemaer.relais.data.db.ContactsAndGroupsDao
import fr.sakemaer.relais.data.db.IdentityAndSettingsDao
import fr.sakemaer.relais.data.db.MessageKind
import fr.sakemaer.relais.data.db.RelaisDatabase
import fr.sakemaer.relais.features.media.data.RelaisMediaHelper
import fr.sakemaer.relais.features.media.data.RelaisVideoPreviewExtractor
import fr.sakemaer.relais.features.media.data.VideoTranscoder
import fr.sakemaer.relais.features.media.domain.EffectiveMediaProfile
import fr.sakemaer.relais.features.media.domain.MediaPreviewMetadata
import fr.sakemaer.relais.features.media.domain.MediaQualityPolicy
import fr.sakemaer.relais.features.messaging.domain.MessageAttachmentPolicy
import fr.sakemaer.relais.features.messaging.domain.MessageLinkParser
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteClassifier
import fr.sakemaer.relais.features.messaging.domain.model.SelfNoteConversation
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.service.RelaisGroupMediaAdapter
import fr.sakemaer.relais.service.RelaisOutboundGateway
import fr.sakemaer.relais.service.RelaisRuntimeState

data class SharedPayload(
    val text: String? = null,
    val streamUri: Uri? = null,
    val mimeType: String = "*/*",
)

object RelaisMediaPickerHelper {

    fun resolveEffectiveMediaProfile(
        conversationId: String,
        isGroup: Boolean,
        db: RelaisDatabase,
    ): EffectiveMediaProfile {
        if (isGroup) {
            val localHex = IdentityAndSettingsDao(db).getLocalIdentityRow()?.lxmfDestHash.orEmpty()
            return RelaisGroupMediaAdapter.resolveProfileForGroup(db, ContactsAndGroupsDao(db), conversationId, localHex)
        }
        val clean = conversationId.trim().lowercase()
        val isSelfNote = SelfNoteConversation.isSelfNote(clean)
        return RelaisGroupMediaAdapter.resolveProfileForTarget(db, clean, isSelfNote)
    }

    private fun toastOnMain(context: Context, resId: Int) {
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(context, context.getString(resId), Toast.LENGTH_SHORT).show()
        }
    }

    suspend fun sendPickedMediaUri(
        context: Context,
        uri: Uri,
        conversationId: String,
        isGroup: Boolean,
        db: RelaisDatabase,
        outboundGateway: RelaisOutboundGateway,
        caption: String = "",
        replyToHash: String = "",
        replyQuote: String = "",
    ): Boolean {
        outboundGateway.ensurePeerLinkMetricsBeforeMedia(conversationId, isGroup)
        val profile = resolveEffectiveMediaProfile(conversationId, isGroup, db)
        val mime = context.contentResolver.getType(uri).orEmpty().lowercase()
        val isVideo = mime.startsWith("video/")
        if (isVideo && !profile.videoEnabled) {
            toastOnMain(context, R.string.attach_video_blocked_toast)
            return false
        }
        if (isVideo) {
            val prep = VideoTranscoder.transcodeToCompactMp4File(context, uri, profile) ?: return false
            val preview = RelaisVideoPreviewExtractor.extractFromFile(prep.file)
            val storedPath = try {
                java.io.FileInputStream(prep.file).use { db.vault.attachments.storeStream("mp4", it) }
            } finally {
                prep.file.delete()
            } ?: return false
            preview.thumbJpegBytes?.let { db.vault.attachments.storeThumbnailBytes(storedPath, it) }
            outboundGateway.sendMediaMessage(
                conversationId = conversationId,
                isGroup = isGroup,
                kind = MessageKind.VIDEO,
                attachmentPath = storedPath,
                attachmentMime = prep.mimeType,
                attachmentName = prep.fileName,
                attachmentSizeBytes = prep.sizeBytes,
                mediaDurationMs = preview.durationMs.takeIf { it > 0L } ?: prep.durationMs,
                caption = caption,
                metadataJson = MediaPreviewMetadata.encode(preview.width, preview.height),
                replyToHash = replyToHash,
                replyQuote = replyQuote,
            )
            return true
        }
        val prep = RelaisMediaHelper.prepareImage(context, uri, profile.imageMaxDimPx, profile.imageJpegQuality) ?: return false
        val ext = prep.fileName.substringAfterLast('.', "jpg")
        val storedPath = db.vault.attachments.storeBytes(ext, prep.bytes) ?: return false
        val (imgW, imgH) = RelaisVideoPreviewExtractor.readImageDimensions(prep.bytes)
        outboundGateway.sendMediaMessage(
            conversationId = conversationId,
            isGroup = isGroup,
            kind = MessageKind.IMAGE,
            attachmentPath = storedPath,
            attachmentMime = prep.mimeType,
            attachmentName = prep.fileName,
            attachmentSizeBytes = prep.bytes.size.toLong(),
            mediaDurationMs = prep.durationMs,
            caption = caption,
            metadataJson = MediaPreviewMetadata.encode(imgW, imgH),
            replyToHash = replyToHash,
            replyQuote = replyQuote,
        )
        return true
    }

    suspend fun sendArbitraryFileUri(
        context: Context,
        uri: Uri,
        conversationId: String,
        isGroup: Boolean,
        db: RelaisDatabase,
        outboundGateway: RelaisOutboundGateway,
        caption: String = "",
        replyToHash: String = "",
        replyQuote: String = "",
    ): Boolean {
        outboundGateway.ensurePeerLinkMetricsBeforeMedia(conversationId, isGroup)
        val profile = resolveEffectiveMediaProfile(conversationId, isGroup, db)
        val mimeHint = context.contentResolver.getType(uri).orEmpty().lowercase()
        val nameHint = RelaisMediaHelper.readFileName(context, uri, "file.bin")
        val likelyVideo = mimeHint.startsWith("video/") || LxmfAttachmentsCodec.isVideoFileName(nameHint)
        if (likelyVideo && !profile.videoEnabled) {
            toastOnMain(context, R.string.attach_video_blocked_toast)
            return false
        }
        val isLikelyImage = mimeHint.startsWith("image/") || LxmfAttachmentsCodec.isImageFileName(nameHint)
        if (isLikelyImage) {
            val declared = RelaisMediaHelper.readFileSize(context, uri)
            if (declared == null || declared <= 64L * 1024L * 1024L) {
                val imgPrep = RelaisMediaHelper.prepareImage(context, uri, profile.imageMaxDimPx, profile.imageJpegQuality)
                if (imgPrep != null) {
                    val ext = imgPrep.fileName.substringAfterLast('.', "jpg").lowercase()
                    val stored = db.vault.attachments.storeBytes(ext, imgPrep.bytes) ?: return false
                    val (w, h) = RelaisVideoPreviewExtractor.readImageDimensions(imgPrep.bytes)
                    outboundGateway.sendMediaMessage(
                        conversationId,
                        isGroup,
                        MessageKind.IMAGE,
                        stored,
                        imgPrep.mimeType,
                        imgPrep.fileName,
                        imgPrep.bytes.size.toLong(),
                        0L,
                        caption = caption,
                        metadataJson = MediaPreviewMetadata.encode(w, h),
                        replyToHash = replyToHash,
                        replyQuote = replyQuote,
                    )
                    return true
                }
            }
        }
        val streamed = RelaisMediaHelper.prepareFileStreamToVault(context, uri, db.vault, profile.maxFileBytes) ?: run {
            toastOnMain(
                context,
                if (profile.isLoraConstrained) R.string.attach_file_too_large_lora_toast else R.string.media_file_too_large,
            )
            return false
        }
        val sniffExt = MessageAttachmentPolicy.sniffImageFormatExt(streamed.headerSniff)
        val isImage = sniffExt != null && streamed.sizeBytes <= 64L * 1024L * 1024L
        val isVideo = !isImage && (streamed.mimeType.lowercase().startsWith("video/") || LxmfAttachmentsCodec.isVideoFileName(streamed.fileName))
        if (isVideo && !profile.videoEnabled) {
            db.vault.attachments.deleteFile(streamed.vaultPath)
            toastOnMain(context, R.string.attach_video_blocked_toast)
            return false
        }
        val kind = when {
            isImage -> MessageKind.IMAGE
            isVideo -> MessageKind.VIDEO
            else -> MessageKind.FILE
        }
        outboundGateway.sendMediaMessage(
            conversationId = conversationId,
            isGroup = isGroup,
            kind = kind,
            attachmentPath = streamed.vaultPath,
            attachmentMime = streamed.mimeType,
            attachmentName = streamed.fileName,
            attachmentSizeBytes = streamed.sizeBytes,
            mediaDurationMs = streamed.durationMs,
            caption = caption,
            metadataJson = if (kind == MessageKind.VIDEO) MediaPreviewMetadata.encode(streamed.width, streamed.height) else "",
            replyToHash = replyToHash,
            replyQuote = replyQuote,
        )
        return true
    }

    @Suppress("DEPRECATION")
    fun parseShareIntent(intent: Intent?): SharedPayload? {
        if (intent?.action != Intent.ACTION_SEND) return null
        val mime = intent.type.orEmpty()
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
        val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
        }
        return if (text.isNullOrBlank() && uri == null) null else SharedPayload(text, uri, mime)
    }

    fun copyToClipboard(context: Context, text: String, toastMsg: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("Relais", text))
        Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
    }

    fun sharePlainText(context: Context, text: String) {
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(i, context.getString(R.string.action_share)))
    }

    @SuppressLint("BatteryLife")
    fun openBatterySettings(context: Context) {
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
        runCatching { context.startActivity(intent) }.onFailure {
            runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }
    }

    fun openAppLocationSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun openFullScreenIntentSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val fsiIntent = Intent(
                Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                Uri.parse("package:${context.packageName}"),
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(fsiIntent) }.isSuccess) return
        }
        val notifIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(notifIntent) }.isFailure) {
            openAppLocationSettings(context)
        }
    }

    fun openOverlayPermissionSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(intent) }.isFailure) {
            openAppLocationSettings(context)
        }
    }

    fun openExternalUrl(context: Context, rawUrl: String): Boolean {
        val url = MessageLinkParser.normalizeBrowserUrl(rawUrl) ?: return false
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(intent) }.onFailure {
            Toast.makeText(context, context.getString(R.string.link_open_failed), Toast.LENGTH_SHORT).show()
        }.isSuccess
    }
}
