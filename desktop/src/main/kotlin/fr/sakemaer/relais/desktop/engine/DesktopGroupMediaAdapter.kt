package fr.sakemaer.relais.desktop.engine

import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.platform.DesktopMediaAndTileHelper
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.desktop.platform.DesktopVideoTranscoder
import fr.sakemaer.relais.features.media.domain.EffectiveMediaProfile
import fr.sakemaer.relais.features.media.domain.MediaQualityPolicy
import fr.sakemaer.relais.features.media.domain.MediaQualityTier
import fr.sakemaer.relais.features.messaging.domain.ForwardImageWireMode
import fr.sakemaer.relais.features.messaging.domain.MessageForwardPolicy
import fr.sakemaer.relais.reticulum.crypto.StreamedBinary
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import java.io.File
import java.util.UUID

internal object DesktopGroupMediaAdapter {

    fun resolveTargetProfile(
        targetHex: String,
        identityDao: DesktopIdentityNetworkDao,
        transport: RnsTransport?,
        routeTracker: DesktopRouteTracker,
    ): EffectiveMediaProfile {
        val mode = identityDao.loadAppSettings().mediaQualityMode
        val onlineTypes = transport?.getRegisteredInterfaces().orEmpty()
            .filter { it.isOnline }
            .map { it.kind.name }
            .ifEmpty { identityDao.getInterfaces().filter { it.enabled }.map { it.type.ifBlank { it.id } } }
        val route = routeTracker.resolvePeerRoute(targetHex, transport, identityDao)
        val metric = transport?.linkMetrics?.get(targetHex.trim().lowercase())
        return MediaQualityPolicy.resolveProfile(mode, route, onlineTypes, metric?.negotiatedMtu, metric?.rttMs)
    }

    fun buildAdaptedFieldsForTarget(
        msg: SharedMessage,
        targetProfile: EffectiveMediaProfile,
        baseFields: LinkedHashMap<Int, Any?>,
        vault: DesktopVault,
        variantCache: MutableMap<MediaQualityTier, LinkedHashMap<Int, Any?>>,
        tempFiles: MutableList<File> = ArrayList(),
    ): LinkedHashMap<Int, Any?> {
        if (msg.attachmentPath.isBlank()) return baseFields
        if (msg.kind != SharedMessageKind.IMAGE && msg.kind != SharedMessageKind.VIDEO) return baseFields
        variantCache[targetProfile.tier]?.let { return it }

        val adapted = when (msg.kind) {
            SharedMessageKind.IMAGE -> adaptImage(msg, targetProfile, baseFields, vault)
            SharedMessageKind.VIDEO -> adaptVideo(msg, targetProfile, baseFields, vault, tempFiles)
            else -> baseFields
        }
        variantCache[targetProfile.tier] = adapted
        return adapted
    }

    private fun adaptImage(
        msg: SharedMessage,
        profile: EffectiveMediaProfile,
        baseFields: LinkedHashMap<Int, Any?>,
        vault: DesktopVault,
    ): LinkedHashMap<Int, Any?> {
        if (profile.tier == MediaQualityTier.ULTRA_4K) return baseFields
        val raw = vault.readAttachmentBytes(msg.attachmentPath) ?: return baseFields
        val helper = DesktopMediaAndTileHelper(vault.dirs, vault)
        val (scaledBytes, outName) = helper.prepareImageBytes(raw, msg.attachmentName.ifBlank { "photo.jpg" }, profile.imageMaxDimPx, profile.imageJpegQuality)
        if (scaledBytes.size >= raw.size && profile.tier != MediaQualityTier.LOW_LORA) return baseFields
        return LinkedHashMap(baseFields).apply {
            remove(LxmfConstants.FIELD_IMAGE)
            remove(LxmfConstants.FIELD_FILE_ATTACHMENTS)
            if (MessageForwardPolicy.resolveImageWireMode(scaledBytes.size.toLong()) == ForwardImageWireMode.LXMF_IMAGE) {
                putAll(LxmfAttachmentsCodec.encodeFields(image = LxmfAttachmentsCodec.ImageAttachment(outName.substringAfterLast('.', "jpg"), scaledBytes)))
            } else {
                putAll(LxmfAttachmentsCodec.encodeFields(files = listOf(LxmfAttachmentsCodec.FileAttachment(outName, scaledBytes))))
            }
        }
    }

    private fun adaptVideo(
        msg: SharedMessage,
        profile: EffectiveMediaProfile,
        baseFields: LinkedHashMap<Int, Any?>,
        vault: DesktopVault,
        tempFiles: MutableList<File>,
    ): LinkedHashMap<Int, Any?> {
        if (profile.tier == MediaQualityTier.ULTRA_4K || !profile.videoEnabled) return baseFields
        val tmpSrc = File(vault.dirs.exportCacheDir, "grp_src_${UUID.randomUUID().toString().take(8)}.mp4")
        if (!vault.exportAttachmentToFile(msg.attachmentPath, tmpSrc)) return baseFields
        return try {
            val origLen = tmpSrc.length()
            val tx = DesktopVideoTranscoder.transcodeIfNeeded(tmpSrc, profile, vault.dirs.exportCacheDir) ?: return baseFields
            if (tx.file.length() >= origLen) {
                if (tx.isTempFile) runCatching { tx.file.delete() }
                return baseFields
            }
            if (!tx.isTempFile) return baseFields
            tempFiles.add(tx.file)
            val outName = msg.attachmentName.substringBeforeLast('.').ifBlank { "video" } + ".mp4"
            LinkedHashMap(baseFields).apply {
                remove(LxmfConstants.FIELD_FILE_ATTACHMENTS)
                putAll(LxmfAttachmentsCodec.encodeStreamedFileField(outName, StreamedBinary(tx.file, tx.file.length())))
            }
        } finally {
            runCatching { tmpSrc.delete() }
        }
    }
}
