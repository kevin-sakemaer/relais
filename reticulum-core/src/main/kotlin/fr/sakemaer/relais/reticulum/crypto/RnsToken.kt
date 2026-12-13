package fr.sakemaer.relais.reticulum.crypto

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Reticulum Modified Fernet token (`IV[16] || AES-CBC-PKCS7(ct) || HMAC-SHA256[32]`).
 *
 * Supports both 64-byte keys (AES-256-CBC: `signingKey[0..32]` + `encryptionKey[32..64]`)
 * and 32-byte keys (AES-128-CBC: `signingKey[0..16]` + `encryptionKey[16..32]`).
 */
object RnsToken {

    const val IV_BYTES = 16
    const val HMAC_BYTES = 32
    const val MIN_TOKEN_BYTES = IV_BYTES + 16 + HMAC_BYTES

    private val secureRandom = SecureRandom()

    fun encrypt(key: ByteArray, plaintext: ByteArray): ByteArray {
        require(key.size == 64 || key.size == 32) {
            "RnsToken key must be 64 (AES-256) or 32 (AES-128) bytes, got ${key.size}"
        }
        val half = key.size / 2
        val signingKey = key.copyOfRange(0, half)
        val encryptionKey = key.copyOfRange(half, key.size)
        val iv = ByteArray(IV_BYTES).also { secureRandom.nextBytes(it) }
        return try {
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(encryptionKey, "AES"), IvParameterSpec(iv))
            val ct = cipher.doFinal(plaintext)

            val signedPart = ByteArray(IV_BYTES + ct.size)
            System.arraycopy(iv, 0, signedPart, 0, IV_BYTES)
            System.arraycopy(ct, 0, signedPart, IV_BYTES, ct.size)

            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(signingKey, "HmacSHA256"))
            val tag = mac.doFinal(signedPart)

            ByteArray(signedPart.size + HMAC_BYTES).apply {
                System.arraycopy(signedPart, 0, this, 0, signedPart.size)
                System.arraycopy(tag, 0, this, signedPart.size, HMAC_BYTES)
            }
        } finally {
            RelaisCryptoPrimitives.wipeBytes(signingKey)
            RelaisCryptoPrimitives.wipeBytes(encryptionKey)
        }
    }

    fun decrypt(key: ByteArray, token: ByteArray): ByteArray? {
        if (key.size != 64 && key.size != 32) return null
        if (token.size < MIN_TOKEN_BYTES) return null

        val half = key.size / 2
        val signingKey = key.copyOfRange(0, half)
        val encryptionKey = key.copyOfRange(half, key.size)
        return try {
            val signedLen = token.size - HMAC_BYTES
            val signedPart = token.copyOfRange(0, signedLen)
            val receivedMac = token.copyOfRange(signedLen, token.size)

            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(signingKey, "HmacSHA256"))
            val expectedMac = mac.doFinal(signedPart)
            if (!RelaisCryptoPrimitives.constantTimeEquals(receivedMac, expectedMac)) {
                return null
            }

            val iv = token.copyOfRange(0, IV_BYTES)
            val ct = token.copyOfRange(IV_BYTES, signedLen)
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(encryptionKey, "AES"), IvParameterSpec(iv))
            cipher.doFinal(ct)
        } catch (_: Exception) {
            null
        } finally {
            RelaisCryptoPrimitives.wipeBytes(signingKey)
            RelaisCryptoPrimitives.wipeBytes(encryptionKey)
        }
    }
}
