package fr.sakemaer.relais.features.messaging.domain

import fr.sakemaer.relais.features.messaging.domain.model.MessageContentKind
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec

object MessageAttachmentPolicy {

    fun isDisplayableImage(
        kind: MessageContentKind,
        fileName: String,
        mimeType: String,
    ): Boolean {
        if (kind == MessageContentKind.IMAGE) return true
        if (kind != MessageContentKind.FILE) return false
        return mimeType.trim().lowercase().startsWith("image/") ||
            LxmfAttachmentsCodec.isImageFileName(fileName)
    }

    fun sniffImageFormatExt(bytes: ByteArray): String? {
        if (bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()
        ) return "jpg"
        if (bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte()
        ) return "png"
        if (bytes.size >= 6 && bytes.decodeToString(0, 6).let { it == "GIF87a" || it == "GIF89a" }) {
            return "gif"
        }
        if (bytes.size >= 12 &&
            bytes.decodeToString(0, 4) == "RIFF" &&
            bytes.decodeToString(8, 12) == "WEBP"
        ) return "webp"
        if (bytes.size >= 2 && bytes[0] == 0x42.toByte() && bytes[1] == 0x4D.toByte()) {
            return "bmp"
        }
        return null
    }
}
