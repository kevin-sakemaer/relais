package fr.sakemaer.relais.desktop.engine

import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.platform.DesktopMediaAndTileHelper
import fr.sakemaer.relais.desktop.platform.DesktopMediaPreviewExtractor
import fr.sakemaer.relais.desktop.platform.DesktopVideoTranscoder
import fr.sakemaer.relais.features.media.domain.EffectiveMediaProfile
import fr.sakemaer.relais.features.media.domain.MediaQualityMode
import fr.sakemaer.relais.features.media.domain.MediaQualityPolicy
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo
import fr.sakemaer.relais.features.messaging.domain.model.SelfNoteConversation
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import fr.sakemaer.relais.shared.core.SharedInterfaceConfig
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.i18n.SharedStringsCatalog
import java.io.File
import java.util.Locale

internal object DesktopMediaSendHelper {

    data class PreparedDesktopAttachment(
        val kind: SharedMessageKind,
        val bytes: ByteArray? = null,
        val sourceFile: File? = null,
        val isTempFile: Boolean = false,
        val sizeBytes: Long = bytes?.size?.toLong() ?: sourceFile?.length() ?: 0L,
        val fileName: String,
        val mimeType: String,
        val durationMs: Long = 0L,
        val width: Int = 0,
        val height: Int = 0,
        val thumbJpegBytes: ByteArray? = null,
    )

    sealed interface PrepareOutcome {
        data class Ready(val attachment: PreparedDesktopAttachment) : PrepareOutcome
        data class Blocked(val errorToast: String) : PrepareOutcome
    }

    fun resolveEffectiveProfile(
        convId: String,
        isGroup: Boolean,
        peerRoute: PeerRouteInfo?,
        interfaces: List<SharedInterfaceConfig>,
        identityDao: DesktopIdentityNetworkDao,
        transport: RnsTransport?,
        contactsDao: DesktopContactsGroupsDao? = null,
        routeResolver: ((String) -> PeerRouteInfo?)? = null,
    ): EffectiveMediaProfile {
        val mode = identityDao.loadAppSettings().mediaQualityMode
        val onlineTypes = interfaces.filter { it.isOnline }.map { it.type.ifBlank { it.id } }
        if (isGroup && contactsDao != null && routeResolver != null) {
            val localHex = identityDao.getLocalIdentityRow()?.lxmfDestHex.orEmpty()
            val members = contactsDao.listGroupMembers(convId)
                .map { it.memberDestHash.trim().lowercase() }
                .filter { it.isNotEmpty() && !it.equals(localHex.trim(), ignoreCase = true) }
            val profiles = members.map { m ->
                val mRoute = routeResolver(m)
                val mMetric = transport?.linkMetrics?.get(m)
                MediaQualityPolicy.resolveProfile(mode, mRoute, onlineTypes, mMetric?.negotiatedMtu, mMetric?.rttMs)
            }
            return MediaQualityPolicy.resolveHighestGroupProfile(mode, profiles, onlineTypes)
        }
        val metric = if (!isGroup) transport?.linkMetrics?.get(convId) else null
        val isSelfNote = !isGroup && SelfNoteConversation.isSelfNote(convId)
        return MediaQualityPolicy.resolveProfile(
            mode = mode,
            peerRoute = peerRoute,
            onlineInterfaceTypes = onlineTypes,
            lastLinkMtu = metric?.negotiatedMtu,
            lastLinkRttMs = metric?.rttMs,
            isSelfNote = isSelfNote,
        )
    }

