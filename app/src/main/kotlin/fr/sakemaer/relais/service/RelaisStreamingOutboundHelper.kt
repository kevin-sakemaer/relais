package fr.sakemaer.relais.service

import android.content.Context
import fr.sakemaer.relais.data.db.ContactTrustState
import fr.sakemaer.relais.data.db.ContactsAndGroupsDao
import fr.sakemaer.relais.data.db.MessageKind
import fr.sakemaer.relais.data.db.MessageRow
import fr.sakemaer.relais.data.db.MessagesAndQueueDao
import fr.sakemaer.relais.data.db.RelaisDatabase
import fr.sakemaer.relais.features.messaging.domain.ForwardImageWireMode
import fr.sakemaer.relais.features.messaging.domain.MessageForwardPolicy
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.crypto.StreamedBinary
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.lxmf.LxmfStreamingCodec
import java.io.File
import java.util.UUID

internal object RelaisStreamingOutboundHelper {

    const val STREAM_EXPORT_THRESHOLD_BYTES = 2L * 1024L * 1024L

    data class PreparedAndroidWire(
        val fields: Map<Int, Any?>,
        val tempFiles: MutableList<File>,
        val useStreaming: Boolean,
    )

    fun configureRouter(
        router: LxmfRouter,
        appContext: Context,
        contactsDao: ContactsAndGroupsDao,
    ) {
        val dir = File(appContext.cacheDir, "lxmf_spool").apply { mkdirs() }
        val cutoff = System.currentTimeMillis() - 3_600_000L
        dir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { runCatching { it.delete() } }
        router.spoolDir = dir
        router.allowAttachmentsFromSender = { srcHex ->
            contactsDao.getContact(srcHex)?.trustState == ContactTrustState.TRUSTED
        }
    }

    fun shouldStreamMessage(msg: MessageRow): Boolean =
        msg.attachmentPath.isNotBlank() && (
            msg.messageKind == MessageKind.VIDEO ||
                msg.messageKind == MessageKind.FILE ||
                msg.attachmentSizeBytes > STREAM_EXPORT_THRESHOLD_BYTES
            )

    fun buildPreparedWire(
        cacheDir: File?,
        db: RelaisDatabase,
        contactsDao: ContactsAndGroupsDao,
        msg: MessageRow,
        messagesDao: MessagesAndQueueDao? = null,
    ): PreparedAndroidWire {
        if (cacheDir == null || !shouldStreamMessage(msg)) {
            return PreparedAndroidWire(
                fields = RelaisOutboundFieldBuilder.buildFieldsForMessage(db, contactsDao, msg, messagesDao),
                tempFiles = mutableListOf(),
                useStreaming = false,
            )
        }
        val metaFields = LinkedHashMap(
            RelaisOutboundFieldBuilder.buildFieldsForMessage(
                db = db,
                contactsDao = contactsDao,
                msg = msg.copy(attachmentPath = "", messageKind = MessageKind.TEXT),
                messagesDao = messagesDao,
            ),
        )
        val tmpFile = File(cacheDir, "tx_${UUID.randomUUID()}.bin")
        val exported = db.vault.attachments.exportDecryptedToTempFile(msg.attachmentPath, tmpFile)
        if (!exported || tmpFile.length() <= 0L) {
            runCatching { tmpFile.delete() }
            return PreparedAndroidWire(metaFields, mutableListOf(), useStreaming = false)
        }
        val tempFiles = mutableListOf(tmpFile)
        val len = tmpFile.length()
        if (msg.messageKind == MessageKind.IMAGE &&
            MessageForwardPolicy.resolveImageWireMode(len) == ForwardImageWireMode.LXMF_IMAGE
        ) {
            val bytes = tmpFile.readBytes()
            runCatching { tmpFile.delete() }
            tempFiles.clear()
            val ext = msg.attachmentName.substringAfterLast('.', "jpg")
            metaFields.putAll(LxmfAttachmentsCodec.encodeFields(image = LxmfAttachmentsCodec.ImageAttachment(ext, bytes)))
            return PreparedAndroidWire(metaFields, tempFiles, useStreaming = false)
        }
        metaFields.putAll(
            LxmfAttachmentsCodec.encodeStreamedFileField(
                fileName = msg.attachmentName.ifBlank { "file.bin" },
                binary = StreamedBinary(tmpFile, len),
            ),
        )
        return PreparedAndroidWire(metaFields, tempFiles, useStreaming = true)
    }

    suspend fun dispatchWire(
        router: LxmfRouter,
        destBytes: ByteArray,
        content: String,
        fields: Map<Int, Any?>,
        hint: RnsIdentity?,
        preferDirectLink: Boolean,
        allowPropagatedFallback: Boolean,
        useStreaming: Boolean,
        onProgress: ((Float) -> Unit)?,
        onHash: ((String) -> Unit)?,
    ): LxmfRouter.SendResult = if (useStreaming || LxmfStreamingCodec.hasStreamedBinary(fields)) {
        router.sendStreamedMessage(
            destinationHash16 = destBytes,
            content = content,
            fields = fields,
            recipientIdentityHint = hint,
            preferDirectLink = preferDirectLink,
            allowPropagatedFallback = allowPropagatedFallback,
            onMessageHashComputed = onHash,
            onProgress = onProgress,
        )
    } else {
        router.sendMessage(
            destinationHash16 = destBytes,
            content = content,
            fields = fields,
            recipientIdentityHint = hint,
            preferDirectLink = preferDirectLink,
            allowPropagatedFallback = allowPropagatedFallback,
            onMessageHashComputed = onHash,
            onProgress = onProgress,
        )
    }
}
