package fr.sakemaer.relais.reticulum.lxmf

import fr.sakemaer.relais.reticulum.crypto.StreamedBinary

/**
 * Sideband / LXMF interoperable media & attachment field codec:
 * - `FIELD_FILE_ATTACHMENTS (0x05)`: list of `[fileName, bytes]`
 * - `FIELD_IMAGE (0x06)`: `[formatExt, bytes]` (e.g. `"jpg"`, `"webp"`)
 * - `FIELD_AUDIO (0x07)`: `[audioModeInt, bytes]` (`0x10..0x19` Opus, `0x01..0x09` Codec2, `0xFF` Custom)
 */
object LxmfAttachmentsCodec {

    const val MAX_ATTACHMENT_BYTES = 8 * 1024 * 1024
    const val MAX_FILE_ATTACHMENT_BYTES = 1_073_741_824
    const val AUDIO_MODE_OPUS = 0x10
    const val AUDIO_MODE_PCM_FALLBACK = 0x11
    const val AUDIO_MODE_CUSTOM = 0xFF
    val VIDEO_EXTENSIONS: Set<String> = setOf("mp4", "webm", "mkv", "mov", "m4v")
    val IMAGE_EXTENSIONS: Set<String> = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif")
    val AUDIO_EXTENSIONS: Set<String> = setOf("ogg", "oga", "opus", "mp3", "m4a", "aac", "wav", "flac", "c2")

    fun isOpusMode(mode: Int): Boolean = mode in 0x10..0x19

    fun isCodec2Mode(mode: Int): Boolean = mode in 0x01..0x09

    fun isImageFileName(fileName: String?): Boolean {
        val ext = fileName?.trim()?.substringAfterLast('.', "")?.lowercase().orEmpty()
        return ext in IMAGE_EXTENSIONS
    }

    fun isVideoFileName(fileName: String?): Boolean {
        val ext = fileName?.trim()?.substringAfterLast('.', "")?.lowercase().orEmpty()
        return ext in VIDEO_EXTENSIONS
    }

    fun isAudioFileName(fileName: String?): Boolean {
        val ext = fileName?.trim()?.substringAfterLast('.', "")?.lowercase().orEmpty()
        return ext in AUDIO_EXTENSIONS
    }

    fun normalizeImageMime(ext: String): String = when (ext.lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "bmp" -> "image/bmp"
        "heic" -> "image/heic"
        "heif" -> "image/heif"
        "avif" -> "image/avif"
        else -> "image/jpeg"
    }

    fun guessMimeForFileName(fileName: String?): String {
        val ext = fileName?.trim()?.substringAfterLast('.', "")?.lowercase().orEmpty()
        return when {
            ext in IMAGE_EXTENSIONS -> normalizeImageMime(ext)
            ext in VIDEO_EXTENSIONS -> "video/$ext"
            ext == "ogg" || ext == "oga" || ext == "opus" -> "audio/ogg"
            ext == "mp3" -> "audio/mpeg"
            ext == "m4a" || ext == "aac" -> "audio/mp4"
            ext == "wav" -> "audio/wav"
            ext == "flac" -> "audio/flac"
            ext == "c2" -> "audio/codec2"
            ext == "pdf" -> "application/pdf"
            ext == "apk" -> "application/vnd.android.package-archive"
            ext == "txt" -> "text/plain"
            else -> "application/octet-stream"
        }
    }

    fun estimateFieldsPayloadBytes(
        image: ImageAttachment? = null,
        audio: AudioAttachment? = null,
        files: List<FileAttachment> = emptyList(),
        baseOverheadBytes: Int = 512,
    ): Int {
        var total = baseOverheadBytes
        if (image != null) total += image.bytes.size + image.formatExt.length + 16
        if (audio != null) total += audio.bytes.size + 16
        for (f in files) {
            total += f.bytes.size + f.fileName.toByteArray(Charsets.UTF_8).size + 16
        }
        return total
    }

    data class ImageAttachment(
        val formatExt: String,
        val bytes: ByteArray,
        val spooledFilePath: String? = null,
        val byteSize: Long = bytes.size.toLong(),
        val headerSniff: ByteArray = bytes,
    )

    data class AudioAttachment(
        val mode: Int,
        val bytes: ByteArray,
        val spooledFilePath: String? = null,
        val byteSize: Long = bytes.size.toLong(),
        val headerSniff: ByteArray = bytes,
    )

    data class FileAttachment(
        val fileName: String,
        val bytes: ByteArray,
        val spooledFilePath: String? = null,
        val byteSize: Long = bytes.size.toLong(),
        val headerSniff: ByteArray = bytes,
    )

    data class DecodedAttachments(
        val image: ImageAttachment? = null,
        val audio: AudioAttachment? = null,
        val files: List<FileAttachment> = emptyList(),
    )

