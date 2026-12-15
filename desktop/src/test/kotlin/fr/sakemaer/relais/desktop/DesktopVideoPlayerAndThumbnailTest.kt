package fr.sakemaer.relais.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import fr.sakemaer.relais.desktop.platform.DesktopVideoMetadataParser
import fr.sakemaer.relais.desktop.platform.DesktopVideoPlayerEngine
import fr.sakemaer.relais.desktop.platform.PamFrameReader
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.ui.screens.SharedConversationPane
import fr.sakemaer.relais.shared.ui.screens.SharedVideoPlayerDialog
import fr.sakemaer.relais.shared.ui.theme.RelaisSharedTheme
import fr.sakemaer.relais.shared.ui.theme.SharedThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalTestApi::class)
class DesktopVideoPlayerAndThumbnailTest {

    @Test
    fun videoMessageThumbnailsHaveNoDownloadButtonAndClickingOpensPlayer() {
        val peerDest = "11".repeat(16)
        val myDest = "22".repeat(16)
        val thumbVideo = SharedMessage(
            messageHash = "vid_thumb",
            conversationId = peerDest,
            isGroup = false,
            senderDestHash = peerDest,
            outgoing = false,
            body = "",
            kind = SharedMessageKind.VIDEO,
            deliveryState = SharedDeliveryState.DELIVERED,
            attachmentPath = "thumb.mp4",
            attachmentMime = "video/mp4",
            attachmentName = "clip_with_thumb.mp4",
            attachmentSizeBytes = 120_000L,
            mediaDurationMs = 9_000L,
            timestampMs = 1_734_100_000_000L,
        )
        val fallbackVideo = thumbVideo.copy(
            messageHash = "vid_nothumb",
            attachmentPath = "nothumb.mp4",
            attachmentName = "clip_fallback.mp4",
            timestampMs = 1_734_100_005_000L,
        )
        val fileMsg = SharedMessage(
            messageHash = "file_1",
            conversationId = peerDest,
            isGroup = false,
            senderDestHash = peerDest,
            outgoing = false,
            body = "",
            kind = SharedMessageKind.FILE,
            deliveryState = SharedDeliveryState.DELIVERED,
            attachmentPath = "doc.pdf",
            attachmentMime = "application/pdf",
            attachmentName = "notes.pdf",
            attachmentSizeBytes = 25_000L,
            timestampMs = 1_734_100_010_000L,
        )

        val opened = mutableListOf<String>()
        DesktopComposeUiTest(width = 860, height = 720, density = Density(1f)).runTest {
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
                            messages = listOf(thumbVideo, fallbackVideo, fileMsg),
                            myDestHash = myDest,
                            senderNameResolver = { "Alice" },
                            typingSummary = null,
                            playingMessageHash = null,
                            isRecordingVoice = false,
                            imageLoader = { null },
                            videoThumbLoader = { path -> if (path == "thumb.mp4") ImageBitmap(320, 180) else null },
                            onStartCall = null,
                            onOpenInfo = {},
                            onSendText = { _, _ -> },
                            onTypingChanged = {},
                            onAttachFile = {},
                            onToggleVoiceRecord = {},
                            onToggleVoicePlay = {},
                            onOpenImage = {},
                            onOpenAttachment = { opened += it.messageHash },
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
            // Only the FILE message should render an inline Download button — zero on VIDEO thumbnails/rows!
            assertEquals(1, onAllNodesWithContentDescription("Download").fetchSemanticsNodes().size)
            onNodeWithContentDescription("clip_with_thumb.mp4").performClick()
            onNodeWithText("clip_fallback.mp4").performClick()
            waitForIdle()
            assertEquals(listOf("vid_thumb", "vid_nothumb"), opened)
        }
    }

    @Test
    fun sharedVideoPlayerDialogFillsDesktopWindowAndWiresControls() {
        var saveCount = 0
        var extCount = 0
        var toggleCount = 0
        var muteCount = 0
        var dismissCount = 0
        DesktopComposeUiTest(width = 1280, height = 800, density = Density(1f)).runTest {
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.DARK, languageTag = "en") {
                    SharedVideoPlayerDialog(
                        fileName = "holiday.mp4",
                        frame = ImageBitmap(640, 360),
                        posterFrame = null,
                        isLoading = false,
                        isPlaying = true,
                        isEnded = false,
                        isMuted = false,
                        positionMs = 2_000L,
                        durationMs = 10_000L,
                        errorMessage = null,
                        onTogglePlayPause = { toggleCount++ },
                        onSeekTo = {},
                        onToggleMute = { muteCount++ },
                        onSave = { saveCount++ },
                        onOpenExternal = { extCount++ },
                        onDismiss = { dismissCount++ },
                    )
                }
            }
            waitForIdle()
            val bounds = onNodeWithTag("shared_video_player").fetchSemanticsNode().boundsInRoot
            assertTrue("Expected full width >= 1270, got ${bounds.width}", bounds.width >= 1270f)
            assertTrue("Expected full height >= 790, got ${bounds.height}", bounds.height >= 790f)

