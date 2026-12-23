package fr.sakemaer.relais.desktop.engine

import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.features.messaging.domain.ForwardImageWireMode
import fr.sakemaer.relais.features.messaging.domain.MessageForwardPolicy
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.crypto.StreamedBinary
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.lxmf.LxmfStreamingCodec
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import java.io.File
import java.util.UUID

internal object DesktopStreamingOutboundHelper {

    private const val STREAM_EXPORT_THRESHOLD_BYTES = 2L * 1024L * 1024L

    data class PreparedDesktopWire(
        val fields: LinkedHashMap<Int, Any?>,
        val targets: List<String>,
        val tempFiles: MutableList<File>,
        val useStreaming: Boolean,
    )

    fun configureRouter(
        router: LxmfRouter,
        vault: DesktopVault,
        contactsDao: DesktopContactsGroupsDao,
    ) {
        val dir = File(vault.dirs.exportCacheDir, "lxmf_spool").apply { mkdirs() }
        val cutoff = System.currentTimeMillis() - 3_600_000L
        dir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { runCatching { it.delete() } }
        router.spoolDir = dir
        router.allowAttachmentsFromSender = { srcHex ->
            contactsDao.getContact(srcHex)?.isTrusted == true
        }
    }

    fun buildPreparedWire(
        contactsDao: DesktopContactsGroupsDao,
        vault: DesktopVault,
        msg: SharedMessage,
        localDestHex: String,
        messagesDao: DesktopMessagesDao? = null,
    ): PreparedDesktopWire {
        val shouldStream = msg.attachmentPath.isNotBlank() && (
            msg.kind == SharedMessageKind.VIDEO ||
                msg.kind == SharedMessageKind.FILE ||
                msg.attachmentSizeBytes > STREAM_EXPORT_THRESHOLD_BYTES
            )
        if (!shouldStream) {
            val (fields, targets) = DesktopOutboundFieldBuilder.buildFieldsForMessage(contactsDao, vault, msg, localDestHex, messagesDao)
            return PreparedDesktopWire(fields, targets, mutableListOf(), useStreaming = false)
        }
        val (metaFields, targets) = DesktopOutboundFieldBuilder.buildFieldsForMessage(
            contactsDao,
            vault,
            msg.copy(attachmentPath = "", kind = SharedMessageKind.TEXT),
            localDestHex,
            messagesDao,
        )
        val tmpFile = File(vault.dirs.exportCacheDir, "tx_${UUID.randomUUID().toString().take(8)}.bin")
        val exported = vault.exportAttachmentToFile(msg.attachmentPath, tmpFile)
        if (!exported || tmpFile.length() <= 0L) {
            runCatching { tmpFile.delete() }
            return PreparedDesktopWire(metaFields, targets, mutableListOf(), useStreaming = false)
        }
        val tempFiles = mutableListOf(tmpFile)
        val len = tmpFile.length()
        if (msg.kind == SharedMessageKind.IMAGE &&
            MessageForwardPolicy.resolveImageWireMode(len) == ForwardImageWireMode.LXMF_IMAGE
        ) {
            val bytes = tmpFile.readBytes()
            runCatching { tmpFile.delete() }
            tempFiles.clear()
            metaFields.putAll(
                LxmfAttachmentsCodec.encodeFields(
                    image = LxmfAttachmentsCodec.ImageAttachment(msg.attachmentName.substringAfterLast('.', "jpg"), bytes),
                ),
            )
            return PreparedDesktopWire(metaFields, targets, tempFiles, useStreaming = false)
        }
        val wireName = msg.attachmentName.ifBlank { "file.bin" }
        metaFields.putAll(LxmfAttachmentsCodec.encodeStreamedFileField(wireName, StreamedBinary(tmpFile, len)))
        return PreparedDesktopWire(metaFields, targets, tempFiles, useStreaming = true)
    }

    suspend fun dispatchWire(
        router: LxmfRouter,
        destinationHash16: ByteArray,
        body: String,
        fields: Map<Int, Any?>,
        recipientIdentityHint: RnsIdentity?,
        preferDirectLink: Boolean,
        allowPropagatedFallback: Boolean,
        useStreaming: Boolean,
        onMessageHashComputed: ((String) -> Unit)?,
        onProgress: ((Float) -> Unit)?,
    ): LxmfRouter.SendResult = if (useStreaming || LxmfStreamingCodec.hasStreamedBinary(fields)) {
        router.sendStreamedMessage(
            destinationHash16 = destinationHash16,
            content = body,
            fields = fields,
            recipientIdentityHint = recipientIdentityHint,
            preferDirectLink = preferDirectLink,
            allowPropagatedFallback = allowPropagatedFallback,
            onMessageHashComputed = onMessageHashComputed,
            onProgress = onProgress,
        )
    } else {
        router.sendMessage(
            destinationHash16 = destinationHash16,
            content = body,
            fields = fields,
            recipientIdentityHint = recipientIdentityHint,
            preferDirectLink = preferDirectLink,
            allowPropagatedFallback = allowPropagatedFallback,
            onMessageHashComputed = onMessageHashComputed,
            onProgress = onProgress,
        )
    }
}
