package fr.sakemaer.relais.reticulum.rns

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * Bounded BZip2 decompression and segment payload verification/assembly helper for [RnsResourceReceiver].
 */
internal object RnsResourceDecompressor {

    const val MAX_DECOMPRESSED_BYTES = 16 * 1024 * 1024

    class UnpackedSegment(
        val proofPacketData: ByteArray,
        val payloadBytes: ByteArray,
    )

    fun decompressBzip2(
        compressed: ByteArray,
        maxBytes: Int = MAX_DECOMPRESSED_BYTES,
    ): ByteArray? {
        if (compressed.isEmpty() || maxBytes <= 0) return null
        return runCatching {
            val out = ByteArrayOutputStream(minOf(compressed.size * 2, 65_536))
            val buf = ByteArray(8192)
            BZip2CompressorInputStream(ByteArrayInputStream(compressed)).use { bzIn ->
                var total = 0
                while (true) {
                    val read = bzIn.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) return null
                    out.write(buf, 0, read)
                }
            }
            out.toByteArray()
        }.getOrNull()
    }

    fun unpackAndVerifySegment(
        link: RnsLink,
        receivedParts: Array<ByteArray?>,
        resHash: ByteArray,
        rnd: ByteArray,
        flags: Int,
        segmentIndex: Int,
        onLog: ((String) -> Unit)?,
    ): UnpackedSegment? {
        val assembled = ByteArrayOutputStream()
        for (part in receivedParts) {
            assembled.write(part ?: return null)
        }
        val stream = assembled.toByteArray()
        val isEncrypted = (flags and RnsResourceConstants.FLAG_ENCRYPTED) != 0
        val decrypted = if (isEncrypted) {
            link.decryptBytes(stream) ?: run {
                onLog?.invoke("Resource decrypt failed h=${RelaisCryptoPrimitives.toHexLower(resHash).take(8)}")
                return null
            }
        } else {
            stream
        }
        if (decrypted.size < RnsResourceConstants.RANDOM_HASH_SIZE) return null

        val afterSalt = decrypted.copyOfRange(RnsResourceConstants.RANDOM_HASH_SIZE, decrypted.size)
        val isCompressed = (flags and RnsResourceConstants.FLAG_COMPRESSED) != 0
        val uncompressedData = if (isCompressed) {
            decompressBzip2(afterSalt) ?: run {
                onLog?.invoke("Resource bzip2 decompress failed h=${RelaisCryptoPrimitives.toHexLower(resHash).take(8)}")
                return null
            }
        } else {
            afterSalt
        }

        val verifyInput = ByteArray(uncompressedData.size + rnd.size).apply {
            System.arraycopy(uncompressedData, 0, this, 0, uncompressedData.size)
            System.arraycopy(rnd, 0, this, uncompressedData.size, rnd.size)
        }
        if (!RelaisCryptoPrimitives.sha256(verifyInput).contentEquals(resHash)) {
            onLog?.invoke("Resource hash mismatch h=${RelaisCryptoPrimitives.toHexLower(resHash).take(8)}")
            return null
        }

        val proofInput = ByteArray(uncompressedData.size + resHash.size).apply {
            System.arraycopy(uncompressedData, 0, this, 0, uncompressedData.size)
            System.arraycopy(resHash, 0, this, uncompressedData.size, resHash.size)
        }
        val proofDigest = RelaisCryptoPrimitives.sha256(proofInput)
        val prf = ByteArray(64).apply {
            System.arraycopy(resHash, 0, this, 0, 32)
            System.arraycopy(proofDigest, 0, this, 32, 32)
        }

        val hasMetadata = (flags and RnsResourceConstants.FLAG_HAS_METADATA) != 0
        val payloadBytes = if (hasMetadata && segmentIndex == 1 && uncompressedData.size >= 3) {
            val metaSize = ((uncompressedData[0].toInt() and 0xFF) shl 16) or
                ((uncompressedData[1].toInt() and 0xFF) shl 8) or
                (uncompressedData[2].toInt() and 0xFF)
            val bodyStart = 3 + metaSize
            if (bodyStart <= uncompressedData.size) {
                uncompressedData.copyOfRange(bodyStart, uncompressedData.size)
            } else {
                uncompressedData
            }
        } else {
            uncompressedData
        }
        return UnpackedSegment(prf, payloadBytes)
    }
}
