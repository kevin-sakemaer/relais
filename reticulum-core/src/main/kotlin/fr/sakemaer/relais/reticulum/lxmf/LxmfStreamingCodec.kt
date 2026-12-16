package fr.sakemaer.relais.reticulum.lxmf

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.Ed25519Streaming
import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPack
import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPackStream
import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPackStream.CountingInputStream
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.crypto.StreamedBinary
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * Disk-streaming LXMF direct encoder and decoder producing bit-for-bit identical wire bytes to [LxmfCodec]
 * without buffering large binary attachments in heap memory.
 */
object LxmfStreamingCodec {

    private const val HEADER_SIZE = 96L
    private const val TAG_ARRAY_4 = 0x94
    private const val TAG_ARRAY_5 = 0x95

    data class PackedLxmfFile(
        val messageHash: ByteArray,
        val signature: ByteArray,
        val file: File,
        val totalBytes: Long,
    )

    fun packDirectToFile(
        message: LxmfMessage,
        sourceIdentity: RnsIdentity,
        outFile: File,
    ): PackedLxmfFile {
        require(sourceIdentity.hasPrivateKey) { "Source identity must hold private key" }
        require(message.destinationHash.size == 16 && message.sourceHash.size == 16) {
            "LXMF destinationHash and sourceHash must be 16 bytes"
        }
        outFile.parentFile?.mkdirs()
        val fieldsForPack = LinkedHashMap<Int, Any?>(message.fields)
        BufferedOutputStream(FileOutputStream(outFile), 64 * 1024).use { out ->
            out.write(message.destinationHash)
            out.write(message.sourceHash)
            out.write(ByteArray(64))
            out.write(TAG_ARRAY_4)
            MinimalMsgPackStream.packToStream(out, message.timestampSeconds)
            MinimalMsgPackStream.packToStream(out, message.title.toByteArray(Charsets.UTF_8))
            MinimalMsgPackStream.packToStream(out, message.content.toByteArray(Charsets.UTF_8))
            MinimalMsgPackStream.packToStream(out, fieldsForPack)
        }
        val payloadCoreEnd = outFile.length()
        val payloadCoreLen = payloadCoreEnd - HEADER_SIZE

        val sha = MessageDigest.getInstance("SHA-256")
        sha.update(message.destinationHash)
        sha.update(message.sourceHash)
        Ed25519Streaming.updateFileSlice(sha, outFile, HEADER_SIZE, payloadCoreLen)
        val msgHash = sha.digest()

        val signature = sourceIdentity.signFileSlice(
            prefixParts = listOf(message.destinationHash, message.sourceHash),
            file = outFile,
            sliceOffset = HEADER_SIZE,
            sliceLength = payloadCoreLen,
            suffixParts = listOf(msgHash),
        )

        RandomAccessFile(outFile, "rw").use { raf ->
            raf.seek(32L)
            raf.write(signature)
            val stamp = message.stamp
            if (stamp != null) {
                raf.seek(HEADER_SIZE)
                raf.write(TAG_ARRAY_5)
                raf.seek(payloadCoreEnd)
                raf.write(MinimalMsgPack.pack(stamp))
            }
        }
        return PackedLxmfFile(msgHash, signature, outFile, outFile.length())
    }

    fun appendStampInPlace(lxmfFile: File, stamp: ByteArray) {
        val packedStamp = MinimalMsgPack.pack(stamp)
        RandomAccessFile(lxmfFile, "rw").use { raf ->
            raf.seek(HEADER_SIZE)
            raf.write(TAG_ARRAY_5)
            raf.seek(raf.length())
            raf.write(packedStamp)
        }
    }

