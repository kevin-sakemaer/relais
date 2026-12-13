package fr.sakemaer.relais.desktop

import fr.sakemaer.relais.desktop.data.DesktopBackupService
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopDatabase
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.di.desktopModule
import fr.sakemaer.relais.desktop.platform.DesktopAppDirs
import fr.sakemaer.relais.desktop.platform.DesktopOsKind
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.desktop.platform.DesktopSecretStore
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.shared.core.SharedConstants
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.i18n.SharedStringsCatalog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import java.io.File
import java.nio.file.Files

class DesktopArchitectureAndDbTest {

    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("relais-desktop-test").toFile()
    }

    @After
    fun tearDown() {
        runCatching { stopKoin() }
        tempDir.deleteRecursively()
    }

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null && !(File(dir, "settings.gradle.kts").isFile && File(dir, "desktop/build.gradle.kts").isFile)) {
            dir = dir.parentFile
        }
        return dir ?: error("Unable to locate repo root")
    }

    @Test
    fun allSharedAndDesktopMainKotlinFilesStayWithin400Lines() {
        val root = findRepoRoot()
        val violations = ArrayList<String>()
        for (rel in listOf("relais-shared/src/commonMain", "desktop/src/main")) {
            File(root, rel).walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { f ->
                val count = f.readLines().size
                if (count > 400) violations += "${f.relativeTo(root).path}: $count lines"
            }
        }
        assertTrue("400-line ceiling violations:\n${violations.joinToString("\n")}", violations.isEmpty())
    }

    @Test
    fun osPathsResolveCleanlyAcrossLinuxMacosAndWindows() {
        val lx = DesktopOsPaths.resolveAppDirs(overrideDir = File(tempDir, "lx").path, osName = "Linux")
        assertEquals(DesktopOsKind.LINUX, lx.os)
        assertTrue(lx.vaultDir.isDirectory)
        assertTrue(DesktopOsPaths.detectOs("Mac OS X") == DesktopOsKind.MACOS)
        assertTrue(DesktopOsPaths.detectOs("Windows 11") == DesktopOsKind.WINDOWS)
    }

    @Test
    fun databaseVaultNoteToSelfTelemetryAndBackupRoundTrip() {
        val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = tempDir.path, osName = "Linux")
        val secrets = DesktopSecretStore(dirs, useOsBackend = false)
        val vault = DesktopVault(dirs, secrets)
        val db = DesktopDatabase(dirs)
        try {
            val idDao = DesktopIdentityNetworkDao(db, vault)
            val contactsDao = DesktopContactsGroupsDao(db, vault)
            val msgsDao = DesktopMessagesDao(db, vault, contactsDao)
            val backupSvc = DesktopBackupService(idDao, contactsDao)

            idDao.resolveOrCreateIdentity("Bob", true)
            val aliceDest = "11".repeat(16)
            contactsDao.upsertContact(aliceDest, "Alice", "22".repeat(16), "33".repeat(64), "TRUSTED")

            // Note to Self starts immediately in READ (peerReadAtMs > 0)
            val selfMsg = SharedMessage(
                messageHash = "self1",
                conversationId = SharedConstants.SELF_NOTE_ID,
                isGroup = false,
                senderDestHash = aliceDest,
                outgoing = true,
                body = "Local encrypted note",
                kind = SharedMessageKind.TEXT,
                deliveryState = SharedDeliveryState.SENDING,
                timestampMs = 1000L,
            )
            msgsDao.upsertMessage(selfMsg)
            val storedSelf = msgsDao.getMessage("self1")
            assertNotNull(storedSelf)
            assertTrue(storedSelf!!.peerReadAtMs > 0L)
            assertEquals(SharedDeliveryState.DELIVERED, storedSelf.deliveryState)

            // Wire-hash reply_to_hash resolution & Read monotonic protection
            msgsDao.linkWireHash("wire_target_1", "local_target_1", aliceDest)
            msgsDao.upsertMessage(
                SharedMessage(
                    messageHash = "local_target_1",
                    conversationId = aliceDest,
                    isGroup = false,
                    senderDestHash = aliceDest,
                    outgoing = true,
                    body = "Original",
                    kind = SharedMessageKind.TEXT,
                    deliveryState = SharedDeliveryState.SENT,
                    timestampMs = 1500L,
                ),
            )
            msgsDao.markPeerReadByHashOrWire("wire_target_1", 4000L)
            msgsDao.updateDeliveryState("local_target_1", SharedDeliveryState.FAILED, 0L)
            val afterDowngradeAttempt = msgsDao.getMessage("local_target_1")
            assertNotNull(afterDowngradeAttempt)
            assertTrue(afterDowngradeAttempt!!.peerReadAtMs == 4000L)
            assertEquals(SharedDeliveryState.DELIVERED, afterDowngradeAttempt.deliveryState)

            msgsDao.upsertMessage(
                SharedMessage(
                    messageHash = "reply_wire_1",
                    conversationId = aliceDest,
                    isGroup = false,
                    senderDestHash = aliceDest,
                    outgoing = false,
                    body = "Reply via wire hash",
                    kind = SharedMessageKind.TEXT,
                    deliveryState = SharedDeliveryState.DELIVERED,
                    replyToHash = "wire_target_1",
                    replyQuote = "Original",
                    timestampMs = 2000L,
                ),
            )
            assertEquals("local_target_1", msgsDao.getMessage("reply_wire_1")?.replyToHash)

            // Vault file stream round-trip
            val secretBytes = "Hello Desktop Reticulum".toByteArray()
            val vName = vault.saveAttachmentBytes(secretBytes)
            assertTrue(secretBytes.contentEquals(vault.readAttachmentBytes(vName)))

            // Backup export & restore
            val exported = backupSvc.exportEncrypted("pass1234")
            assertTrue(backupSvc.importEncrypted(exported, "pass1234"))

            // Telemetry ordering check
            contactsDao.insertTelemetrySample("s1", aliceDest, """{"ts":10,"batt":80}""", 10_000L)
            contactsDao.insertTelemetrySample("s2", aliceDest, """{"ts":20,"batt":85}""", 20_000L)
            val rows = contactsDao.listRecentTelemetryJson(aliceDest, 1)
            assertEquals(1, rows.size)
            assertEquals(20_000L, rows.first().first)
        } finally {
            db.close()
        }
    }

    @Test
    fun koinDesktopModuleStartsCleanly() {
        val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = File(tempDir, "koin").path, osName = "Linux")
        val koin = startKoin { modules(desktopModule(dirsOverride = dirs, useOsSecretBackend = false, enableNetworkSockets = false)) }
        assertNotNull(koin.koin.get<DesktopDatabase>())
        assertNotNull(koin.koin.get<DesktopVault>())
        koin.koin.get<DesktopDatabase>().close()
    }

    @Test
    fun allSharedAndDesktopTrKeysExistInEnAndFrCatalog() {
        val root = findRepoRoot()
        val trCallRegex = Regex("""\btr(?:Fmt)?\(\s*"([a-z0-9_]+)"\s*[,)]""")
        val missingEn = ArrayList<String>()
        val missingFr = ArrayList<String>()
        for (rel in listOf("relais-shared/src/commonMain", "desktop/src/main")) {
            File(root, rel).walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { f ->
                trCallRegex.findAll(f.readText()).forEach { m ->
                    val key = m.groupValues[1]
                    if (!SharedStringsCatalog.en.containsKey(key)) missingEn += "${f.name}:$key"
                    if (!SharedStringsCatalog.fr.containsKey(key)) missingFr += "${f.name}:$key"
                }
            }
        }
        assertTrue("Missing EN tr() keys: $missingEn", missingEn.isEmpty())
        assertTrue("Missing FR tr() keys: $missingFr", missingFr.isEmpty())
    }
}
