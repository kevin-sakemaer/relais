package fr.sakemaer.relais.core

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.core.crypto.X25519Curve
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.crypto.AEADBadTagException

class RelaisCoreTest {

    @Test
    fun x25519_rfc7748TestVectorMatches() {
        val alicePriv = hexToBytes("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a")
        val alicePubExpected = hexToBytes("8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a")
        val bobPriv = hexToBytes("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb")
        val bobPubExpected = hexToBytes("de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f")
        val sharedExpected = hexToBytes("4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742")

        assertArrayEquals(alicePubExpected, X25519Curve.publicKeyFromPrivate(alicePriv))
        assertArrayEquals(bobPubExpected, X25519Curve.publicKeyFromPrivate(bobPriv))
        assertArrayEquals(sharedExpected, X25519Curve.computeSharedSecret(alicePriv, bobPubExpected))
        assertArrayEquals(sharedExpected, X25519Curve.computeSharedSecret(bobPriv, alicePubExpected))
    }

    @Test
    fun hkdfSha256_rfc5869Vector1Matches() {
        val ikm = hexToBytes("0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b")
        val salt = hexToBytes("000102030405060708090a0b0c")
        val info = hexToBytes("f0f1f2f3f4f5f6f7f8f9")
        val expectedOkm = hexToBytes(
            "3cb25f25faacd57a90434f64d0362f2a" +
                "2d2d0a90cf1a5a4c5db02d56ecc4c5bf" +
                "34007208d5b887185865",
        )
        val okm = RelaisCryptoPrimitives.hkdfSha256(ikm = ikm, salt = salt, info = info, length = 42)
        assertArrayEquals(expectedOkm, okm)
    }

    @Test
    fun aesGcm_and_pbkdf2_roundTripAndRejectTamper() {
        val salt = RelaisCryptoPrimitives.randomBytes(16)
        val key = RelaisCryptoPrimitives.deriveKeyPbkdf2("relais-passphrase".toCharArray(), salt, iterations = 10_000)
        val aad = "REL-TEST-AAD".toByteArray()
        val plain = "Secret relais payload".toByteArray()

        val sealed = RelaisCryptoPrimitives.aesGcmEncrypt(key, plain, aad)
        assertArrayEquals(plain, RelaisCryptoPrimitives.aesGcmDecrypt(key, sealed, aad))

        val tampered = sealed.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0xFF).toByte() }
        val tamperEx = runCatching { RelaisCryptoPrimitives.aesGcmDecrypt(key, tampered, aad) }.exceptionOrNull()
        assertTrue(tamperEx is AEADBadTagException)

        val wrongAadEx = runCatching { RelaisCryptoPrimitives.aesGcmDecrypt(key, sealed, "WRONG".toByteArray()) }.exceptionOrNull()
        assertTrue(wrongAadEx is AEADBadTagException)
    }

    @Test
    fun blkVault1Stream_handlesEmptySingleExactBoundaryAndMultiChunkAndDetectsTruncation() {
        val key = RelaisCryptoPrimitives.randomBytes(32)
        val sizes = listOf(0, 1, 1337, RelaisCryptoPrimitives.STREAM_CHUNK_BYTES, RelaisCryptoPrimitives.STREAM_CHUNK_BYTES * 2 + 513)

        for (size in sizes) {
            val plain = ByteArray(size) { ((it * 31 + 7) and 0xFF).toByte() }
            val encryptedOut = ByteArrayOutputStream()
            RelaisCryptoPrimitives.encryptStreamBlkVault1(key, ByteArrayInputStream(plain), encryptedOut)
            val cipherBytes = encryptedOut.toByteArray()

            val decryptedOut = ByteArrayOutputStream()
            RelaisCryptoPrimitives.decryptStreamBlkVault1(key, ByteArrayInputStream(cipherBytes), decryptedOut)
            assertArrayEquals("Mismatch for size=$size", plain, decryptedOut.toByteArray())

            if (cipherBytes.size > 30) {
                val truncated = cipherBytes.copyOf(cipherBytes.size - 1)
                val truncErr = runCatching {
                    RelaisCryptoPrimitives.decryptStreamBlkVault1(key, ByteArrayInputStream(truncated), ByteArrayOutputStream())
                }.exceptionOrNull()
                assertTrue("Expected SecurityException on truncated stream for size=$size", truncErr is SecurityException)
            }
        }
    }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        assertFalse(clean.length % 2 != 0)
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }
}
