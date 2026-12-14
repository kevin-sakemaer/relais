package fr.sakemaer.relais.core

import fr.sakemaer.relais.core.backup.BackupContactEntry
import fr.sakemaer.relais.core.backup.BackupGroupEntry
import fr.sakemaer.relais.core.backup.BackupGroupMemberEntry
import fr.sakemaer.relais.core.backup.RelaisBackupCodec
import fr.sakemaer.relais.core.backup.RelaisBackupPayload
import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class RelVault1MigrationTest {

    @Test
    fun encryptVaultStream_writesRelVault1HeaderAndReadsBothRelVault1AndLegacyBlkVault1() {
        val key = RelaisCryptoPrimitives.randomBytes(32)
        val sizes = listOf(0, 1, 512, RelaisCryptoPrimitives.STREAM_CHUNK_BYTES, RelaisCryptoPrimitives.STREAM_CHUNK_BYTES * 2 + 111)

        for (size in sizes) {
            val plain = ByteArray(size) { ((it * 17 + 3) and 0xFF).toByte() }
            val out = ByteArrayOutputStream()
            RelaisCryptoPrimitives.encryptVaultStream(key, ByteArrayInputStream(plain), out)
            val cipher = out.toByteArray()

            assertEquals("RELVAULT1", cipher.copyOfRange(0, 9).toString(Charsets.US_ASCII))
            assertFalse(RelaisCryptoPrimitives.isLegacyBlkVault1Header(cipher))

            val decryptedRel = ByteArrayOutputStream()
            RelaisCryptoPrimitives.decryptVaultStream(key, ByteArrayInputStream(cipher), decryptedRel)
            assertArrayEquals(plain, decryptedRel.toByteArray())

            val legacyCipher = cipher.copyOf()
            System.arraycopy("BLKVAULT1".toByteArray(Charsets.US_ASCII), 0, legacyCipher, 0, 9)
            assertTrue(RelaisCryptoPrimitives.isLegacyBlkVault1Header(legacyCipher))

            val decryptedLegacy = ByteArrayOutputStream()
            RelaisCryptoPrimitives.decryptVaultStream(key, ByteArrayInputStream(legacyCipher), decryptedLegacy)
            assertArrayEquals(plain, decryptedLegacy.toByteArray())
        }
    }

    @Test
    fun isLegacyBlkVault1Header_rejectsShortAndNonMatchingHeaders() {
        assertFalse(RelaisCryptoPrimitives.isLegacyBlkVault1Header("BLK".toByteArray(Charsets.US_ASCII)))
        assertFalse(RelaisCryptoPrimitives.isLegacyBlkVault1Header("BLKVAULT2".toByteArray(Charsets.US_ASCII)))
        assertFalse(RelaisCryptoPrimitives.isLegacyBlkVault1Header("RELVAULT1".toByteArray(Charsets.US_ASCII)))
        assertTrue(RelaisCryptoPrimitives.isLegacyBlkVault1Header("BLKVAULT1_EXTRA".toByteArray(Charsets.US_ASCII)))
    }

    @Test
    fun backupCodec_writesRelVault1AndStillDecryptsLegacyBlkVault1Backups() {
        val payload = RelaisBackupPayload(
            displayName = "Alice",
            privateKeyHex = "aa".repeat(64),
            contacts = listOf(
                BackupContactEntry("11".repeat(16), "Bob", "22".repeat(16), "33".repeat(64), "TRUSTED"),
            ),
            groups = listOf(
                BackupGroupEntry("grp-1", "Team", listOf(BackupGroupMemberEntry("11".repeat(16), "Bob", "33".repeat(64)))),
            ),
        )
        val pass = "correct-horse-battery-staple".toCharArray()
        val encrypted = RelaisBackupCodec.encrypt(payload, pass, pbkdf2Iterations = 10_000)

        assertEquals("RELBAK1:", encrypted.copyOfRange(0, 8).toString(Charsets.US_ASCII))
        assertEquals("RELVAULT1", encrypted.copyOfRange(24, 33).toString(Charsets.US_ASCII))
        assertEquals(payload, RelaisBackupCodec.decrypt(encrypted, pass, pbkdf2Iterations = 10_000))

        val legacyBackup = encrypted.copyOf()
        System.arraycopy("BLKVAULT1".toByteArray(Charsets.US_ASCII), 0, legacyBackup, 24, 9)
        assertEquals(payload, RelaisBackupCodec.decrypt(legacyBackup, pass, pbkdf2Iterations = 10_000))
    }
}
