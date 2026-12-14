package fr.sakemaer.relais.desktop

import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.desktop.platform.DesktopSecretStore
import fr.sakemaer.relais.desktop.platform.DesktopVault
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DesktopVaultMigrationTest {

    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("relais-vault-mig").toFile()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun desktopVaultWritesRelVault1ReadsLegacyBlkVault1AndMigratesAtomically() {
        val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = tempDir.path, osName = "Linux")
        val secrets = DesktopSecretStore(dirs, useOsBackend = false)
        val vault = DesktopVault(dirs, secrets)

        val freshPlain = "fresh-relvault-bytes".toByteArray(Charsets.UTF_8)
        val freshName = vault.saveAttachmentBytes(freshPlain)
        val freshFile = File(dirs.vaultDir, freshName)
        assertEquals("RELVAULT1", freshFile.readBytes().copyOfRange(0, 9).toString(Charsets.US_ASCII))
        assertArrayEquals(freshPlain, vault.readAttachmentBytes(freshName))

        val legacyPlain = ByteArray(70_000) { (it * 13).toByte() }
        val legacyName = vault.saveAttachmentBytes(legacyPlain)
        val legacyFile = File(dirs.vaultDir, legacyName)
        val bytes = legacyFile.readBytes()
        System.arraycopy("BLKVAULT1".toByteArray(Charsets.US_ASCII), 0, bytes, 0, 9)
        legacyFile.writeBytes(bytes)
        assertEquals("BLKVAULT1", legacyFile.readBytes().copyOfRange(0, 9).toString(Charsets.US_ASCII))

        // Readable even before migration runs
        assertArrayEquals(legacyPlain, vault.readAttachmentBytes(legacyName))

        // Stale temp leftovers from interrupted runs should be cleaned safely
        File(dirs.vaultDir, "stale.plain.migrating").writeText("leftover")

        assertEquals(1, vault.migrateLegacyAttachments())
        assertEquals("RELVAULT1", legacyFile.readBytes().copyOfRange(0, 9).toString(Charsets.US_ASCII))
        assertArrayEquals(legacyPlain, vault.readAttachmentBytes(legacyName))
        assertArrayEquals(freshPlain, vault.readAttachmentBytes(freshName))
        assertEquals(0, vault.migrateLegacyAttachments())
    }
}