    fun encodeStreamedFileField(
        fileName: String,
        binary: StreamedBinary,
    ): Map<Int, Any?> {
        require(binary.length in 1L..MAX_FILE_ATTACHMENT_BYTES.toLong()) {
            "Streamed file $fileName exceeds $MAX_FILE_ATTACHMENT_BYTES bytes (${binary.length})"
        }
        return mapOf(LxmfConstants.FIELD_FILE_ATTACHMENTS to listOf(listOf(fileName.ifBlank { "file.bin" }, binary)))
    }

    fun encodeFields(
        image: ImageAttachment? = null,
        audio: AudioAttachment? = null,
        files: List<FileAttachment> = emptyList(),
    ): Map<Int, Any?> {
        val out = LinkedHashMap<Int, Any?>()
        if (image != null) {
            require(image.bytes.size <= MAX_ATTACHMENT_BYTES) { "Image exceeds $MAX_ATTACHMENT_BYTES bytes" }
            out[LxmfConstants.FIELD_IMAGE] = listOf(image.formatExt.lowercase().ifBlank { "jpg" }, image.bytes)
        }
        if (audio != null) {
            require(audio.bytes.size <= MAX_ATTACHMENT_BYTES) { "Audio exceeds $MAX_ATTACHMENT_BYTES bytes" }
            out[LxmfConstants.FIELD_AUDIO] = listOf(audio.mode, audio.bytes)
        }
        if (files.isNotEmpty()) {
            val encodedList = files.map { f ->
                require(f.bytes.size <= MAX_FILE_ATTACHMENT_BYTES) {
                    "File ${f.fileName} exceeds $MAX_FILE_ATTACHMENT_BYTES bytes"
                }
                listOf(f.fileName.ifBlank { "file.bin" }, f.bytes)
            }
            out[LxmfConstants.FIELD_FILE_ATTACHMENTS] = encodedList
        }
        return out
    }

    fun decodeFields(fields: Map<Int, Any?>): DecodedAttachments {
        val img = (fields[LxmfConstants.FIELD_IMAGE] as? List<*>)?.let { pair ->
            val rawExt = decodeText(pair.getOrNull(0)).orEmpty()
                .lowercase()
                .replace(Regex("[^a-z0-9]"), "")
                .take(8)
                .ifBlank { "jpg" }
            when (val payload = pair.getOrNull(1)) {
                is ByteArray -> if (payload.size in 1..MAX_ATTACHMENT_BYTES) ImageAttachment(rawExt, payload) else null
                is StreamedBinary -> if (payload.length in 1L..MAX_ATTACHMENT_BYTES.toLong()) {
                    ImageAttachment(rawExt, ByteArray(0), payload.file.absolutePath, payload.length, payload.headerBytes)
                } else null
                else -> null
            }
        }

        val aud = (fields[LxmfConstants.FIELD_AUDIO] as? List<*>)?.let { pair ->
            val mode = (pair.getOrNull(0) as? Number)?.toInt() ?: AUDIO_MODE_OPUS
            when (val payload = pair.getOrNull(1)) {
                is ByteArray -> if (payload.size in 1..MAX_ATTACHMENT_BYTES) AudioAttachment(mode, payload) else null
                is StreamedBinary -> if (payload.length in 1L..MAX_ATTACHMENT_BYTES.toLong()) {
                    AudioAttachment(mode, ByteArray(0), payload.file.absolutePath, payload.length, payload.headerBytes)
                } else null
                else -> null
            }
        }

        val rawFileList = fields[LxmfConstants.FIELD_FILE_ATTACHMENTS] as? List<*>
        val entryList: List<*> = if (rawFileList != null &&
            rawFileList.size == 2 &&
            (rawFileList[0] is String || rawFileList[0] is ByteArray) &&
            (rawFileList[1] is ByteArray || rawFileList[1] is StreamedBinary)
        ) {
            listOf(rawFileList)
        } else {
            rawFileList.orEmpty()
        }
        val fileList = entryList.mapNotNull { entry ->
            val pair = entry as? List<*> ?: return@mapNotNull null
            val name = sanitizeFileName(decodeText(pair.getOrNull(0)))
            when (val payload = pair.getOrNull(1)) {
                is ByteArray -> if (payload.size in 1..MAX_FILE_ATTACHMENT_BYTES) FileAttachment(name, payload) else null
                is StreamedBinary -> if (payload.length in 1L..MAX_FILE_ATTACHMENT_BYTES.toLong()) {
                    FileAttachment(name, ByteArray(0), payload.file.absolutePath, payload.length, payload.headerBytes)
                } else null
                else -> null
            }
        }

        return DecodedAttachments(image = img, audio = aud, files = fileList)
    }

    private fun decodeText(raw: Any?): String? = when (raw) {
        is String -> raw
        is ByteArray -> String(raw, Charsets.UTF_8)
        else -> null
    }

    private fun sanitizeFileName(raw: String?): String {
        val leaf = raw.orEmpty()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace("..", "")
            .filter { !it.isISOControl() }
            .trim()
            .trimStart('.')
        return leaf.ifBlank { "file.bin" }.take(128)
    }
}