    fun prepareFileToSend(
        file: File,
        profile: EffectiveMediaProfile,
        media: DesktopMediaAndTileHelper,
        tempDir: File = File(System.getProperty("java.io.tmpdir")),
    ): PrepareOutcome? {
        val isImg = LxmfAttachmentsCodec.isImageFileName(file.name)
        val isVid = LxmfAttachmentsCodec.isVideoFileName(file.name)
        if (isVid && !profile.videoEnabled) {
            return PrepareOutcome.Blocked(SharedStringsCatalog.resolve("attach_video_blocked_toast", Locale.getDefault().language))
        }
        val fileSize = runCatching { file.length() }.getOrDefault(0L)
        if (!isImg && !isVid && fileSize > profile.maxFileBytes) {
            val msg = if (profile.isLoraConstrained) {
                SharedStringsCatalog.resolve("attach_file_too_large_lora_toast", Locale.getDefault().language)
            } else {
                "File too large (max ${profile.maxFileBytes / (1024L * 1024L)} MiB)"
            }
            return PrepareOutcome.Blocked(msg)
        }
        val spaceDir = if (tempDir.exists()) tempDir else tempDir.parentFile ?: File(".")
        if (isVid) {
            if (spaceDir.usableSpace < fileSize + 64L * 1024L * 1024L) {
                return PrepareOutcome.Blocked("Insufficient free disk space")
            }
            val tx = DesktopVideoTranscoder.transcodeIfNeeded(file, profile, tempDir)
                ?: return PrepareOutcome.Blocked("Video exceeds max allowed size (${profile.videoMaxBytes / (1024L * 1024L)} MiB)")
            val outName = if (tx.isTempFile) file.name.substringBeforeLast('.') + ".mp4" else file.name
            val outLen = tx.file.length()
            if (spaceDir.usableSpace < outLen + 64L * 1024L * 1024L) {
                if (tx.isTempFile) runCatching { tx.file.delete() }
                return PrepareOutcome.Blocked("Insufficient free disk space")
            }
            val preview = DesktopMediaPreviewExtractor.extractVideoPreview(tx.file, tempDir)
            return PrepareOutcome.Ready(
                PreparedDesktopAttachment(
                    kind = SharedMessageKind.VIDEO,
                    sourceFile = tx.file,
                    isTempFile = tx.isTempFile,
                    sizeBytes = outLen,
                    fileName = outName,
                    mimeType = LxmfAttachmentsCodec.guessMimeForFileName(outName),
                    durationMs = preview.durationMs,
                    width = preview.width,
                    height = preview.height,
                    thumbJpegBytes = preview.thumbJpegBytes,
                ),
            )
        }
        if (isImg) {
            if (fileSize > 64L * 1024L * 1024L) {
                return PrepareOutcome.Blocked("Image exceeds maximum allowed source size")
            }
            val raw = runCatching { file.readBytes() }.getOrNull() ?: return null
            val (bytes, name) = media.prepareImageBytes(raw, file.name, profile.imageMaxDimPx, profile.imageJpegQuality)
            val (imgW, imgH) = DesktopMediaPreviewExtractor.readImageDimensions(bytes)
            return PrepareOutcome.Ready(
                PreparedDesktopAttachment(
                    kind = SharedMessageKind.IMAGE,
                    bytes = bytes,
                    sizeBytes = bytes.size.toLong(),
                    fileName = name,
                    mimeType = LxmfAttachmentsCodec.guessMimeForFileName(name),
                    width = imgW,
                    height = imgH,
                ),
            )
        }
        if (fileSize <= 0L || !file.isFile) return null
        if (spaceDir.usableSpace < fileSize + 64L * 1024L * 1024L) {
            return PrepareOutcome.Blocked("Insufficient free disk space")
        }
        return PrepareOutcome.Ready(
            PreparedDesktopAttachment(
                kind = SharedMessageKind.FILE,
                sourceFile = file,
                isTempFile = false,
                sizeBytes = fileSize,
                fileName = file.name,
                mimeType = LxmfAttachmentsCodec.guessMimeForFileName(file.name),
            ),
        )
    }

    fun applyMediaQualityMode(
        identityDao: DesktopIdentityNetworkDao,
        mode: MediaQualityMode,
        disableLoraIfNeeded: Boolean,
    ): Pair<Boolean, Boolean> {
        val hasLora = identityDao.getInterfaces().any { it.enabled && MediaQualityPolicy.isLoraInterfaceType(it.type, it.id) }
        if (MediaQualityPolicy.requiresDisablingLoraForMode(mode, hasLora)) {
            if (!disableLoraIfNeeded) return false to false
            identityDao.disableAllLoraInterfaces()
            identityDao.setMediaQualityMode(mode)
            return true to true
        }
        identityDao.setMediaQualityMode(mode)
        return true to false
    }

    fun canEnableInterface(identityDao: DesktopIdentityNetworkDao, id: String, enabled: Boolean): Boolean {
        if (!enabled) return true
        val iface = identityDao.getInterfaces().firstOrNull { it.id == id } ?: return true
        val isLora = MediaQualityPolicy.isLoraInterfaceType(iface.type, iface.id)
        return !isLora || MediaQualityPolicy.canEnableLoraInterface(identityDao.loadAppSettings().mediaQualityMode)
    }

    fun parseSharedContactMetadata(metadataJson: String): Triple<String, String, String>? {
        val hash = (Regex(""""dest":"([0-9a-fA-F]{32})"""").find(metadataJson)
            ?: Regex(""""destHash":"([0-9a-fA-F]{32})"""").find(metadataJson))?.groupValues?.get(1) ?: return null
        val name = (Regex(""""name":"([^"]*)"""").find(metadataJson)
            ?: Regex(""""displayName":"([^"]*)"""").find(metadataJson))?.groupValues?.get(1)?.ifBlank { null }
            ?: hash.take(8)
        val pk = (Regex(""""pk":"([0-9a-fA-F]*)"""").find(metadataJson)
            ?: Regex(""""publicKeyHex":"([0-9a-fA-F]*)"""").find(metadataJson))?.groupValues?.get(1).orEmpty()
        return Triple(hash, name, pk)
    }
}
