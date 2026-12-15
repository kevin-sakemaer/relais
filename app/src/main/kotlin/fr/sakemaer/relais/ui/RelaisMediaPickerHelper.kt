package fr.sakemaer.relais.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import fr.sakemaer.relais.R
import fr.sakemaer.relais.data.db.MessageKind
import fr.sakemaer.relais.data.db.RelaisDatabase
import fr.sakemaer.relais.features.media.data.RelaisMediaHelper
import fr.sakemaer.relais.features.media.data.VideoTranscoder
import fr.sakemaer.relais.features.messaging.domain.MessageAttachmentPolicy
import fr.sakemaer.relais.features.messaging.domain.MessageLinkParser
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.service.RelaisOutboundGateway

data class SharedPayload(
    val text: String? = null,
    val streamUri: Uri? = null,
    val mimeType: String = "*/*",
)

object RelaisMediaPickerHelper {

    suspend fun sendPickedMediaUri(
        context: Context,
        uri: Uri,
        conversationId: String,
        isGroup: Boolean,
        db: RelaisDatabase,
        outboundGateway: RelaisOutboundGateway,
    ): Boolean {
        val mime = context.contentResolver.getType(uri).orEmpty().lowercase()
        val isVideo = mime.startsWith("video/")
        val prep = if (isVideo) {
            VideoTranscoder.transcodeToCompactMp4(context, uri)
        } else {
            RelaisMediaHelper.prepareImage(context, uri)
        } ?: return false

        val ext = prep.fileName.substringAfterLast('.', if (isVideo) "mp4" else "jpg")
        val storedPath = db.vault.attachments.storeBytes(ext, prep.bytes) ?: return false
        outboundGateway.sendMediaMessage(
            conversationId = conversationId,
            isGroup = isGroup,
            kind = if (isVideo) MessageKind.VIDEO else MessageKind.IMAGE,
            attachmentPath = storedPath,
            attachmentMime = prep.mimeType,
            attachmentName = prep.fileName,
            attachmentSizeBytes = prep.bytes.size.toLong(),
            mediaDurationMs = prep.durationMs,
        )
        return true
    }

    fun sendArbitraryFileUri(
        context: Context,
        uri: Uri,
        conversationId: String,
        isGroup: Boolean,
        db: RelaisDatabase,
        outboundGateway: RelaisOutboundGateway,
    ): Boolean {
        val prep = RelaisMediaHelper.prepareArbitraryFile(context, uri) ?: return false
        val mimeLower = prep.mimeType.trim().lowercase()
        val sniffExt = MessageAttachmentPolicy.sniffImageFormatExt(prep.bytes)
        val isImage = mimeLower.startsWith("image/") ||
            LxmfAttachmentsCodec.isImageFileName(prep.fileName) ||
            sniffExt != null
        val isVideo = !isImage && (mimeLower.startsWith("video/") || LxmfAttachmentsCodec.isVideoFileName(prep.fileName))
        val finalPrep = if (isImage) RelaisMediaHelper.prepareImage(context, uri) ?: prep else prep
        val fallbackExt = when {
            isImage -> sniffExt ?: "jpg"
            isVideo -> "mp4"
            else -> "bin"
        }
        val ext = finalPrep.fileName.substringAfterLast('.', fallbackExt).lowercase()
        val storedPath = db.vault.attachments.storeBytes(ext, finalPrep.bytes) ?: return false
        val kind = when {
            isImage -> MessageKind.IMAGE
            isVideo -> MessageKind.VIDEO
            else -> MessageKind.FILE
        }
        val durationMs = if (isVideo) {
            val tmp = java.io.File.createTempFile("relais_pick_vid_", ".$ext", context.cacheDir)
            try {
                tmp.writeBytes(finalPrep.bytes)
                RelaisMediaHelper.extractVideoDurationAndThumb(tmp).first
            } finally {
                tmp.delete()
            }
        } else 0L
        outboundGateway.sendMediaMessage(
            conversationId = conversationId,
            isGroup = isGroup,
            kind = kind,
            attachmentPath = storedPath,
            attachmentMime = finalPrep.mimeType,
            attachmentName = finalPrep.fileName,
            attachmentSizeBytes = finalPrep.bytes.size.toLong(),
            mediaDurationMs = durationMs,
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
