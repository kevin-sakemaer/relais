package fr.sakemaer.relais.desktop.engine

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.platform.DesktopMediaAndTileHelper
import fr.sakemaer.relais.desktop.platform.DesktopMediaPreviewExtractor
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.features.media.domain.EffectiveMediaProfile
import fr.sakemaer.relais.features.messaging.domain.PendingAttachmentDisplay
import fr.sakemaer.relais.features.messaging.domain.PendingAttachmentKind
import fr.sakemaer.relais.features.messaging.domain.PendingAttachmentPolicy
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.i18n.SharedStringsCatalog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.skia.Image
import java.io.File
import java.util.Locale

data class DesktopPendingAttachment(
    val file: File,
    val display: PendingAttachmentDisplay,
    val previewBitmap: ImageBitmap? = null,
)

internal object DesktopPendingAttachmentHelper {

    private const val MAX_INLINE_IMAGE_BYTES = 64L * 1024L * 1024L
    private const val PREVIEW_RESIZE_THRESHOLD_BYTES = 4L * 1024L * 1024L
    private const val PREVIEW_MAX_DIM_PX = 1280

    sealed interface StageOutcome {
        data class Staged(val attachment: DesktopPendingAttachment) : StageOutcome
        data class Blocked(val errorToast: String) : StageOutcome
    }

    fun stageAsync(
        scope: CoroutineScope,
        state: MutableStateFlow<DesktopUiState>,
        convId: String,
        isGroup: Boolean,
        file: File,
        engine: DesktopNodeEngine,
        identityDao: DesktopIdentityNetworkDao,
        contactsDao: DesktopContactsGroupsDao,
        media: DesktopMediaAndTileHelper,
        vault: DesktopVault,
        onErrorToast: (String) -> Unit,
    ) {
        state.update { it.withPreparingMedia(convId, true) }
        scope.launch {
            try {
                val route = if (!isGroup) engine.resolvePeerRoute(convId) else null
                val profile = DesktopMediaSendHelper.resolveEffectiveProfile(convId, isGroup, route, engine.onlineInterfaceSummaries(), identityDao, engine.transport, contactsDao, engine::resolvePeerRoute)
                when (val res = stageFile(file, profile, media, vault.dirs.exportCacheDir)) {
                    is StageOutcome.Blocked -> onErrorToast(res.errorToast)
                    is StageOutcome.Staged -> state.update { it.withPendingAttachment(convId, res.attachment) }
                    null -> Unit
                }
            } finally {
                state.update { it.withPreparingMedia(convId, false) }
            }
        }
    }

    fun sendStagedAsync(
        scope: CoroutineScope,
        state: MutableStateFlow<DesktopUiState>,
        convId: String,
        isGroup: Boolean,
        file: File,
        caption: String,
        replyTo: SharedMessage?,
        engine: DesktopNodeEngine,
        identityDao: DesktopIdentityNetworkDao,
        contactsDao: DesktopContactsGroupsDao,
        media: DesktopMediaAndTileHelper,
        vault: DesktopVault,
        onErrorToast: (String) -> Unit,
    ) {
        scope.launch {
            try {
                sendStagedAttachment(convId, isGroup, file, caption, replyTo, engine, identityDao, contactsDao, media, vault)?.let(onErrorToast)
            } finally {
                state.update { it.withPreparingMedia(convId, false) }
            }
        }
    }

    fun stageFile(
        file: File,
        profile: EffectiveMediaProfile,
        media: DesktopMediaAndTileHelper,
        tempDir: File,
    ): StageOutcome? {
        if (!file.isFile) return null
        val fileSize = runCatching { file.length() }.getOrDefault(0L)
        if (fileSize <= 0L) return null
        val isImg = LxmfAttachmentsCodec.isImageFileName(file.name)
        val isVid = LxmfAttachmentsCodec.isVideoFileName(file.name)
        val kind = PendingAttachmentPolicy.classifyKind(
            mimeType = LxmfAttachmentsCodec.guessMimeForFileName(file.name),
            fileName = file.name,
            isImageHint = isImg,
            isVideoHint = isVid,
        )
        if (kind == PendingAttachmentKind.VIDEO && !profile.videoEnabled) {
            return StageOutcome.Blocked(
                SharedStringsCatalog.resolve("attach_video_blocked_toast", Locale.getDefault().language),
            )
        }
        if (kind == PendingAttachmentKind.IMAGE && fileSize > MAX_INLINE_IMAGE_BYTES) {
            return StageOutcome.Blocked("Image exceeds maximum allowed source size")
        }
        if (kind == PendingAttachmentKind.FILE && fileSize > profile.maxFileBytes) {
            val msg = if (profile.isLoraConstrained) {
                SharedStringsCatalog.resolve("attach_file_too_large_lora_toast", Locale.getDefault().language)
            } else {
                "File too large (max ${profile.maxFileBytes / (1024L * 1024L)} MiB)"
            }
            return StageOutcome.Blocked(msg)
        }
        var durationMs = 0L
        val previewBmp: ImageBitmap? = when (kind) {
            PendingAttachmentKind.IMAGE -> runCatching {
                val raw = file.readBytes()
                val previewBytes = if (raw.size > PREVIEW_RESIZE_THRESHOLD_BYTES) {
                    media.prepareImageBytes(raw, file.name, PREVIEW_MAX_DIM_PX, 88).first
                } else raw
                Image.makeFromEncoded(previewBytes).toComposeImageBitmap()
            }.getOrNull()
            PendingAttachmentKind.VIDEO -> {
                val preview = DesktopMediaPreviewExtractor.extractVideoPreview(file, tempDir)
                durationMs = preview.durationMs
                preview.thumbJpegBytes?.let { bytes ->
                    runCatching { Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()
                }
            }
            PendingAttachmentKind.FILE -> null
        }
        return StageOutcome.Staged(
            DesktopPendingAttachment(
                file = file,
                display = PendingAttachmentDisplay(kind, file.name, fileSize, durationMs),
                previewBitmap = previewBmp,
            ),
        )
    }

    suspend fun sendStagedAttachment(
        convId: String,
        isGroup: Boolean,
        file: File,
        caption: String,
        replyTo: SharedMessage?,
        engine: DesktopNodeEngine,
        identityDao: DesktopIdentityNetworkDao,
        contactsDao: DesktopContactsGroupsDao,
        media: DesktopMediaAndTileHelper,
        vault: DesktopVault,
    ): String? {
        engine.ensurePeerLinkMetricsBeforeMedia(convId, isGroup)
        val route = if (!isGroup) engine.resolvePeerRoute(convId) else null
        val profile = DesktopMediaSendHelper.resolveEffectiveProfile(
            convId, isGroup, route, engine.onlineInterfaceSummaries(), identityDao, engine.transport, contactsDao, engine::resolvePeerRoute,
        )
        return when (val res = DesktopMediaSendHelper.prepareFileToSend(file, profile, media, vault.dirs.exportCacheDir)) {
            is DesktopMediaSendHelper.PrepareOutcome.Blocked -> res.errorToast
            is DesktopMediaSendHelper.PrepareOutcome.Ready -> {
                engine.sendPreparedAttachment(convId, isGroup, res.attachment, caption = caption, replyTo = replyTo)
                null
            }
            null -> null
        }
    }
}
