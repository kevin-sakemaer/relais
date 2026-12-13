package fr.sakemaer.relais.core.backup

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

class RelaisBackupCodecCompleteCoverageTest {

    @Test
    fun backupCodecRoundTripsWithDefaultAndCustomIterationsAndRejectsMalformedInputs() {
        val contact = BackupContactEntry("aa".repeat(16), "Alice", "bb".repeat(16), "cc".repeat(64), "TRUSTED")
        val member = BackupGroupMemberEntry("aa".repeat(16), "Alice", "cc".repeat(64))
        val group = BackupGroupEntry("dd".repeat(16), "Family", listOf(member))
        val payload = RelaisBackupPayload(
            displayName = "Bob",
            privateKeyHex = "ee".repeat(64),
            contacts = listOf(contact),
            groups = listOf(group),
        )

        // Default PBKDF2 iterations round-trip + model getters
        val defaultEnc = RelaisBackupCodec.encrypt(payload, "pass-default".toCharArray())
        val defaultDec = RelaisBackupCodec.decrypt(defaultEnc, "pass-default".toCharArray())
        assertNotNull(defaultDec)
        assertEquals(payload, defaultDec)
        assertEquals("bb".repeat(16), contact.identityHash)
        assertEquals("cc".repeat(64), contact.publicKeyHex)
        assertEquals("TRUSTED", contact.trustState)
        assertEquals("aa".repeat(16), member.destHash)
        assertEquals("Alice", member.displayName)
        assertEquals("cc".repeat(64), member.publicKeyHex)
        assertEquals("dd".repeat(16), group.groupId)

        // Empty passphrase rejected on encrypt & decrypt
        assertThrows(IllegalArgumentException::class.java) {
            RelaisBackupCodec.encrypt(payload, CharArray(0), pbkdf2Iterations = 10_000)
        }
        assertNull(RelaisBackupCodec.decrypt(defaultEnc, CharArray(0), pbkdf2Iterations = 10_000))

        // Too short ciphertext & wrong magic rejected
        assertNull(RelaisBackupCodec.decrypt("RELBAK1:".toByteArray(Charsets.US_ASCII), "pass".toCharArray(), 10_000))
        val badMagic = ByteArray(40) { 0x42 }
        assertNull(RelaisBackupCodec.decrypt(badMagic, "pass".toCharArray(), 10_000))

        // Wrong passphrase -> null
        val fastEnc = RelaisBackupCodec.encrypt(payload, "correct".toCharArray(), pbkdf2Iterations = 10_000)
        assertNull(RelaisBackupCodec.decrypt(fastEnc, "wrong".toCharArray(), pbkdf2Iterations = 10_000))

        // Helper to encrypt arbitrary inner payload bytes inside valid RELBAK1 envelope
        fun wrapPlain(plain: ByteArray, pass: CharArray = "k".toCharArray()): ByteArray {
            val magic = "RELBAK1:".toByteArray(Charsets.US_ASCII)
            val salt = RelaisCryptoPrimitives.randomBytes(16)
            val key = RelaisCryptoPrimitives.deriveKeyPbkdf2(pass, salt, iterations = 10_000)
            val out = ByteArrayOutputStream()
            out.write(magic)
            out.write(salt)
            RelaisCryptoPrimitives.encryptStreamBlkVault1(key, ByteArrayInputStream(plain), out)
            RelaisCryptoPrimitives.wipeBytes(key)
            return out.toByteArray()
        }

        // Unsupported payload version -> null
        val badVersionPlain = ByteArrayOutputStream().also { baos ->
            DataOutputStream(baos).use { it.writeInt(99) }
        }.toByteArray()
        assertNull(RelaisBackupCodec.decrypt(wrapPlain(badVersionPlain), "k".toCharArray(), 10_000))

        // Negative or oversized string length -> caught and returns null
        val badLenPlain = ByteArrayOutputStream().also { baos ->
            DataOutputStream(baos).use {
                it.writeInt(1)
                it.writeInt(-5)
            }
        }.toByteArray()
        assertNull(RelaisBackupCodec.decrypt(wrapPlain(badLenPlain), "k".toCharArray(), 10_000))

        val hugeLenPlain = ByteArrayOutputStream().also { baos ->
            DataOutputStream(baos).use {
                it.writeInt(1)
                it.writeInt(32_000_000)
            }
        }.toByteArray()
        assertNull(RelaisBackupCodec.decrypt(wrapPlain(hugeLenPlain), "k".toCharArray(), 10_000))

        // Truncated binary -> null
        val truncatedPlain = ByteArrayOutputStream().also { baos ->
            DataOutputStream(baos).use {
                it.writeInt(1)
                it.writeInt(10)
                it.write("abc".toByteArray())
            }
        }.toByteArray()
        assertNull(RelaisBackupCodec.decrypt(wrapPlain(truncatedPlain), "k".toCharArray(), 10_000))
    }
}
