package fr.sakemaer.relais.features.messaging.domain.usecase

import fr.sakemaer.relais.features.messaging.domain.MessageAttachmentPolicy
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec

/**
 * Classifies decoded LXMF inbound attachments into Relais persistence descriptors and MIME types.
 */
object InboundAttachmentClassifier {

    fun buildAttachmentData(decoded: LxmfAttachmentsCodec.DecodedAttachments): InboundAttachmentData? = when {
        decoded.image != null -> {
            val img = decoded.image!!
            val ext = if (img.formatExt == "jpeg") "jpg" else img.formatExt
            InboundAttachmentData(
                kind = "IMAGE",
                extension = ext,
                fileName = "photo.$ext",
                mimeType = LxmfAttachmentsCodec.normalizeImageMime(ext),
                bytes = img.bytes,
                spooledFilePath = img.spooledFilePath,
                byteSize = img.byteSize,
            )
        }
        decoded.audio != null -> {
            val aud = decoded.audio!!
            val (ext, mime) = classifyInboundAudio(aud.mode, aud.headerSniff)
            InboundAttachmentData(
                kind = "AUDIO",
                extension = ext,
                fileName = "voice.$ext",
                mimeType = mime,
                bytes = aud.bytes,
                spooledFilePath = aud.spooledFilePath,
                byteSize = aud.byteSize,
            )
        }
        decoded.files.isNotEmpty() -> {
            val f = decoded.files.first()
            val sniffExt = MessageAttachmentPolicy.sniffImageFormatExt(f.headerSniff)
            val isImage = LxmfAttachmentsCodec.isImageFileName(f.fileName)
            val ext = if (isImage || sniffExt == null) f.fileName.substringAfterLast('.', "bin").lowercase() else sniffExt
            val kind = when {
                isImage || sniffExt != null -> "IMAGE"
                LxmfAttachmentsCodec.isVideoFileName(f.fileName) -> "VIDEO"
                LxmfAttachmentsCodec.isAudioFileName(f.fileName) -> "AUDIO"
                else -> "FILE"
            }
            val mime = if (!isImage && sniffExt != null) {
                LxmfAttachmentsCodec.normalizeImageMime(sniffExt)
            } else {
                LxmfAttachmentsCodec.guessMimeForFileName(f.fileName)
            }
            InboundAttachmentData(
                kind = kind,
                extension = ext,
                fileName = f.fileName,
                mimeType = mime,
                bytes = f.bytes,
                spooledFilePath = f.spooledFilePath,
                byteSize = f.byteSize,
            )
        }
        else -> null
    }

    private fun classifyInboundAudio(mode: Int, bytes: ByteArray): Pair<String, String> = when {
        hasOggMagic(bytes) -> "ogg" to "audio/ogg"
        mode == LxmfAttachmentsCodec.AUDIO_MODE_OPUS ||
            (LxmfAttachmentsCodec.isOpusMode(mode) && mode != LxmfAttachmentsCodec.AUDIO_MODE_PCM_FALLBACK) ->
            "ogg" to "audio/ogg"
        LxmfAttachmentsCodec.isCodec2Mode(mode) -> "c2" to "audio/codec2"
        mode == LxmfAttachmentsCodec.AUDIO_MODE_CUSTOM -> sniffCustomAudioType(bytes)
        else -> "pcm" to "audio/pcm"
    }

    private fun hasOggMagic(bytes: ByteArray): Boolean = matchesAscii(bytes, 0, "OggS")

    private fun matchesAscii(b: ByteArray, off: Int, s: String): Boolean =
        b.size >= off + s.length && s.indices.all { b[off + it] == s[it].code.toByte() }

    private fun sniffCustomAudioType(bytes: ByteArray): Pair<String, String> = when {
        matchesAscii(bytes, 0, "RIFF") && matchesAscii(bytes, 8, "WAVE") -> "wav" to "audio/wav"
        matchesAscii(bytes, 0, "ID3") ||
            (bytes.size >= 2 && (bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xE0) == 0xE0) -> "mp3" to "audio/mpeg"
        matchesAscii(bytes, 4, "ftyp") -> "m4a" to "audio/mp4"
        matchesAscii(bytes, 0, "fLaC") -> "flac" to "audio/flac"
        else -> "bin" to "application/octet-stream"
    }
}
