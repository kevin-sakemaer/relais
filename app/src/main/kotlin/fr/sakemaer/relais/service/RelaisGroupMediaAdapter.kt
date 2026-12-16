package fr.sakemaer.relais.service

import android.content.Context
import fr.sakemaer.relais.data.db.ContactsAndGroupsDao
import fr.sakemaer.relais.data.db.IdentityAndSettingsDao
import fr.sakemaer.relais.data.db.MessageKind
import fr.sakemaer.relais.data.db.MessageRow
import fr.sakemaer.relais.data.db.RelaisDatabase
import fr.sakemaer.relais.features.media.data.VideoTranscoder
import fr.sakemaer.relais.features.media.domain.EffectiveMediaProfile
import fr.sakemaer.relais.features.media.domain.MediaQualityPolicy
import fr.sakemaer.relais.features.media.domain.MediaQualityTier
import fr.sakemaer.relais.features.messaging.domain.ForwardImageWireMode
import fr.sakemaer.relais.features.messaging.domain.MessageForwardPolicy
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteClassifier
import fr.sakemaer.relais.reticulum.crypto.StreamedBinary
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.media.ExifStripper
import java.io.File
import java.util.UUID

internal object RelaisGroupMediaAdapter {

    fun resolveProfileForTarget(
        db: RelaisDatabase,
        targetHex: String,
        isSelfNote: Boolean = false,
    ): EffectiveMediaProfile {
        val clean = targetHex.trim().lowercase()
        val route = if (!isSelfNote && clean.isNotEmpty()) {
            RelaisRuntimeState.peerRoutes.value[clean]?.let {
                PeerRouteClassifier.fromRoute(it.interfaceType, it.interfaceId, it.hops)
            }
        } else null
        val onlineTypes = RelaisRuntimeState.snapshot.value.interfaceStatuses
            .filter { it.online }
            .map { it.type }
        val metric = if (!isSelfNote && clean.isNotEmpty()) RelaisRuntimeState.peerLinkMetrics.value[clean] else null
        return MediaQualityPolicy.resolveProfile(
            mode = IdentityAndSettingsDao(db).getMediaQualityMode(),
            peerRoute = route,
            onlineInterfaceTypes = onlineTypes,
            lastLinkMtu = metric?.negotiatedMtu,
            lastLinkRttMs = metric?.rttMs,
            isSelfNote = isSelfNote,
        )
    }

    fun resolveProfileForGroup(
        db: RelaisDatabase,
        contactsDao: ContactsAndGroupsDao,
        groupId: String,
        localDestHex: String,
    ): EffectiveMediaProfile {
        val mode = IdentityAndSettingsDao(db).getMediaQualityMode()
        val onlineTypes = RelaisRuntimeState.snapshot.value.interfaceStatuses
            .filter { it.online }
            .map { it.type }
        val members = contactsDao.listGroupMembers(groupId, activeOnly = true)
            .map { it.memberDestHash.trim().lowercase() }
            .filter { it.isNotEmpty() && !it.equals(localDestHex.trim(), ignoreCase = true) }
        val memberProfiles = members.map { resolveProfileForTarget(db, it) }
        return MediaQualityPolicy.resolveHighestGroupProfile(mode, memberProfiles, onlineTypes)
    }

    suspend fun buildAdaptedFieldsForTarget(
        appContext: Context?,
        db: RelaisDatabase,
        msg: MessageRow,
        targetProfile: EffectiveMediaProfile,
        baseFields: Map<Int, Any?>,
        variantCache: MutableMap<MediaQualityTier, Map<Int, Any?>>,
        tempFiles: MutableList<File> = ArrayList(),
    ): Map<Int, Any?> {
        if (msg.attachmentPath.isBlank()) return baseFields
        if (msg.messageKind != MessageKind.IMAGE && msg.messageKind != MessageKind.VIDEO) return baseFields
        variantCache[targetProfile.tier]?.let { return it }

        val adapted: Map<Int, Any?> = when (msg.messageKind) {
            MessageKind.IMAGE -> adaptImageFields(db, msg, targetProfile, baseFields)
            MessageKind.VIDEO -> adaptVideoFields(appContext, db, msg, targetProfile, baseFields, tempFiles)
            else -> baseFields
        }
        variantCache[targetProfile.tier] = adapted
        return adapted
    }

    private fun adaptImageFields(
        db: RelaisDatabase,
        msg: MessageRow,
        profile: EffectiveMediaProfile,
        baseFields: Map<Int, Any?>,
    ): Map<Int, Any?> {
        if (profile.tier == MediaQualityTier.ULTRA_4K) return baseFields
        val raw = db.vault.attachments.readBytes(msg.attachmentPath) ?: return baseFields
        val stripped = ExifStripper.stripAndResize(raw, maxDimPx = profile.imageMaxDimPx, quality = profile.imageJpegQuality)
            ?: return baseFields
        if (stripped.bytes.size >= raw.size && profile.tier != MediaQualityTier.LOW_LORA) return baseFields
        val copy = LinkedHashMap(baseFields).apply {
            remove(LxmfConstants.FIELD_IMAGE)
            remove(LxmfConstants.FIELD_FILE_ATTACHMENTS)
        }
        val wireName = msg.attachmentName.substringBeforeLast('.').ifBlank { "photo" } + ".${stripped.formatExt}"
        if (MessageForwardPolicy.resolveImageWireMode(stripped.bytes.size.toLong()) == ForwardImageWireMode.LXMF_IMAGE) {
            copy.putAll(LxmfAttachmentsCodec.encodeFields(image = LxmfAttachmentsCodec.ImageAttachment(stripped.formatExt, stripped.bytes)))
        } else {
            copy.putAll(LxmfAttachmentsCodec.encodeFields(files = listOf(LxmfAttachmentsCodec.FileAttachment(wireName, stripped.bytes))))
        }
        return copy
    }

    private suspend fun adaptVideoFields(
        appContext: Context?,
        db: RelaisDatabase,
        msg: MessageRow,
        profile: EffectiveMediaProfile,
        baseFields: Map<Int, Any?>,
        tempFiles: MutableList<File>,
    ): Map<Int, Any?> {
        if (appContext == null || profile.tier == MediaQualityTier.ULTRA_4K || !profile.videoEnabled) return baseFields
        val tmpSrc = File(appContext.cacheDir, "grp_src_${UUID.randomUUID()}.mp4")
        return try {
            if (!db.vault.attachments.exportDecryptedToTempFile(msg.attachmentPath, tmpSrc)) return baseFields
            val origLen = tmpSrc.length()
            val tx = VideoTranscoder.transcodeFileToProfileFile(appContext, tmpSrc, msg.attachmentName.ifBlank { "video.mp4" }, profile)
                ?: return baseFields
            if (tx.sizeBytes >= origLen) {
                runCatching { tx.file.delete() }
                return baseFields
            }
            tempFiles.add(tx.file)
            LinkedHashMap(baseFields).apply {
                remove(LxmfConstants.FIELD_FILE_ATTACHMENTS)
                putAll(LxmfAttachmentsCodec.encodeStreamedFileField(tx.fileName, StreamedBinary(tx.file, tx.sizeBytes)))
            }
        } finally {
            tmpSrc.delete()
        }
    }
}
