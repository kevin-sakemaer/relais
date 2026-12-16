package fr.sakemaer.relais.reticulum.crypto

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.core.crypto.X25519Curve
import java.nio.ByteBuffer
import java.security.PublicKey
import java.security.SecureRandom

/**
 * Reticulum Identity (X25519 encryption + Ed25519 signature, 64-byte private/public keys).
 *
 * - `identityHash` = first 16 bytes of `SHA-256(publicKey64)`.
 * - Supports asymmetric encryption with optional X25519 ratchets, Ed25519 signatures,
 *   and passphrase-encrypted export/import (`BLKRNSID1` format) as well as raw 64-byte RNS keys.
 */
class RnsIdentity private constructor(
    private val x25519Private32: ByteArray?,
    val x25519Public32: ByteArray,
    private val ed25519Seed32: ByteArray?,
    val ed25519Public32: ByteArray,
) {
    val publicKey: ByteArray = ByteArray(PUBLIC_KEY_BYTES).apply {
        System.arraycopy(x25519Public32, 0, this, 0, 32)
        System.arraycopy(ed25519Public32, 0, this, 32, 32)
    }

    @Volatile private var cachedSigner: Ed25519.PreparedSigner? = null
    @Volatile private var cachedJcaPubKey: PublicKey? = null

    val identityHash: ByteArray = RelaisCryptoPrimitives.sha256(publicKey).copyOfRange(0, HASH_BYTES)
    val hexHash: String = RelaisCryptoPrimitives.toHexLower(identityHash)
    val hasPrivateKey: Boolean get() = x25519Private32 != null && ed25519Seed32 != null

    fun getPrivateKeyBytes(): ByteArray {
        val xPriv = x25519Private32 ?: error("Identity does not contain a private key")
        val edSeed = ed25519Seed32 ?: error("Identity does not contain a signing key")
        return ByteArray(PRIVATE_KEY_BYTES).apply {
            System.arraycopy(xPriv, 0, this, 0, 32)
            System.arraycopy(edSeed, 0, this, 32, 32)
        }
    }

    private fun getOrCreateSigner(): Ed25519.PreparedSigner {
        cachedSigner?.let { return it }
        val seed = ed25519Seed32 ?: error("Cannot sign without private key")
        return Ed25519.prepareSigner(seed).also { cachedSigner = it }
    }

    fun sign(data: ByteArray): ByteArray = getOrCreateSigner().sign(data)

    fun signParts(vararg parts: ByteArray): ByteArray = getOrCreateSigner().sign(*parts)

    fun signFileSlice(
        prefixParts: List<ByteArray>,
        file: java.io.File,
        sliceOffset: Long,
        sliceLength: Long,
        suffixParts: List<ByteArray> = emptyList(),
    ): ByteArray {
        val seed = ed25519Seed32 ?: error("Cannot sign without private key")
        return Ed25519Streaming.signFileSlice(seed, prefixParts, file, sliceOffset, sliceLength, suffixParts)
    }

    fun verifyFileSlice(
        signature64: ByteArray,
        prefixParts: List<ByteArray>,
        file: java.io.File,
        sliceOffset: Long,
        sliceLength: Long,
        suffixParts: List<ByteArray> = emptyList(),
    ): Boolean = Ed25519Streaming.verifyFileSlice(
        ed25519Public32, signature64, prefixParts, file, sliceOffset, sliceLength, suffixParts,
    )

    fun verify(data: ByteArray, signature64: ByteArray): Boolean {
        if (!Ed25519.isCanonicalS(signature64)) return false
        val pub = cachedJcaPubKey ?: if (Ed25519JcaAccelerator.isAvailable) {
            Ed25519JcaAccelerator.createPublicKey(ed25519Public32)?.also { cachedJcaPubKey = it }
        } else null
        if (pub != null) {
            Ed25519JcaAccelerator.verify(pub, signature64, data)?.let { return it }
        }
        return Ed25519.verify(ed25519Public32, data, signature64)
    }

    /**
     * Encrypts [plaintext] for this identity (or [ratchetPublic32] if supplied) using an ephemeral X25519 key:
     * `ephemeralX25519Pub[32] || RnsToken(HKDF-SHA256(shared, salt=identityHash, len=64), plaintext)`.
     */
    fun encrypt(plaintext: ByteArray, ratchetPublic32: ByteArray? = null): ByteArray {
        val targetPub = ratchetPublic32?.takeIf { it.size == 32 } ?: x25519Public32
        val eph = X25519Curve.generateKeyPair()
        var shared: ByteArray? = null
        var derived: ByteArray? = null
        return try {
            shared = X25519Curve.computeSharedSecret(eph.privateKey, targetPub)
            derived = RelaisCryptoPrimitives.hkdfSha256(
                ikm = shared,
                salt = identityHash,
                info = ByteArray(0),
                length = 64,
            )
            val token = RnsToken.encrypt(derived, plaintext)
            ByteArray(32 + token.size).apply {
                System.arraycopy(eph.publicKey, 0, this, 0, 32)
                System.arraycopy(token, 0, this, 32, token.size)
            }
        } finally {
            eph.wipePrivate()
            RelaisCryptoPrimitives.wipeBytes(shared)
            RelaisCryptoPrimitives.wipeBytes(derived)
        }
    }

    /**
     * Decrypts [ciphertextToken] (`ephemeralX25519Pub[32] || RnsToken`), trying [ratchetPrivateKeys]
     * first (when [enforceRatchets] is false, falls back to the static identity key).
     */
    fun decrypt(
        ciphertextToken: ByteArray,
        ratchetPrivateKeys: List<ByteArray> = emptyList(),
        enforceRatchets: Boolean = false,
    ): ByteArray? {
        val staticPriv = x25519Private32 ?: return null
        if (ciphertextToken.size < 32 + RnsToken.MIN_TOKEN_BYTES) return null
        val peerEphPub = ciphertextToken.copyOfRange(0, 32)
        if (!X25519Curve.isValidPeerPublicKey(peerEphPub)) return null
        val token = ciphertextToken.copyOfRange(32, ciphertextToken.size)

        for (ratchetPriv in ratchetPrivateKeys) {
            if (ratchetPriv.size != 32) continue
            val plain = tryDecryptWithPriv(ratchetPriv, peerEphPub, token)
            if (plain != null) return plain
        }
        if (enforceRatchets && ratchetPrivateKeys.isNotEmpty()) {
            return null
        }
        return tryDecryptWithPriv(staticPriv, peerEphPub, token)
    }

    private fun tryDecryptWithPriv(priv32: ByteArray, peerEphPub32: ByteArray, token: ByteArray): ByteArray? {
        var shared: ByteArray? = null
        var derived: ByteArray? = null
        return try {
            shared = X25519Curve.computeSharedSecret(priv32, peerEphPub32)
            derived = RelaisCryptoPrimitives.hkdfSha256(
                ikm = shared,
                salt = identityHash,
                info = ByteArray(0),
                length = 64,
            )
            RnsToken.decrypt(derived, token)
        } catch (_: Exception) {
            null
        } finally {
            RelaisCryptoPrimitives.wipeBytes(shared)
            RelaisCryptoPrimitives.wipeBytes(derived)
        }
    }

    fun exportEncrypted(
        passphrase: CharArray,
        iterations: Int = RelaisCryptoPrimitives.DEFAULT_PBKDF2_ITERATIONS,
    ): ByteArray {
        require(passphrase.isNotEmpty()) { "Passphrase must not be empty" }
        val priv64 = getPrivateKeyBytes()
        val salt = RelaisCryptoPrimitives.randomBytes(16)
        val key = RelaisCryptoPrimitives.deriveKeyPbkdf2(passphrase, salt, iterations = iterations)
        return try {
            val encrypted = RelaisCryptoPrimitives.aesGcmEncrypt(
                key32 = key,
                plain = priv64,
                aad = BACKUP_MAGIC,
            )
            val buf = ByteBuffer.allocate(BACKUP_MAGIC.size + 16 + 4 + encrypted.size)
            buf.put(BACKUP_MAGIC)
            buf.put(salt)
            buf.putInt(iterations)
            buf.put(encrypted)
            buf.array()
        } finally {
            RelaisCryptoPrimitives.wipeBytes(priv64)
            RelaisCryptoPrimitives.wipeBytes(key)
        }
    }

    fun wipe() {
        cachedSigner?.wipe()
        cachedSigner = null
        RelaisCryptoPrimitives.wipeBytes(x25519Private32)
        RelaisCryptoPrimitives.wipeBytes(ed25519Seed32)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RnsIdentity) return false
        return publicKey.contentEquals(other.publicKey)
    }

    override fun hashCode(): Int = publicKey.contentHashCode()

    companion object {
        const val HASH_BYTES = 16
        const val PUBLIC_KEY_BYTES = 64
        const val PRIVATE_KEY_BYTES = 64
        private val BACKUP_MAGIC = "BLKRNSID1".toByteArray(Charsets.US_ASCII)

        fun generate(random: SecureRandom = SecureRandom()): RnsIdentity {
            val xKp = X25519Curve.generateKeyPair(random)
            val edKp = Ed25519.generateKeyPair(random)
            return RnsIdentity(
                x25519Private32 = xKp.privateKey,
                x25519Public32 = xKp.publicKey,
                ed25519Seed32 = edKp.seed,
                ed25519Public32 = edKp.publicKey,
            )
        }

        fun fromPrivateKey(privateKey64: ByteArray): RnsIdentity {
            require(privateKey64.size == PRIVATE_KEY_BYTES) {
                "RNS private key must be 64 bytes, got ${privateKey64.size}"
            }
            val xPriv = privateKey64.copyOfRange(0, 32)
            val edSeed = privateKey64.copyOfRange(32, 64)
            val xPub = X25519Curve.publicKeyFromPrivate(xPriv)
            val edPub = Ed25519.publicKeyFromSeed(edSeed)
            return RnsIdentity(
                x25519Private32 = xPriv,
                x25519Public32 = xPub,
                ed25519Seed32 = edSeed,
                ed25519Public32 = edPub,
            )
        }

        fun fromPublicKey(publicKey64: ByteArray): RnsIdentity {
            require(publicKey64.size == PUBLIC_KEY_BYTES) {
                "RNS public key must be 64 bytes, got ${publicKey64.size}"
            }
            val xPub = publicKey64.copyOfRange(0, 32)
            require(X25519Curve.isValidPeerPublicKey(xPub)) { "Invalid X25519 public key" }
            val edPub = publicKey64.copyOfRange(32, 64)
            return RnsIdentity(
                x25519Private32 = null,
                x25519Public32 = xPub,
                ed25519Seed32 = null,
                ed25519Public32 = edPub,
            )
        }

        fun importEncrypted(blob: ByteArray, passphrase: CharArray): RnsIdentity {
            require(passphrase.isNotEmpty()) { "Passphrase must not be empty" }
            val headerLen = BACKUP_MAGIC.size + 16 + 4
            require(blob.size > headerLen) { "Invalid encrypted identity file" }
            val magic = blob.copyOfRange(0, BACKUP_MAGIC.size)
            require(magic.contentEquals(BACKUP_MAGIC)) { "Unsupported identity backup header" }
            val buf = ByteBuffer.wrap(blob, BACKUP_MAGIC.size, blob.size - BACKUP_MAGIC.size)
            val salt = ByteArray(16).also { buf.get(it) }
            val iterations = buf.getInt()
            require(iterations in 10_000..5_000_000) { "Invalid PBKDF2 iteration count" }
            val cipherBytes = ByteArray(buf.remaining()).also { buf.get(it) }
            val key = RelaisCryptoPrimitives.deriveKeyPbkdf2(passphrase, salt, iterations = iterations)
            return try {
                val plain = runCatching {
                    RelaisCryptoPrimitives.aesGcmDecrypt(
                        key32 = key,
                        ivAndCipher = cipherBytes,
                        aad = BACKUP_MAGIC,
                    )
                }.getOrNull() ?: throw SecurityException("Incorrect passphrase or corrupted identity backup")
                try {
                    fromPrivateKey(plain)
                } finally {
                    RelaisCryptoPrimitives.wipeBytes(plain)
                }
            } finally {
                RelaisCryptoPrimitives.wipeBytes(key)
            }
        }

        fun isEncryptedBackupBlob(blob: ByteArray): Boolean =
            blob.size > BACKUP_MAGIC.size + 20 && blob.copyOfRange(0, BACKUP_MAGIC.size).contentEquals(BACKUP_MAGIC)

        fun computeRatchetKeyPair(): Pair<ByteArray, ByteArray> {
            val kp = X25519Curve.generateKeyPair()
            return kp.privateKey to kp.publicKey
        }

        fun ratchetIdFromPublic(ratchetPublic32: ByteArray): ByteArray =
            RelaisCryptoPrimitives.sha256(ratchetPublic32).copyOfRange(0, 10)
    }
}
