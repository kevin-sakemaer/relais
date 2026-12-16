package fr.sakemaer.relais.reticulum.crypto

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * Constant-memory (~64 KiB buffer) RFC 8032 Ed25519 signing and verification over disk file slices.
 *
 * Unlike JCA `Signature.getInstance("Ed25519")`, which buffers the entire message inside `EdDSAEngine`,
 * two streaming `SHA-512` passes produce bit-for-bit identical signatures for payloads up to multi-GiB.
 */
object Ed25519Streaming {

    private const val BUFFER_BYTES = 64 * 1024

    fun signFileSlice(
        seed32: ByteArray,
        prefixParts: List<ByteArray>,
        file: File,
        sliceOffset: Long,
        sliceLength: Long,
        suffixParts: List<ByteArray> = emptyList(),
    ): ByteArray {
        val mat = Ed25519.expandSeedForStreaming(seed32)
        return try {
            val rMd = MessageDigest.getInstance("SHA-512")
            rMd.update(mat.prefix32)
            for (p in prefixParts) rMd.update(p)
            updateFileSlice(rMd, file, sliceOffset, sliceLength)
            for (s in suffixParts) rMd.update(s)
            val rDigest = rMd.digest()
            Ed25519.finishStreamSign(mat.a, rDigest) { rEncoded ->
                val kMd = MessageDigest.getInstance("SHA-512")
                kMd.update(rEncoded)
                kMd.update(mat.pubKey32)
                for (p in prefixParts) kMd.update(p)
                updateFileSlice(kMd, file, sliceOffset, sliceLength)
                for (s in suffixParts) kMd.update(s)
                kMd.digest()
            }
        } finally {
            RelaisCryptoPrimitives.wipeBytes(mat.prefix32)
        }
    }

    fun verifyFileSlice(
        publicKey32: ByteArray,
        signature64: ByteArray,
        prefixParts: List<ByteArray>,
        file: File,
        sliceOffset: Long,
        sliceLength: Long,
        suffixParts: List<ByteArray> = emptyList(),
    ): Boolean {
        if (publicKey32.size != Ed25519.PUBLIC_KEY_BYTES || !Ed25519.isCanonicalS(signature64)) return false
        val kMd = MessageDigest.getInstance("SHA-512")
        kMd.update(signature64, 0, 32)
        kMd.update(publicKey32)
        for (p in prefixParts) kMd.update(p)
        updateFileSlice(kMd, file, sliceOffset, sliceLength)
        for (s in suffixParts) kMd.update(s)
        val kDigest = kMd.digest()
        return Ed25519.finishStreamVerify(publicKey32, signature64, kDigest)
    }

    internal fun updateFileSlice(
        md: MessageDigest,
        file: File,
        sliceOffset: Long,
        sliceLength: Long,
    ) {
        if (sliceLength < 0L) throw IllegalArgumentException("Negative sliceLength: $sliceLength")
        if (sliceLength == 0L) return
        val buf = ByteArray(BUFFER_BYTES)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(sliceOffset)
            var remaining = sliceLength
            while (remaining > 0L) {
                val want = minOf(remaining, buf.size.toLong()).toInt()
                val n = raf.read(buf, 0, want)
                if (n <= 0) throw IllegalArgumentException("Unexpected EOF reading ${file.name} ($remaining remaining)")
                md.update(buf, 0, n)
                remaining -= n
            }
        }
    }
}
