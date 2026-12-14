package fr.sakemaer.relais.core.crypto

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Arrays
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Shared pure-JVM cryptographic primitives for Relais:
 * - RFC 5869 HKDF-SHA256
 * - PBKDF2WithHmacSHA256 (600,000 iterations default)
 * - AES-256-GCM AEAD (12-byte IV + ciphertext + 128-bit tag)
 * - Chunked streaming cipher `RELVAULT1` (64 KB authenticated chunks, truncation-proof,
 *   backward-compatible with legacy `BLKVAULT1` headers)
 * - SHA-256 hashing & secure memory wiping
 */
object RelaisCryptoPrimitives {

    const val KEY_BYTES = 32
    const val GCM_IV_BYTES = 12
    const val GCM_TAG_BYTES = 16
    const val GCM_TAG_BITS = 128
    const val DEFAULT_PBKDF2_ITERATIONS = 600_000
    const val STREAM_CHUNK_BYTES = 65_536

    private val STREAM_MAGIC = "RELVAULT1".toByteArray(Charsets.US_ASCII)
    private val LEGACY_STREAM_MAGIC = "BLKVAULT1".toByteArray(Charsets.US_ASCII)
    private val secureRandom = SecureRandom()

    fun isLegacyBlkVault1Header(bytes: ByteArray): Boolean =
        bytes.size >= LEGACY_STREAM_MAGIC.size && LEGACY_STREAM_MAGIC.indices.all { bytes[it] == LEGACY_STREAM_MAGIC[it] }

    fun randomBytes(length: Int): ByteArray {
        require(length >= 0) { "Length must be non-negative" }
        return ByteArray(length).also { secureRandom.nextBytes(it) }
    }

    fun wipeBytes(buf: ByteArray?) {
        if (buf != null) {
            Arrays.fill(buf, 0.toByte())
        }
    }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean = X25519Curve.constantTimeEquals(a, b)

    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    fun sha256Hex(bytes: ByteArray): String = toHexLower(sha256(bytes))

