package fr.sakemaer.relais.core

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.core.crypto.X25519Curve
import fr.sakemaer.relais.core.time.SystemWallClock
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.SecureRandom

class RelaisCoreCompleteCoverageTest {

    @Test
    fun randomBytesWipeConstantTimeShaAndHexCoverAllBranches() {
        assertEquals(0, RelaisCryptoPrimitives.randomBytes(0).size)
        assertTrue(runCatching { RelaisCryptoPrimitives.randomBytes(-1) }.exceptionOrNull() is IllegalArgumentException)

        RelaisCryptoPrimitives.wipeBytes(null)
        val wipeTarget = byteArrayOf(1, 2, 3, 4)
        RelaisCryptoPrimitives.wipeBytes(wipeTarget)
        assertArrayEquals(byteArrayOf(0, 0, 0, 0), wipeTarget)

        val a = byteArrayOf(1, 2, 3)
        assertTrue(RelaisCryptoPrimitives.constantTimeEquals(a, byteArrayOf(1, 2, 3)))
        assertFalse(RelaisCryptoPrimitives.constantTimeEquals(a, byteArrayOf(1, 2, 4)))
        assertFalse(RelaisCryptoPrimitives.constantTimeEquals(a, byteArrayOf(1, 2)))

        val digestHex = RelaisCryptoPrimitives.sha256Hex("relais".toByteArray())
        assertEquals(64, digestHex.length)
        assertEquals(digestHex, RelaisCryptoPrimitives.toHexLower(RelaisCryptoPrimitives.sha256("relais".toByteArray())))

        val parsed = RelaisCryptoPrimitives.hexToBytes("  0aFf12  ")
        assertArrayEquals(byteArrayOf(0x0A, 0xFF.toByte(), 0x12), parsed)
        assertTrue(runCatching { RelaisCryptoPrimitives.hexToBytes("abc") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { RelaisCryptoPrimitives.hexToBytes("zz") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { RelaisCryptoPrimitives.hexToBytes("0z") }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun hkdfPbkdf2AndAesGcmCoverDefaultsAndValidationBranches() {
        val ikm = byteArrayOf(1, 2, 3, 4)
        // Default arguments on hkdfSha256 (salt=null, info=empty, length=KEY_BYTES)
        val defaultHkdf = RelaisCryptoPrimitives.hkdfSha256(ikm)
        assertEquals(RelaisCryptoPrimitives.KEY_BYTES, defaultHkdf.size)
        assertArrayEquals(
            RelaisCryptoPrimitives.hkdfExtract(null, ikm),
            RelaisCryptoPrimitives.hkdfExtract(ByteArray(0), ikm),
        )
        assertEquals(64, RelaisCryptoPrimitives.hkdfExpand(defaultHkdf, "info".toByteArray(), 64).size)
        assertTrue(runCatching { RelaisCryptoPrimitives.hkdfExpand(defaultHkdf, ByteArray(0), 0) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { RelaisCryptoPrimitives.hkdfExpand(defaultHkdf, ByteArray(0), 255 * 32 + 1) }.exceptionOrNull() is IllegalArgumentException)

        // PBKDF2 default iterations (600_000) & guards
        val salt = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        assertEquals(32, RelaisCryptoPrimitives.deriveKeyPbkdf2("pass".toCharArray(), salt).size)
        assertTrue(runCatching { RelaisCryptoPrimitives.deriveKeyPbkdf2(CharArray(0), salt, 10_000) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { RelaisCryptoPrimitives.deriveKeyPbkdf2("p".toCharArray(), ByteArray(0), 10_000) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { RelaisCryptoPrimitives.deriveKeyPbkdf2("p".toCharArray(), salt, 9_999) }.exceptionOrNull() is IllegalArgumentException)

        // AES-GCM default aad, explicit iv12, and guards
        val key32 = RelaisCryptoPrimitives.randomBytes(32)
        val iv12 = RelaisCryptoPrimitives.randomBytes(12)
        val plain = "hello".toByteArray()
        val sealedDefault = RelaisCryptoPrimitives.aesGcmEncrypt(key32, plain, iv12 = iv12)
        assertArrayEquals(plain, RelaisCryptoPrimitives.aesGcmDecrypt(key32, sealedDefault))

        assertTrue(runCatching { RelaisCryptoPrimitives.aesGcmEncrypt(ByteArray(16), plain) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { RelaisCryptoPrimitives.aesGcmEncrypt(key32, plain, iv12 = ByteArray(8)) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { RelaisCryptoPrimitives.aesGcmDecrypt(ByteArray(16), sealedDefault) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { RelaisCryptoPrimitives.aesGcmDecrypt(key32, ByteArray(10)) }.exceptionOrNull() is SecurityException)
    }

    @Test
    fun blkVault1StreamCoversKeyAndHeaderAndFrameValidationErrors() {
        val key32 = RelaisCryptoPrimitives.randomBytes(32)
        assertTrue(
            runCatching {
                RelaisCryptoPrimitives.encryptStreamBlkVault1(ByteArray(16), ByteArrayInputStream(ByteArray(0)), ByteArrayOutputStream())
            }.exceptionOrNull() is IllegalArgumentException,
        )
        assertTrue(
            runCatching {
                RelaisCryptoPrimitives.decryptStreamBlkVault1(ByteArray(16), ByteArrayInputStream(ByteArray(0)), ByteArrayOutputStream())
            }.exceptionOrNull() is IllegalArgumentException,
        )

        // Empty / truncated header
        assertTrue(
            runCatching {
                RelaisCryptoPrimitives.decryptStreamBlkVault1(key32, ByteArrayInputStream(byteArrayOf(1, 2)), ByteArrayOutputStream())
            }.exceptionOrNull() is SecurityException,
        )

        // Invalid magic
        assertTrue(
            runCatching {
                RelaisCryptoPrimitives.decryptStreamBlkVault1(key32, ByteArrayInputStream("NOTVAULT1".toByteArray()), ByteArrayOutputStream())
            }.exceptionOrNull() is SecurityException,
        )

        // Invalid declared chunk size (0 and > 1 MiB)
        for (badSize in listOf(0, 1024 * 1024 + 1)) {
            val baos = ByteArrayOutputStream()
            DataOutputStream(baos).use { dos ->
                dos.write("BLKVAULT1".toByteArray())
                dos.write(ByteArray(12))
                dos.writeInt(badSize)
            }
            assertTrue(
                runCatching {
                    RelaisCryptoPrimitives.decryptStreamBlkVault1(key32, ByteArrayInputStream(baos.toByteArray()), ByteArrayOutputStream())
                }.exceptionOrNull() is SecurityException,
            )
        }

        // Truncated right before frame cipherLen (no frames after header)
        val headerOnly = ByteArrayOutputStream().apply {
            DataOutputStream(this).use { dos ->
                dos.write("BLKVAULT1".toByteArray())
                dos.write(ByteArray(12))
                dos.writeInt(RelaisCryptoPrimitives.STREAM_CHUNK_BYTES)
            }
        }.toByteArray()
        assertTrue(
            runCatching {
                RelaisCryptoPrimitives.decryptStreamBlkVault1(key32, ByteArrayInputStream(headerOnly), ByteArrayOutputStream())
            }.exceptionOrNull() is SecurityException,
        )

        // Corrupted frame cipherLen (< 16 and > declaredChunkSize + 64)
        for (badLen in listOf(8, RelaisCryptoPrimitives.STREAM_CHUNK_BYTES + 100)) {
            val badFrame = ByteArrayOutputStream().apply {
                DataOutputStream(this).use { dos ->
                    dos.write(headerOnly)
                    dos.writeInt(badLen)
                }
            }.toByteArray()
            assertTrue(
                runCatching {
                    RelaisCryptoPrimitives.decryptStreamBlkVault1(key32, ByteArrayInputStream(badFrame), ByteArrayOutputStream())
                }.exceptionOrNull() is SecurityException,
            )
        }
    }

    @Test
    fun x25519CurveCoversKeyPairWipeValidationAndErrorPaths() {
        val kp1 = X25519Curve.generateKeyPair()
        val kp2 = X25519Curve.generateKeyPair(SecureRandom())
        assertTrue(X25519Curve.isValidPeerPublicKey(kp1.publicKey))
        assertTrue(X25519Curve.isValidPeerPublicKey(kp2.publicKey))
        assertArrayEquals(
            X25519Curve.computeSharedSecret(kp1.privateKey, kp2.publicKey),
            X25519Curve.computeSharedSecret(kp2.privateKey, kp1.publicKey),
        )
        kp1.wipePrivate()
        assertTrue(X25519Curve.isAllZeroConstantTime(kp1.privateKey))
        kp2.wipePrivate()

        // Invalid sizes
        assertTrue(runCatching { X25519Curve.publicKeyFromPrivate(ByteArray(16)) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { X25519Curve.scalarMult(ByteArray(16), ByteArray(32)) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { X25519Curve.scalarMult(ByteArray(32), ByteArray(16)) }.exceptionOrNull() is IllegalArgumentException)

        // Low-order / invalid peer public keys
        assertFalse(X25519Curve.isValidPeerPublicKey(null))
        assertFalse(X25519Curve.isValidPeerPublicKey(ByteArray(16)))
        assertFalse(X25519Curve.isValidPeerPublicKey(ByteArray(32)))
        val lowOrderPoint = ByteArray(32).also { it[0] = 1 }
        assertFalse(X25519Curve.isValidPeerPublicKey(lowOrderPoint))
        assertTrue(
            runCatching {
                X25519Curve.computeSharedSecret(ByteArray(32) { 7 }, lowOrderPoint)
            }.exceptionOrNull() is SecurityException,
        )
    }

    @Test
    fun systemWallClockReturnsPositiveEpochTime() {
        assertTrue(SystemWallClock().currentTimeMillis() > 0L)
    }
}
