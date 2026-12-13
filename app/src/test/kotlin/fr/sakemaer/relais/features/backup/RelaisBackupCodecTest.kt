package fr.sakemaer.relais.features.backup

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.features.backup.domain.BackupContactEntry
import fr.sakemaer.relais.features.backup.domain.BackupGroupEntry
import fr.sakemaer.relais.features.backup.domain.BackupGroupMemberEntry
import fr.sakemaer.relais.features.backup.domain.RelaisBackupCodec
import fr.sakemaer.relais.features.backup.domain.RelaisBackupPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RelaisBackupCodecTest {

    @Test
    fun encryptAndDecryptBackupRoundTripsAndRejectsWrongPassphrase() {
        val id = RnsIdentity.generate()
        val privHex = RelaisCryptoPrimitives.toHexLower(id.getPrivateKeyBytes())
        val payload = RelaisBackupPayload(
            displayName = "Camille",
            privateKeyHex = privHex,
            contacts = listOf(BackupContactEntry("aa".repeat(16), "Bob", "bb".repeat(16), "cc".repeat(64), "TRUSTED")),
            groups = listOf(BackupGroupEntry("dd".repeat(16), "Famille", listOf(BackupGroupMemberEntry("aa".repeat(16), "Bob", "")))),
        )
        val encrypted = RelaisBackupCodec.encrypt(payload, "motdepasse-secret".toCharArray(), pbkdf2Iterations = 10_000)

        assertNull(RelaisBackupCodec.decrypt(encrypted, "mauvais-mdp".toCharArray(), pbkdf2Iterations = 10_000))

        val decrypted = RelaisBackupCodec.decrypt(encrypted, "motdepasse-secret".toCharArray(), pbkdf2Iterations = 10_000)
        assertNotNull(decrypted)
        assertEquals("Camille", decrypted!!.displayName)
        assertEquals(privHex, decrypted.privateKeyHex)
        assertEquals(1, decrypted.contacts.size)
        assertEquals("Bob", decrypted.contacts.first().displayName)
        assertEquals(1, decrypted.groups.size)
        assertEquals("Famille", decrypted.groups.first().name)
        id.wipe()
    }
}
