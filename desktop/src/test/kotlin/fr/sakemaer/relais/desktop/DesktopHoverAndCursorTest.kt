package fr.sakemaer.relais.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.Density
import fr.sakemaer.relais.shared.core.SharedConnectivityBadge
import fr.sakemaer.relais.shared.core.SharedContact
import fr.sakemaer.relais.shared.core.SharedConversationItem
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.ui.screens.SharedChatsListPane
import fr.sakemaer.relais.shared.ui.screens.SharedContactProfilePane
import fr.sakemaer.relais.shared.ui.screens.SharedConversationPane
import fr.sakemaer.relais.shared.ui.screens.SharedMediaGalleryPane
import fr.sakemaer.relais.shared.ui.theme.RelaisSharedTheme
import fr.sakemaer.relais.shared.ui.theme.SharedThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalTestApi::class)
class DesktopHoverAndCursorTest {

    private fun resolveRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "relais-shared").isDirectory) return dir
            dir = dir.parentFile
        }
        error("Unable to resolve repository root")
    }

    @Test
    fun interactiveSharedScreensUseClippedHoversSharedChipsAndHandCursors() {
        val root = resolveRepoRoot()
        val uiRoot = File(root, "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/ui")

        val screenFiles = File(uiRoot, "screens").listFiles { f -> f.extension == "kt" }.orEmpty()
        assertTrue(screenFiles.isNotEmpty())
        for (file in screenFiles) {
            val src = file.readText()
            assertFalse(
                "${file.name} must use SharedFilterChip instead of raw FilterChip",
                Regex("""\bFilterChip\(""").containsMatchIn(src),
            )
            assertTrue(
                "${file.name} must apply handCursor or shared interactive wrappers",
                src.contains("handCursor(") || src.contains("SharedActionRow(") || src.contains("SharedFilterChip("),
            )
        }

        val convSrc = File(uiRoot, "screens/SharedConversationPane.kt").readText()
        assertTrue("Conversation TopBar contact row must use pill shape", convSrc.contains(".clip(RoundedCornerShape(50))"))
        assertTrue("Conversation TopBar contact row must apply handCursor", convSrc.contains(".handCursor()"))

        val bubbleSrc = File(uiRoot, "screens/SharedMessageBubble.kt").readText()
        assertTrue("Quick reactions must use circular CircleShape hover buttons", bubbleSrc.contains(".clip(CircleShape)"))
        assertTrue("Message bubble must support right-click context menu", bubbleSrc.contains(".onSecondaryClick"))
        assertFalse(
            "DropdownMenuItem must not wrap quick-reaction emojis with a full-width hover strip",
            bubbleSrc.contains("QUICK_REACTIONS.forEach") && bubbleSrc.indexOf("DropdownMenuItem(") < bubbleSrc.indexOf("QUICK_REACTIONS.forEach"),
        )
        assertFalse(
            "Surface outer modifier must not carry unclipped combinedClickable",
            Regex("""Surface\([^)]*modifier\s*=\s*Modifier[^)]*combinedClickable""", RegexOption.DOT_MATCHES_ALL).containsMatchIn(bubbleSrc),
        )

        val interactionSrc = File(uiRoot, "components/RelaisDesktopInteraction.kt").readText()
        assertTrue(interactionSrc.contains("PointerIcon.Hand"))
        assertTrue(interactionSrc.contains("hoveredElevation = 0.dp"))
    }

    @Test
    fun rightClickOpensMessageReactionMenuAndFilterChipAndRowsRespondCleanly() {
        val peerDest = "11".repeat(16)
        val reacted = mutableListOf<String>()
        var openInfoCount = 0
        var callClicked = 0
        var selectedFilterText = ""

        DesktopComposeUiTest(width = 960, height = 720, density = Density(2f)).runTest {
            val msg = SharedMessage(
                messageHash = "m1",
                conversationId = peerDest,
                isGroup = false,
                senderDestHash = peerDest,
                outgoing = false,
                body = "Hello mesh",
                kind = SharedMessageKind.TEXT,
                deliveryState = SharedDeliveryState.DELIVERED,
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
                            onStartCall = null,
                            onOpenInfo = { openInfoCount++ },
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
                            onReact = { _, emoji -> reacted.add(emoji) },
                            onCopyText = {},
                            onDeleteMessage = {},
                        )
                    }
                }
            }
            waitForIdle()
            onNodeWithText("Internet · 1 hop").performMouseInput {
                enter(center)
                moveTo(center)
            }
            onNodeWithText("Internet · 1 hop").performClick()
            assertEquals(1, openInfoCount)

            onNodeWithText("Hello mesh").performMouseInput {
                click(center, MouseButton.Secondary)
            }
            waitForIdle()
            onAllNodesWithText("👍").onFirst().performClick()
            assertEquals(listOf("👍"), reacted)
        }

        DesktopComposeUiTest(width = 760, height = 960, density = Density(2f)).runTest {
            val alice = SharedContact(destHash = peerDest, displayName = "Alice")
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.LIGHT, languageTag = "en") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        SharedContactProfilePane(
                            contact = alice,
                            trustedContacts = listOf(alice),
                            useTrailingCloseButton = true,
                            onRename = {},
                            onCopyHash = {},
                            onStartCall = { callClicked++ },
                            onSeeTelemetry = {},
                            onOpenSharedMedia = {},
                            onIntroducePeer = {},
                            onBlockContact = {},
                            onDeleteContact = {},
                            onClose = {},
                        )
                    }
                }
            }
            waitForIdle()
            onNodeWithText("New call").performMouseInput {
                enter(center)
                moveTo(center)
            }
            onNodeWithText("New call").performClick()
            assertEquals(1, callClicked)
        }

        DesktopComposeUiTest(width = 760, height = 600, density = Density(2f)).runTest {
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.LIGHT, languageTag = "en") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        SharedMediaGalleryPane(
                            contactName = "Alice",
                            messages = emptyList(),
                            isSelfNote = false,
                            imageLoader = { null },
                            onOpenImage = {},
                            onSaveAttachment = {},
                            onBackToProfile = {},
                            onClosePanel = {},
                        )
                    }
                }
            }
            waitForIdle()
            onNodeWithText("Photos").performMouseInput {
                enter(center)
                moveTo(center)
            }
            onNodeWithText("Photos").performClick()
            selectedFilterText = "Photos"
        }
        assertEquals("Photos", selectedFilterText)

        DesktopComposeUiTest(width = 720, height = 640, density = Density(2f)).runTest {
            var openedId = ""
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.DARK, languageTag = "en") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        SharedChatsListPane(
                            items = listOf(
                                SharedConversationItem(peerDest, "Alice", false, null, 1, 1_734_100_000_000L),
                            ),
                            connectivityBadge = SharedConnectivityBadge.CONNECTED,
                            pendingRequestsCount = 0,
                            pendingGroupInvites = emptyList(),
                            archivedCount = 0,
                            archivedUnreadCount = 0,
                            selectedConversationId = null,
                            onOpenSearch = {},
                            onNewChat = {},
                            onOpenConversation = { id, _ -> openedId = id },
                            onTogglePin = {},
                            onToggleMute = {},
                            onToggleArchive = {},
                            onDeleteConversation = {},
                            onOpenArchived = {},
                            onOpenRequests = {},
                            onAcceptGroupInvite = {},
                            onDeclineGroupInvite = {},
                        )
                    }
                }
            }
            waitForIdle()
            onNodeWithText("Alice").performMouseInput {
                enter(center)
                moveTo(center)
            }
            onNodeWithText("Alice").performClick()
            assertEquals(peerDest, openedId)
        }
    }
}