            onNodeWithContentDescription("Download").performClick()
            onNodeWithContentDescription("Open in external app").performClick()
            onNodeWithContentDescription("Pause").performClick()
            onNodeWithContentDescription("Mute").performClick()
            onNodeWithContentDescription("Close").performClick()
            waitForIdle()
            assertEquals(1, saveCount)
            assertEquals(1, extCount)
            assertEquals(1, toggleCount)
            assertEquals(1, muteCount)
            assertEquals(1, dismissCount)
        }
    }

    @Test
    fun metadataParserAndPamFrameReaderDecodeAndRejectMalformedStreams() {
        val probe = """
            codec_type=video
            r_frame_rate=60000/1001
            avg_frame_rate=60000/1001
            codec_type=audio
            duration=14.520000
        """.trimIndent()
        val meta = DesktopVideoMetadataParser.parseFfprobeOutput(probe, fallbackDurationMs = 1_000L)
        assertEquals(14_520L, meta.durationMs)
        assertTrue(meta.hasAudio)
        assertEquals(30.0, meta.fps, 0.01)

        val header1 = "P7\nWIDTH 2\nHEIGHT 1\nDEPTH 4\nMAXVAL 255\nTUPLTYPE RGB_ALPHA\nENDHDR\n".toByteArray(Charsets.US_ASCII)
        val pixels1 = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val header2 = "P7\nWIDTH 1\nHEIGHT 1\nDEPTH 4\nMAXVAL 255\nTUPLTYPE RGB_ALPHA\nENDHDR\n".toByteArray(Charsets.US_ASCII)
        val pixels2 = byteArrayOf(9, 10, 11, 12)
        val input = ByteArrayInputStream(header1 + pixels1 + header2 + pixels2)

        val f1 = PamFrameReader.readNextFrame(input)
        val f2 = PamFrameReader.readNextFrame(input)
        val eof = PamFrameReader.readNextFrame(input)
        assertNotNull(f1)
        assertEquals(2, f1!!.width)
        assertEquals(1, f1.height)
        assertEquals(8, f1.rgbaBytes.size)
        assertNotNull(f2)
        assertEquals(1, f2!!.width)
        assertEquals(4, f2.rgbaBytes.size)
        assertNull(eof)
        assertNull(PamFrameReader.readNextFrame(ByteArrayInputStream("BAD\nENDHDR\n".toByteArray())))
    }

    @Test
    fun desktopVideoPlayerEngineDecodesPlaySeekAndClosesCleanly() {
        val ffmpegAvailable = runCatching {
            val p = ProcessBuilder("ffmpeg", "-version").redirectError(ProcessBuilder.Redirect.DISCARD).start()
            p.waitFor(2, TimeUnit.SECONDS) && p.exitValue() == 0
        }.getOrDefault(false)
        if (!ffmpegAvailable) return

        val dir = Files.createTempDirectory("relais_vid_engine_test_").toFile()
        val mp4 = File(dir, "sample.mp4")
        try {
            val gen = ProcessBuilder(
                "ffmpeg", "-y", "-v", "error",
                "-f", "lavfi", "-i", "testsrc=duration=0.6:size=160x120:rate=24",
                "-f", "lavfi", "-i", "sine=frequency=440:duration=0.6",
                "-c:v", "mpeg4", "-c:a", "aac", "-shortest",
                mp4.absolutePath,
            ).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            assertTrue(gen.waitFor(10, TimeUnit.SECONDS))
            if (gen.exitValue() != 0 || !mp4.isFile || mp4.length() == 0L) return

            val engine = DesktopVideoPlayerEngine(mp4, fallbackDurationMs = 600L)
            try {
                engine.start()
                val deadline = System.currentTimeMillis() + 5_000L
                while (System.currentTimeMillis() < deadline && engine.state.value.frame == null && engine.state.value.errorMessage == null) {
                    Thread.sleep(30L)
                }
                assertNull("Unexpected video playback error: ${engine.state.value.errorMessage}", engine.state.value.errorMessage)
                assertNotNull("Expected decoded first Video frame", engine.state.value.frame)
                engine.toggleMute()
                assertTrue(engine.state.value.isMuted)
                engine.togglePlayPause()
                engine.seekTo(200L)
                Thread.sleep(100L)
            } finally {
                engine.close()
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
