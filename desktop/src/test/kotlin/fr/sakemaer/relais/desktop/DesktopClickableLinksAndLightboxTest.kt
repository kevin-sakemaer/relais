package fr.sakemaer.relais.desktop

import androidx.compose.material3.Surface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.desktop.platform.DesktopPlatformActions
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.ui.screens.SharedConversationPane
import fr.sakemaer.relais.shared.ui.screens.SharedImageLightboxDialog
import fr.sakemaer.relais.shared.ui.theme.RelaisSharedTheme
import fr.sakemaer.relais.shared.ui.theme.SharedThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

@OptIn(ExperimentalTestApi::class)
class DesktopClickableLinksAndLightboxTest {

    @Test
    fun clickableLinksOpenNormalizedUrlsAndRightClickStillOpensMenu() {
        val openedUrls = ArrayList<String>()
        val msg = SharedMessage(
            messageHash = "aa".repeat(32),
            conversationId = "bb".repeat(16),
            isGroup = false,
            senderDestHash = "bb".repeat(16),
            outgoing = false,
            body = "Read https://reticulum.network/docs or www.example.org today.",
            kind = SharedMessageKind.TEXT,
            deliveryState = SharedDeliveryState.DELIVERED,
            timestampMs = 1_700_000_000_000L,
        )
        DesktopComposeUiTest(width = 900, height = 600, density = Density(1f)).runTest {
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.DARK, languageTag = "en") {
                    Surface {
                        SharedConversationPane(
                            conversationId = msg.conversationId,
                            title = "Alice",
                            isGroup = false,
                            isSelfNote = false,
                            routeSummary = null,
                            isSharingLiveLocation = false,
                            messages = listOf(msg),
                            myDestHash = "cc".repeat(16),
                            senderNameResolver = { "Alice" },
                            typingSummary = null,
                            playingMessageHash = null,
                            isRecordingVoice = false,
                            imageLoader = { null },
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
                            onOpenUrl = { openedUrls += it },
                        )
                    }
                }
            }
            waitForIdle()
            val node = onNodeWithText(msg.body)
            val semNode = node.fetchSemanticsNode()
            val layoutResults = ArrayList<TextLayoutResult>()
            semNode.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layoutResults)
            val linkCenter = layoutResults.first().getBoundingBox(12).center
            // Tap on "https://reticulum.network/docs" using exact layout coordinates
            node.performMouseInput {
                click(linkCenter)
            }
            waitForIdle()
            assertEquals(listOf("https://reticulum.network/docs"), openedUrls)

            // Right-click over the same message still opens the context menu
            val size = semNode.size
            node.performMouseInput {
                click(Offset(size.width * 0.5f, size.height * 0.5f), MouseButton.Secondary)
            }
            waitForIdle()
            onNodeWithText("Copy").assertExists()
        }
    }

    @Test
    fun openUrlRejectsUnsafeAndInvalidSchemes() {
        val dir = Files.createTempDirectory("relais_url_test_").toFile()
        try {
            val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = dir.path, osName = "Linux")
            val platform = DesktopPlatformActions(dirs, notificationsEnabled = false)
            assertFalse(platform.openUrl(""))
            assertFalse(platform.openUrl("javascript:alert(1)"))
            assertFalse(platform.openUrl("file:///etc/passwd"))
            assertFalse(platform.openUrl("ftp://example.org/file"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun sharedImageLightboxFillsEntireDesktopWindow() {
        val msg = SharedMessage(
            messageHash = "dd".repeat(32),
            conversationId = "ee".repeat(16),
            isGroup = false,
            senderDestHash = "ee".repeat(16),
            outgoing = false,
            body = "",
            kind = SharedMessageKind.IMAGE,
            deliveryState = SharedDeliveryState.DELIVERED,
            attachmentPath = "fake.jpg",
            attachmentName = "photo.jpg",
            timestampMs = 1_700_000_000_000L,
        )
        DesktopComposeUiTest(width = 1280, height = 800, density = Density(1f)).runTest {
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.DARK, languageTag = "en") {
                    SharedImageLightboxDialog(
                        message = msg,
                        imageLoader = { ImageBitmap(800, 600) },
                        onSave = {},
                        onDismiss = {},
                    )
                }
            }
            waitForIdle()
            val boxBounds = onNodeWithTag("shared_image_lightbox").fetchSemanticsNode().boundsInRoot
            assertTrue("Expected full width >= 1270, got ${boxBounds.width}", boxBounds.width >= 1270f)
            assertTrue("Expected full height >= 790, got ${boxBounds.height}", boxBounds.height >= 790f)
        }
    }
}