    fun toHexLower(bytes: ByteArray): String {
        val hex = CharArray(bytes.size * 2)
        val digits = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            hex[i * 2] = digits[v ushr 4]
            hex[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(hex)
    }

    fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        require(clean.length % 2 == 0) { "Hex string must have even length" }
        val out = ByteArray(clean.length / 2)
        for (i in out.indices) {
            val hi = clean[i * 2].digitToIntOrNull(16)
                ?: throw IllegalArgumentException("Invalid hex char at ${i * 2}")
            val lo = clean[i * 2 + 1].digitToIntOrNull(16)
                ?: throw IllegalArgumentException("Invalid hex char at ${i * 2 + 1}")
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    fun hkdfExtract(salt: ByteArray?, ikm: ByteArray): ByteArray {
        val effectiveSalt = if (salt == null || salt.isEmpty()) ByteArray(32) else salt
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(effectiveSalt, "HmacSHA256"))
        return mac.doFinal(ikm)
    }

    fun hkdfExpand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 1..(255 * 32)) { "Invalid HKDF output length: $length" }
        val mac = Mac.getInstance("HmacSHA256")
        val out = ByteArray(length)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        try {
            while (offset < length) {
                mac.init(SecretKeySpec(prk, "HmacSHA256"))
                mac.update(t)
                mac.update(info)
                mac.update(counter.toByte())
                val next = mac.doFinal()
                wipeBytes(t)
                t = next
                val copyLen = minOf(t.size, length - offset)
                System.arraycopy(t, 0, out, offset, copyLen)
                offset += copyLen
                counter++
            }
            return out
        } finally {
            wipeBytes(t)
        }
    }

    fun hkdfSha256(
        ikm: ByteArray,
        salt: ByteArray? = null,
        info: ByteArray = ByteArray(0),
        length: Int = KEY_BYTES,
    ): ByteArray {
        val prk = hkdfExtract(salt, ikm)
        return try {
            hkdfExpand(prk, info, length)
        } finally {
            wipeBytes(prk)
        }
    }

    fun deriveKeyPbkdf2(
        password: CharArray,
        salt: ByteArray,
        iterations: Int = DEFAULT_PBKDF2_ITERATIONS,
        keyBytes: Int = KEY_BYTES,
    ): ByteArray {
        require(password.isNotEmpty()) { "Password must not be empty" }
        require(salt.isNotEmpty()) { "Salt must not be empty" }
        require(iterations >= 10_000) { "PBKDF2 iterations too low: $iterations" }
        val spec = PBEKeySpec(password, salt, iterations, keyBytes * 8)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    fun aesGcmEncrypt(
        key32: ByteArray,
        plain: ByteArray,
        aad: ByteArray = ByteArray(0),
        iv12: ByteArray? = null,
    ): ByteArray {
        require(key32.size == KEY_BYTES) { "AES-256 key must be 32 bytes" }
        val iv = iv12 ?: randomBytes(GCM_IV_BYTES)
        require(iv.size == GCM_IV_BYTES) { "AES-GCM IV must be 12 bytes" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key32, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        if (aad.isNotEmpty()) {
            cipher.updateAAD(aad)
        }
        val enc = cipher.doFinal(plain)
        val out = ByteArray(GCM_IV_BYTES + enc.size)
        System.arraycopy(iv, 0, out, 0, GCM_IV_BYTES)
        System.arraycopy(enc, 0, out, GCM_IV_BYTES, enc.size)
        return out
    }

    fun aesGcmDecrypt(
        key32: ByteArray,
        ivAndCipher: ByteArray,
        aad: ByteArray = ByteArray(0),
    ): ByteArray {
        require(key32.size == KEY_BYTES) { "AES-256 key must be 32 bytes" }
        if (ivAndCipher.size < GCM_IV_BYTES + GCM_TAG_BYTES) {
            throw SecurityException("Ciphertext too short (${ivAndCipher.size} bytes)")
        }
        val iv = ivAndCipher.copyOfRange(0, GCM_IV_BYTES)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key32, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        if (aad.isNotEmpty()) {
            cipher.updateAAD(aad)
        }
        return cipher.doFinal(ivAndCipher, GCM_IV_BYTES, ivAndCipher.size - GCM_IV_BYTES)
    }

    /**
     * Streaming 64 KB chunked `AES-256-GCM` encryption (`RELVAULT1`), resistant to reordering
     * or truncation, used for encrypted attachment vaults and backups.
     */
    fun encryptVaultStream(key32: ByteArray, input: InputStream, output: OutputStream) {
        require(key32.size == KEY_BYTES) { "AES-256 key must be 32 bytes" }
        val baseNonce = randomBytes(GCM_IV_BYTES)
        val dos = DataOutputStream(output)
        dos.write(STREAM_MAGIC)
        dos.write(baseNonce)
        dos.writeInt(STREAM_CHUNK_BYTES)

        val keySpec = SecretKeySpec(key32, "AES")
        val readBuf = ByteArray(STREAM_CHUNK_BYTES)
        var chunkIndex = 0L

        try {
            var pendingByte = input.read()
            if (pendingByte < 0) {
                emitEncryptedChunk(dos, keySpec, baseNonce, chunkIndex, isLast = 1, buf = readBuf, len = 0)
            } else {
                while (true) {
                    readBuf[0] = pendingByte.toByte()
                    var totalRead = 1
                    while (totalRead < STREAM_CHUNK_BYTES) {
                        val n = input.read(readBuf, totalRead, STREAM_CHUNK_BYTES - totalRead)
                        if (n < 0) break
                        totalRead += n
                    }
                    pendingByte = if (totalRead == STREAM_CHUNK_BYTES) input.read() else -1
                    val isLast: Byte = if (pendingByte < 0) 1 else 0
                    emitEncryptedChunk(dos, keySpec, baseNonce, chunkIndex, isLast, readBuf, totalRead)
                    chunkIndex++
                    if (isLast.toInt() == 1) break
                }
            }
            dos.flush()
        } finally {
            wipeBytes(readBuf)
        }
    }

    /**
     * Streaming 64 KB chunked `AES-256-GCM` decryption (`RELVAULT1` and legacy `BLKVAULT1`)
     * with truncation verification.
     */
    fun decryptVaultStream(key32: ByteArray, input: InputStream, output: OutputStream) {
        require(key32.size == KEY_BYTES) { "AES-256 key must be 32 bytes" }
        val dis = DataInputStream(input)
        val magic = ByteArray(STREAM_MAGIC.size)
        try {
            dis.readFully(magic)
        } catch (_: EOFException) {
            throw SecurityException("Empty or truncated RELVAULT1 stream header")
        }
        if (!magic.contentEquals(STREAM_MAGIC) && !magic.contentEquals(LEGACY_STREAM_MAGIC)) {
            throw SecurityException("Invalid RELVAULT1 header")
        }
        val baseNonce = ByteArray(GCM_IV_BYTES)
        dis.readFully(baseNonce)
        val declaredChunkSize = dis.readInt()
        if (declaredChunkSize <= 0 || declaredChunkSize > 1024 * 1024) {
            throw SecurityException("Invalid chunk size in RELVAULT1 stream: $declaredChunkSize")
        }

        val keySpec = SecretKeySpec(key32, "AES")
        var chunkIndex = 0L
        var sawFinalChunk = false

        while (!sawFinalChunk) {
            val cipherLen = try {
                dis.readInt()
            } catch (_: EOFException) {
                throw SecurityException("Truncated RELVAULT1 ciphertext stream")
            }
            if (cipherLen < GCM_TAG_BYTES || cipherLen > declaredChunkSize + 64) {
                throw SecurityException("Corrupted RELVAULT1 frame size: $cipherLen")
            }
            val isLast = dis.readByte()
            val cipherBuf = ByteArray(cipherLen)
            try {
                dis.readFully(cipherBuf)
            } catch (_: EOFException) {
                throw SecurityException("Truncated RELVAULT1 frame payload")
            }

            val chunkIv = deriveChunkIv(baseNonce, chunkIndex)
            val aad = buildChunkAad(chunkIndex, isLast)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(GCM_TAG_BITS, chunkIv))
            cipher.updateAAD(aad)
            val plain = cipher.doFinal(cipherBuf)
            try {
                if (plain.isNotEmpty()) {
                    output.write(plain)
                }
            } finally {
                wipeBytes(plain)
            }

            chunkIndex++
            if (isLast.toInt() == 1) {
                sawFinalChunk = true
            }
        }
        output.flush()
    }

    @Deprecated("Use encryptVaultStream (writes RELVAULT1)", ReplaceWith("encryptVaultStream(key32, input, output)"))
    fun encryptStreamBlkVault1(key32: ByteArray, input: InputStream, output: OutputStream) =
        encryptVaultStream(key32, input, output)

    @Deprecated("Use decryptVaultStream (reads RELVAULT1 and legacy BLKVAULT1)", ReplaceWith("decryptVaultStream(key32, input, output)"))
    fun decryptStreamBlkVault1(key32: ByteArray, input: InputStream, output: OutputStream) =
        decryptVaultStream(key32, input, output)

    private fun emitEncryptedChunk(
        dos: DataOutputStream,
        keySpec: SecretKeySpec,
        baseNonce: ByteArray,
        chunkIndex: Long,
        isLast: Byte,
        buf: ByteArray,
        len: Int,
    ) {
        val chunkIv = deriveChunkIv(baseNonce, chunkIndex)
        val aad = buildChunkAad(chunkIndex, isLast)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(GCM_TAG_BITS, chunkIv))
        cipher.updateAAD(aad)
        val encrypted = if (len > 0) cipher.doFinal(buf, 0, len) else cipher.doFinal()
        dos.writeInt(encrypted.size)
        dos.writeByte(isLast.toInt())
        dos.write(encrypted)
    }

    private fun deriveChunkIv(baseNonce: ByteArray, chunkIndex: Long): ByteArray {
        val iv = baseNonce.copyOf()
        for (i in 0 until 8) {
            val shift = (7 - i) * 8
            iv[4 + i] = (iv[4 + i].toInt() xor ((chunkIndex ushr shift) and 0xFFL).toInt()).toByte()
        }
        return iv
    }

    private fun buildChunkAad(chunkIndex: Long, isLast: Byte): ByteArray =
        ByteBuffer.allocate(9)
            .putLong(chunkIndex)
            .put(isLast)
            .array()
}
