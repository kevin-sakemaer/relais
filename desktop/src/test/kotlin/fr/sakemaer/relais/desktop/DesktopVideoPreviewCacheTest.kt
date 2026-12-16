package fr.sakemaer.relais.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopDatabase
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.engine.DesktopInboundStorageAdapter
import fr.sakemaer.relais.desktop.engine.DesktopMessageForwarder
import fr.sakemaer.relais.desktop.engine.DesktopOutboundDispatcher
import fr.sakemaer.relais.desktop.platform.DesktopMediaAndTileHelper
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.desktop.platform.DesktopSecretStore
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.features.media.domain.MediaPreviewMetadata
import fr.sakemaer.relais.features.media.domain.MediaThumbnailAspectPolicy
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundAttachmentData
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundMessageToPersist
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.ui.screens.SharedConversationPane
import fr.sakemaer.relais.shared.ui.theme.RelaisSharedTheme
import fr.sakemaer.relais.shared.ui.theme.SharedThemeMode
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class DesktopVideoPreviewCacheTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createTestJpegBytes(width: Int, height: Int): ByteArray {
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.color = Color(0x0E, 0x65, 0x65)
        g.fillRect(0, 0, width, height)
        g.dispose()
        val out = ByteArrayOutputStream()
        ImageIO.write(img, "jpg", out)
        return out.toByteArray()
    }

    @Test
    fun vaultSidecarRoundTripCloneDeleteAndFastBitmapLoadWithoutVideoExport() {
        val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = tempFolder.root.path, osName = "Linux")
        val vault = DesktopVault(dirs, DesktopSecretStore(dirs, useOsBackend = false))
        val helper = DesktopMediaAndTileHelper(dirs, vault)

        // Note: dummy invalid video bytes — loadVaultVideoThumbnailBitmap MUST succeed from .thumb sidecar
        // without touching ffmpeg or trying to decode the dummy video payload.
        val videoName = vault.saveAttachmentBytes(byteArrayOf(0x00, 0x01, 0x02, 0x03))
        val jpegBytes = createTestJpegBytes(270, 480)
        assertTrue(vault.saveThumbnailBytes(videoName, jpegBytes))
        assertArrayEquals(jpegBytes, vault.readThumbnailBytes(videoName))

        val loaded = helper.loadVaultVideoThumbnailBitmap(videoName)
        assertNotNull(loaded)
        assertEquals(270, loaded!!.width)
        assertEquals(480, loaded.height)
        assertNotNull(helper.getCachedVideoThumbnailBitmap(videoName))

        val cloned = vault.cloneAttachment(videoName)
        assertNotNull(cloned)
        assertArrayEquals(jpegBytes, vault.readThumbnailBytes(cloned!!))

        vault.deleteAttachment(videoName)
        assertNull(vault.readAttachmentBytes(videoName))
        assertNull(vault.readThumbnailBytes(videoName))
        assertFalseFile(File(dirs.vaultDir, "${videoName}.thumb"))
    }

    private fun assertFalseFile(file: File) {
        assertTrue("Sidecar file ${file.name} must be deleted", !file.exists())
    }

    @Test
    fun desktopVideoBubbleUsesPrecomputedAspectRatioOnFrameZeroBeforeAsyncThumbLoads() {
        val peerDest = "11".repeat(16)
        val thumbPath = "video_portrait.bin"
        val previewJpeg = createTestJpegBytes(270, 480)
        val expectedBox = MediaThumbnailAspectPolicy.computeThumbnailSize(
            intrinsicWidth = 1080,
            intrinsicHeight = 1920,
            maxWidthDp = 320f,
            maxHeightDp = 360f,
        )

        var asyncLoader by mutableStateOf<((String) -> ImageBitmap?)?>(null)
        DesktopComposeUiTest(width = 720, height = 720, density = Density(1f)).runTest {
            val msg = SharedMessage(
                messageHash = "v1",
                conversationId = peerDest,
                isGroup = false,
                senderDestHash = peerDest,
                outgoing = false,
                body = "",
                kind = SharedMessageKind.VIDEO,
                deliveryState = SharedDeliveryState.DELIVERED,
                attachmentPath = thumbPath,
                attachmentName = "clip.mp4",
                attachmentMime = "video/mp4",
                mediaDurationMs = 9_000L,
                metadataJson = MediaPreviewMetadata.encode(1080, 1920),
                timestampMs = 1_734_100_000_000L,
            )
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.DARK, languageTag = "en") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        SharedConversationPane(
                            conversationId = peerDest,
                            title = "Alice",
                            isGroup = false,
                            isSelfNote = false,
                            routeSummary = "Internet · 1 hop",
                            isSharingLiveLocation = false,
                            messages = listOf(msg),
                            senderNameResolver = { "Alice" },
                            typingSummary = null,
                            playingMessageHash = null,
                            isRecordingVoice = false,
                            imageLoader = { null },
                            videoThumbLoader = asyncLoader,
                            onStartCall = null,
                            onOpenInfo = {},
                            onSendText = { _, _ -> },
                            onTypingChanged = {},
                            onAttachFile = {},
                            onToggleVoiceRecord = {},
                            onToggleVoicePlay = {},
                            onOpenImage = {},
                            onOpenAttachment = {},
                            onSaveAttachment = {},
                            onOpenLocation = {},
                            onAddSharedContact = {},
                            onReact = { _, _ -> },
                            onCopyText = {},
                            onDeleteMessage = {},
                        )
                    }
                }
            }
            waitForIdle()
            val frame0Bounds = onNodeWithText("0:09").getUnclippedBoundsInRoot()
            val frame0Height = frame0Bounds.bottom.value - frame0Bounds.top.value
            val frame0Top = frame0Bounds.top.value

            // Simulate delayed thumbnail decode after first layout frame
            asyncLoader = {
                org.jetbrains.skia.Image.makeFromEncoded(previewJpeg).toComposeImageBitmap()
            }
            waitForIdle()
            val afterBounds = onNodeWithText("0:09").getUnclippedBoundsInRoot()
            val afterHeight = afterBounds.bottom.value - afterBounds.top.value
            val afterTop = afterBounds.top.value

            assertTrue("Portrait video should reserve tall container (~360dp) instead of compact fallback row", expectedBox.heightDp > 300f)
            assertEquals("Top position must not shift once thumbnail bitmap arrives", frame0Top, afterTop, 1.5f)
            assertEquals("Height must stay identical once thumbnail bitmap arrives", frame0Height, afterHeight, 1.5f)
        }
    }

    @Test
    fun inboundImageAndVideoForwardPreserveDimensionsMetadata() {
        val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = tempFolder.root.path, osName = "Linux")
        val vault = DesktopVault(dirs, DesktopSecretStore(dirs, useOsBackend = false))
        val db = DesktopDatabase(dirs)
        try {
            val idDao = DesktopIdentityNetworkDao(db, vault)
            val contactsDao = DesktopContactsGroupsDao(db, vault)
            val msgsDao = DesktopMessagesDao(db, vault, contactsDao)
            idDao.resolveOrCreateIdentity("Alice", true)
            val peer = "11".repeat(16)
            val other = "22".repeat(16)
            contactsDao.upsertContact(peer, "Bob", "33".repeat(16), "44".repeat(64), "TRUSTED")
            contactsDao.upsertContact(other, "Charlie", "55".repeat(16), "66".repeat(64), "TRUSTED")

            val adapter = DesktopInboundStorageAdapter(idDao, contactsDao, msgsDao, vault, ConcurrentHashMap()) {}
            val pngOut = ByteArrayOutputStream().also {
                ImageIO.write(BufferedImage(640, 360, BufferedImage.TYPE_INT_RGB), "png", it)
            }.toByteArray()
            adapter.storeInboundMessage(
                InboundMessageToPersist(
                    messageHash = "in_img_1",
                    conversationId = peer,
                    isGroup = false,
                    senderDestHash = peer,
                    senderNameHint = "Bob",
                    body = "",
                    kind = "IMAGE",
                    timestampMs = 1_000L,
                    attachment = InboundAttachmentData("IMAGE", "png", "shot.png", "image/png", pngOut),
                ),
            )
            val storedImg = msgsDao.getMessage("in_img_1")!!
            assertEquals("""{"w":640,"h":360}""", storedImg.metadataJson)

            // Also verify forwarder preserves dimension metadata on VIDEO
            val vidVault = vault.saveAttachmentBytes(byteArrayOf(1, 2, 3))
            val thumbBytes = createTestJpegBytes(240, 426)
            vault.saveThumbnailBytes(vidVault, thumbBytes)
            msgsDao.upsertMessage(
                SharedMessage(
                    messageHash = "vid_src_1",
                    conversationId = peer,
                    isGroup = false,
                    senderDestHash = peer,
                    outgoing = false,
                    body = "",
                    kind = SharedMessageKind.VIDEO,
                    deliveryState = SharedDeliveryState.DELIVERED,
                    attachmentPath = vidVault,
                    attachmentMime = "video/mp4",
                    attachmentName = "clip.mp4",
                    attachmentSizeBytes = 3L,
                    mediaDurationMs = 5_000L,
                    metadataJson = """{"w":1080,"h":1920,"ignore":"secret"}""",
                    timestampMs = 2_000L,
                ),
            )
            val outbound = DesktopOutboundDispatcher(idDao, contactsDao, msgsDao, vault)
            val forwardedCount = kotlinx.coroutines.runBlocking {
                DesktopMessageForwarder.forwardMessage(
                    msgsDao, vault, outbound, idDao.getLocalIdentityRow()!!.lxmfDestHex,
                    null, null, "vid_src_1", listOf(other to false),
                )
            }
            assertEquals(1, forwardedCount)
            val forwardedVid = msgsDao.listMessages(other).single()
            assertEquals("""{"w":1080,"h":1920}""", forwardedVid.metadataJson)
            assertArrayEquals(thumbBytes, vault.readThumbnailBytes(forwardedVid.attachmentPath))
        } finally {
            db.close()
        }
    }
}
