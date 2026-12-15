package fr.sakemaer.relais.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import fr.sakemaer.relais.desktop.platform.DesktopOsKind
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.desktop.platform.DesktopSecretStore
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.ui.screens.SharedConversationPane
import fr.sakemaer.relais.shared.ui.screens.SharedMediaGalleryPane
import fr.sakemaer.relais.shared.ui.theme.RelaisSharedTheme
import fr.sakemaer.relais.shared.ui.theme.SharedThemeMode
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

@OptIn(ExperimentalTestApi::class)
class DesktopVideoAndMediaExportTest {

    @Test
    fun safeExportFilenameAndStreamingVaultExportAndPruneWorkCleanly() {
        assertEquals("clip.mp4", DesktopOsPaths.buildSafeExportFileName("../../dir/clip.mp4", "video/mp4", "VIDEO"))
        assertEquals("my_clip.mp4", DesktopOsPaths.buildSafeExportFileName("my clip", "video/mp4", "VIDEO"))
        assertEquals("relais_media.mp4", DesktopOsPaths.buildSafeExportFileName("", "", "VIDEO"))
        assertEquals("shot.png", DesktopOsPaths.buildSafeExportFileName("shot", "image/png", "IMAGE"))

        val tempRoot = Files.createTempDirectory("relais_export_test").toFile()
        try {
            val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = tempRoot.absolutePath)
            val vault = DesktopVault(dirs, DesktopSecretStore(dirs, useOsBackend = false))
            val payload = ByteArray(128 * 1024) { (it % 251).toByte() }
            val vaultName = vault.saveAttachmentBytes(payload)
            val outFile = File(dirs.exportCacheDir, "streamed_clip.mp4")

            assertTrue(vault.exportAttachmentToFile(vaultName, outFile))
            assertArrayEquals(payload, outFile.readBytes())
            assertFalse(vault.exportAttachmentToFile("missing.bin", File(dirs.exportCacheDir, "missing.mp4")))

            val oldFile = File(dirs.exportCacheDir, "stale.mp4").apply {
                writeBytes(byteArrayOf(1, 2, 3))
                setLastModified(1_000L)
            }
            DesktopOsPaths.pruneExportCache(dirs.exportCacheDir, maxAgeMs = 1_000L, nowMs = 10_000L)
            assertFalse(oldFile.exists())
            assertTrue(outFile.exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun sharedMediaGalleryOpensVideosAndVideoReplyQuotesDoNotInvokeSkiaImageLoader() {
        val peerDest = "11".repeat(16)
        val myDest = "22".repeat(16)
        val videoMsg = SharedMessage(
            messageHash = "vid_hash_1",
            conversationId = peerDest,
            isGroup = false,
            senderDestHash = peerDest,
            outgoing = false,
            body = "",
            kind = SharedMessageKind.VIDEO,
            deliveryState = SharedDeliveryState.DELIVERED,
            attachmentPath = "vault_vid_1.bin",
            attachmentMime = "video/mp4",
            attachmentName = "demo_clip.mp4",
            attachmentSizeBytes = 1024L * 512L,
            mediaDurationMs = 12_000L,
            timestampMs = 1_734_100_000_000L,
        )
        val replyToVideo = SharedMessage(
            messageHash = "txt_reply_1",
            conversationId = peerDest,
            isGroup = false,
            senderDestHash = myDest,
            outgoing = true,
            body = "Nice clip!",
            kind = SharedMessageKind.TEXT,
            deliveryState = SharedDeliveryState.DELIVERED,
            replyToHash = "vid_hash_1",
            replyQuote = "Video",
            timestampMs = 1_734_100_010_000L,
        )

        var openedAttachment: SharedMessage? = null
        val imageLoaderCalls = mutableListOf<String>()

        DesktopComposeUiTest(width = 760, height = 600, density = Density(1f)).runTest {
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.DARK, languageTag = "en") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        SharedMediaGalleryPane(
                            contactName = "Alice",
                            messages = listOf(videoMsg),
                            isSelfNote = false,
                            imageLoader = { null },
                            onOpenImage = {},
                            onSaveAttachment = {},
                            onBackToProfile = {},
                            onClosePanel = {},
                            onOpenAttachment = { openedAttachment = it },
                        )
                    }
                }
            }
            waitForIdle()
            onNodeWithText("demo_clip.mp4").performClick()
            waitForIdle()
            assertEquals("vid_hash_1", openedAttachment?.messageHash)
        }

        DesktopComposeUiTest(width = 760, height = 600, density = Density(1f)).runTest {
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.DARK, languageTag = "en") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        SharedConversationPane(
                            conversationId = peerDest,
                            title = "Alice",
                            isGroup = false,
                            isSelfNote = false,
                            routeSummary = null,
                            isSharingLiveLocation = false,
                            messages = listOf(videoMsg, replyToVideo),
                            myDestHash = myDest,
                            senderNameResolver = { "Alice" },
                            typingSummary = null,
                            playingMessageHash = null,
                            isRecordingVoice = false,
                            imageLoader = { path ->
                                imageLoaderCalls.add(path)
                                null
                            },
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
            assertTrue(
                "Skia imageLoader must never be called for VIDEO attachment paths: $imageLoaderCalls",
                imageLoaderCalls.none { it == "vault_vid_1.bin" },
            )
        }
    }
}