    fun unpackDirectFromFile(
        lxmfFile: File,
        spoolDir: File?,
        senderIdentityResolver: (sourceHash16: ByteArray) -> RnsIdentity?,
        allowAttachmentsForSender: ((sourceHashHex: String) -> Boolean)? = null,
    ): LxmfMessage? {
        if (!lxmfFile.isFile || lxmfFile.length() < HEADER_SIZE + 4L) return null
        val createdSpoolFiles = ArrayList<File>()
        try {
            val destHash = ByteArray(16)
            val sourceHash = ByteArray(16)
            val signature = ByteArray(64)
            var unpacked: fr.sakemaer.relais.reticulum.crypto.UnpackedLxmfStream? = null

            FileInputStream(lxmfFile).use { fis ->
                if (readExact(fis, destHash) != 16 || readExact(fis, sourceHash) != 16 || readExact(fis, signature) != 64) {
                    return null
                }
                val sourceHex = RelaisCryptoPrimitives.toHexLower(sourceHash)
                val allowAtt = allowAttachmentsForSender?.invoke(sourceHex) ?: true
                val skipKeys = if (allowAtt) {
                    emptySet()
                } else {
                    setOf(
                        LxmfConstants.FIELD_FILE_ATTACHMENTS,
                        LxmfConstants.FIELD_IMAGE,
                        LxmfConstants.FIELD_AUDIO,
                    )
                }
                val counting = CountingInputStream(fis)
                unpacked = runCatching {
                    MinimalMsgPackStream.unpackTopLevelLxmfArray(
                        input = counting,
                        spoolDir = spoolDir,
                        skipBinaryUnderMapKeys = skipKeys,
                        createdSpoolFiles = createdSpoolFiles,
                    )
                }.getOrNull()
            }

            val streamResult = unpacked ?: return cleanupAndReturnNull(createdSpoolFiles)
            val items = streamResult.items
            if (items.size < 4) return cleanupAndReturnNull(createdSpoolFiles)

            val timestamp = (items[0] as? Number)?.toDouble() ?: return cleanupAndReturnNull(createdSpoolFiles)
            val titleBytes = items[1] as? ByteArray ?: (items[1] as? String)?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
            val contentBytes = items[2] as? ByteArray ?: (items[2] as? String)?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
            val rawFields = items[3] as? Map<*, *> ?: emptyMap<Any?, Any?>()
            val stamp = if (items.size >= 5) items[4] as? ByteArray else null

            val sourceHex = RelaisCryptoPrimitives.toHexLower(sourceHash)
            val allowAtt = allowAttachmentsForSender?.invoke(sourceHex) ?: true
            val normalizedFields = LinkedHashMap<Int, Any?>()
            for ((k, v) in rawFields) {
                val intKey = (k as? Number)?.toInt()
                    ?: (k as? String)?.toIntOrNull()
                    ?: (k as? ByteArray)?.let { String(it, Charsets.UTF_8).toIntOrNull() }
                    ?: continue
                if (!allowAtt && (
                        intKey == LxmfConstants.FIELD_FILE_ATTACHMENTS ||
                            intKey == LxmfConstants.FIELD_IMAGE ||
                            intKey == LxmfConstants.FIELD_AUDIO
                        )
                ) {
                    continue
                }
                normalizedFields[intKey] = v
            }

            val canonicalArrayTag = byteArrayOf(TAG_ARRAY_4.toByte())
            val coreSliceOff = HEADER_SIZE + streamResult.arrayHeaderBytes.toLong()
            val coreSliceLen = streamResult.fourElementEndOffset - streamResult.arrayHeaderBytes.toLong()

            val sha = MessageDigest.getInstance("SHA-256")
            sha.update(destHash)
            sha.update(sourceHash)
            sha.update(canonicalArrayTag)
            Ed25519Streaming.updateFileSlice(sha, lxmfFile, coreSliceOff, coreSliceLen)
            val msgHash = sha.digest()

            val senderId = senderIdentityResolver(sourceHash)
            val sigValid = senderId?.verifyFileSlice(
                signature64 = signature,
                prefixParts = listOf(destHash, sourceHash, canonicalArrayTag),
                file = lxmfFile,
                sliceOffset = coreSliceOff,
                sliceLength = coreSliceLen,
                suffixParts = listOf(msgHash),
            ) ?: false

            return LxmfMessage(
                destinationHash = destHash,
                sourceHash = sourceHash,
                timestampSeconds = timestamp,
                title = String(titleBytes, Charsets.UTF_8),
                content = String(contentBytes, Charsets.UTF_8),
                fields = normalizedFields,
                signature = signature,
                stamp = stamp,
                messageHash = msgHash,
                signatureValid = sigValid,
            )
        } catch (_: Throwable) {
            return cleanupAndReturnNull(createdSpoolFiles)
        }
    }

    fun cleanupSpooledFiles(fields: Map<Int, Any?>) {
        fun walk(v: Any?) {
            when (v) {
                is StreamedBinary -> runCatching { v.file.delete() }
                is List<*> -> v.forEach(::walk)
                is Map<*, *> -> v.values.forEach(::walk)
            }
        }
        fields.values.forEach(::walk)
    }

    fun hasStreamedBinary(fields: Map<Int, Any?>): Boolean {
        fun walk(v: Any?): Boolean = when (v) {
            is StreamedBinary -> true
            is List<*> -> v.any(::walk)
            is Map<*, *> -> v.values.any(::walk)
            else -> false
        }
        return fields.values.any(::walk)
    }

    private fun readExact(inp: FileInputStream, dst: ByteArray): Int {
        var pos = 0
        while (pos < dst.size) {
            val n = inp.read(dst, pos, dst.size - pos)
            if (n <= 0) break
            pos += n
        }
        return pos
    }

    private fun cleanupAndReturnNull(files: List<File>): LxmfMessage? {
        files.forEach { runCatching { it.delete() } }
        return null
    }
}
