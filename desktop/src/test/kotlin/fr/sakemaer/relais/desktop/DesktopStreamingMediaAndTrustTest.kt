package fr.sakemaer.relais.desktop

import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopDatabase
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.engine.DesktopInboundStorageAdapter
import fr.sakemaer.relais.desktop.engine.DesktopMediaSendHelper
import fr.sakemaer.relais.desktop.engine.DesktopStreamingOutboundHelper
import fr.sakemaer.relais.desktop.platform.DesktopMediaAndTileHelper
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.desktop.platform.DesktopSecretStore
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.features.media.domain.MediaQualityMode
import fr.sakemaer.relais.features.media.domain.MediaQualityPolicy
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundAttachmentData
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundMessageToPersist
import fr.sakemaer.relais.shared.core.SharedMessageKind
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap

class DesktopStreamingMediaAndTrustTest {

    @Test
    fun desktopVaultStreamMediaSendAndInboundSpoolIngestionWorkWithoutFullRamBuffer() {
        val dir = Files.createTempDirectory("relais_desk_stream_test_").toFile()
        try {
            val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = dir.path, osName = "Linux")
            val vault = DesktopVault(dirs, DesktopSecretStore(dirs, useOsBackend = false))
            val db = DesktopDatabase(dirs)
            val identityDao = DesktopIdentityNetworkDao(db, vault)
            val contactsDao = DesktopContactsGroupsDao(db, vault)
            val messagesDao = DesktopMessagesDao(db, vault, contactsDao)
            val media = DesktopMediaAndTileHelper(dirs, vault)

            // Vault stream round-trip
            val sample = ByteArray(120_000) { ((it * 19 + 1) % 249).toByte() }
            val vName = ByteArrayInputStream(sample).use { vault.saveAttachmentStream(it) }
            val exported = File(dir, "exported.bin")
            assertTrue(vault.exportAttachmentToFile(vName, exported))
            assertArrayEquals(sample, exported.readBytes())
            assertTrue(vault.hasSufficientSpace(1024L))

            // DesktopMediaSendHelper keeps large files as sourceFile (bytes == null)
            val archive = File(dir, "big.tar.zst").apply { writeBytes(sample) }
            val profile = MediaQualityPolicy.resolveProfile(MediaQualityMode.HIGH_ORIGINAL, null, emptyList())
            val prep = DesktopMediaSendHelper.prepareFileToSend(archive, profile, media, dir)
                as DesktopMediaSendHelper.PrepareOutcome.Ready
            assertEquals(SharedMessageKind.FILE, prep.attachment.kind)
            assertNull(prep.attachment.bytes)
            assertEquals(archive, prep.attachment.sourceFile)
            assertEquals(sample.size.toLong(), prep.attachment.sizeBytes)

            // Inbound spooled file is vaulted and deleted from spool
            val spoolFile = File(dir, "inbound_video.tmp").apply { writeBytes(sample) }
            val adapter = DesktopInboundStorageAdapter(identityDao, contactsDao, messagesDao, vault, ConcurrentHashMap()) {}
            adapter.storeInboundMessage(
                InboundMessageToPersist(
                    messageHash = "aa".repeat(32),
                    conversationId = "bb".repeat(16),
                    isGroup = false,
                    senderDestHash = "bb".repeat(16),
                    senderNameHint = "Peer",
                    body = "",
                    kind = "VIDEO",
                    attachment = InboundAttachmentData("VIDEO", "mp4", "clip.mp4", "video/mp4", ByteArray(0), 5000L, spoolFile.absolutePath, sample.size.toLong()),
                    timestampMs = 1_000L,
                ),
            )
            assertFalse(spoolFile.exists())
            val saved = messagesDao.listMessages("bb".repeat(16)).single()
            assertEquals(sample.size.toLong(), saved.attachmentSizeBytes)

            val wire = DesktopStreamingOutboundHelper.buildPreparedWire(contactsDao, vault, saved, "cc".repeat(16))
            assertTrue(wire.useStreaming)
            wire.tempFiles.forEach { it.delete() }
            db.close()
        } finally {
            dir.deleteRecursively()
        }
    }
}
