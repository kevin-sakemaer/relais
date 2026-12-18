package fr.sakemaer.relais.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import fr.sakemaer.relais.features.calls.domain.CallHistoryRecordPolicy
import fr.sakemaer.relais.features.messaging.domain.ConversationActiveCallKind
import fr.sakemaer.relais.features.messaging.domain.ConversationCallEvent
import fr.sakemaer.relais.shared.core.SharedConnectivityBadge
import fr.sakemaer.relais.shared.core.SharedConstants
import fr.sakemaer.relais.shared.core.SharedConversationItem
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.ui.screens.SharedChatsListPane
import fr.sakemaer.relais.shared.ui.screens.SharedConversationPane
import fr.sakemaer.relais.shared.ui.theme.RelaisSharedTheme
import fr.sakemaer.relais.shared.ui.theme.SharedThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class DesktopConversationListStatusAndSearchTest {

    @Test
    fun chatListShowsStatusTickBelowTimeOnlyForOutgoingNonSelfAndShowsActiveCallIcons() {
        val now = 1_734_100_000_000L
        val sentMsg = SharedMessage("s1", "aa11", false, "me", true, "Sent msg", SharedMessageKind.TEXT, SharedDeliveryState.SENT, timestampMs = now)
        val deliveredMsg = SharedMessage("d1", "bb22", false, "me", true, "Delivered msg", SharedMessageKind.TEXT, SharedDeliveryState.DELIVERED, timestampMs = now - 60_000L)
        val readMsg = SharedMessage("r1", "cc33", false, "me", true, "Read msg", SharedMessageKind.TEXT, SharedDeliveryState.DELIVERED, timestampMs = now - 120_000L, peerReadAtMs = now - 100_000L)
        val incomingMsg = SharedMessage("i1", "dd44", false, "dd44", false, "Incoming msg", SharedMessageKind.TEXT, SharedDeliveryState.DELIVERED, timestampMs = now - 180_000L)
        val selfMsg = SharedMessage("n1", SharedConstants.SELF_NOTE_ID, false, "me", true, "Private note", SharedMessageKind.TEXT, SharedDeliveryState.DELIVERED, timestampMs = now - 240_000L, peerReadAtMs = now - 240_000L)
        val unreadOutMsg = SharedMessage("u1", "ee55", false, "me", true, "Unread conv", SharedMessageKind.TEXT, SharedDeliveryState.SENT, timestampMs = now - 300_000L)

        val items = listOf(
            SharedConversationItem("aa11", "Alice", false, sentMsg, unreadCount = 0, sortTimestampMs = sentMsg.timestampMs, activeCallKind = ConversationActiveCallKind.VOICE),
            SharedConversationItem("bb22", "Bob", false, deliveredMsg, unreadCount = 0, sortTimestampMs = deliveredMsg.timestampMs, activeCallKind = ConversationActiveCallKind.VIDEO),
            SharedConversationItem("cc33", "Charlie", false, readMsg, unreadCount = 0, sortTimestampMs = readMsg.timestampMs),
            SharedConversationItem("dd44", "Diana", false, incomingMsg, unreadCount = 0, sortTimestampMs = incomingMsg.timestampMs),
            SharedConversationItem(SharedConstants.SELF_NOTE_ID, "Note to Self", false, selfMsg, unreadCount = 0, sortTimestampMs = selfMsg.timestampMs, isSelfNote = true),
            SharedConversationItem("ee55", "Eve", false, unreadOutMsg, unreadCount = 2, sortTimestampMs = unreadOutMsg.timestampMs),
        )

        DesktopComposeUiTest(width = 720, height = 1000, density = Density(2f)).runTest {
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.LIGHT, languageTag = "en") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        SharedChatsListPane(
                            items = items,
                            connectivityBadge = SharedConnectivityBadge.CONNECTED,
                            pendingRequestsCount = 0,
                            pendingGroupInvites = emptyList(),
                            archivedCount = 0,
                            archivedUnreadCount = 0,
                            selectedConversationId = null,
                            onOpenSearch = {},
                            onNewChat = {},
                            onOpenConversation = { _, _ -> },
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

            // Exactly 1 Sent, 1 Delivered, and 1 Read tick (not Note to Self, not incoming Diana, not unread Eve)
            assertEquals(1, onAllNodesWithContentDescription("Sent").fetchSemanticsNodes().size)
            assertEquals(1, onAllNodesWithContentDescription("Delivered").fetchSemanticsNodes().size)
            assertEquals(1, onAllNodesWithContentDescription("Read").fetchSemanticsNodes().size)

            // Tick sits to the right of the preview text, directly below the timestamp
            val sentPreviewBounds = onNodeWithText("Sent msg", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val sentTickBounds = onNodeWithContentDescription("Sent", useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue("Expected status tick to the right of preview text ($sentTickBounds vs $sentPreviewBounds)", sentTickBounds.left > sentPreviewBounds.right)
            val aliceRowBounds = onNodeWithText("Alice", useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue("Expected status tick below contact title line ($sentTickBounds vs $aliceRowBounds)", sentTickBounds.top >= aliceRowBounds.bottom)

            // Active voice and video call indicators shown on Alice and Bob only
            assertEquals(1, onAllNodesWithContentDescription("Ongoing call").fetchSemanticsNodes().size)
            assertEquals(1, onAllNodesWithContentDescription("Video call in progress").fetchSemanticsNodes().size)
        }
    }

    @Test
    fun conversationTopBarReplacesInfoWithSearchFiltersWithoutCallsOrMenusAndJumpsToMessage() {
        val peerDest = "33".repeat(16)
        val now = 1_734_100_000_000L
        var openInfoCount = 0
        val thread = buildList {
            add(
                SharedMessage(
                    messageHash = "m_old_hit",
                    conversationId = peerDest,
                    isGroup = false,
                    senderDestHash = peerDest,
                    outgoing = false,
                    body = "Meet at the café near the ridge",
                    kind = SharedMessageKind.TEXT,
                    deliveryState = SharedDeliveryState.DELIVERED,
                    timestampMs = now - 100_000L,
                ),
            )
            for (i in 1..20) {
                add(
                    SharedMessage(
                        messageHash = "m_fill_$i",
                        conversationId = peerDest,
                        isGroup = false,
                        senderDestHash = peerDest,
                        outgoing = false,
                        body = "Regular update number $i",
                        kind = SharedMessageKind.TEXT,
                        deliveryState = SharedDeliveryState.DELIVERED,
                        timestampMs = now - (100_000L - i * 2_000L),
                    ),
                )
            }
        }
        val calls = listOf(
            ConversationCallEvent(1L, CallHistoryRecordPolicy.DIR_INCOMING, now - 5_000L, 45, hasVideo = true),
        )

        DesktopComposeUiTest(width = 860, height = 760, density = Density(2f)).runTest {
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.DARK, languageTag = "en") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        SharedConversationPane(
                            conversationId = peerDest,
                            title = "Alice",
                            isGroup = false,
                            isSelfNote = false,
                            routeSummary = "Local · 1 hop",
                            isSharingLiveLocation = false,
                            messages = thread,
                            callEvents = calls,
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
                            onReact = { _, _ -> },
                            onCopyText = {},
                            onDeleteMessage = {},
                        )
                    }
                }
            }
            waitForIdle()

            // Redundant Info icon is gone, Search icon is present, header click still opens info
            onNodeWithContentDescription("Info").assertDoesNotExist()
            onNodeWithContentDescription("Search").assertExists()
            onNodeWithText("Local · 1 hop").performClick()
            assertEquals(1, openInfoCount)

            // Old message is off-screen initially, call event is visible in normal mode
            onNodeWithText("Meet at the café near the ridge").assertDoesNotExist()
            onNodeWithText("Incoming video call").assertExists()

            // Enter search mode: empty query shows all messages WITHOUT call events and WITHOUT menus
            onNodeWithContentDescription("Search").performClick()
            waitForIdle()
            onNodeWithText("Incoming video call").assertDoesNotExist()
            onNodeWithText("Regular update number 20").performMouseInput {
                enter(center)
                moveTo(center)
            }
            waitForIdle()
            onNodeWithContentDescription("Message options").assertDoesNotExist()
            onNodeWithText("Regular update number 20").performMouseInput {
                click(center, MouseButton.Secondary)
            }
            waitForIdle()
            onNodeWithText("Delete").assertDoesNotExist()

            // Filter accent- and case-insensitively with multiple tokens
            val searchInput = onNode(hasSetTextAction())
            searchInput.performTextInput("cafe ridge")
            waitForIdle()
            onNodeWithText("Regular update number 20").assertDoesNotExist()
            onNodeWithText("Meet at the café near the ridge").assertExists()

            // Non-matching query displays empty state
            searchInput.performTextClearance()
            searchInput.performTextInput("nonexistentword")
            waitForIdle()
            onNodeWithText("No matching messages.").assertExists()

            // Re-filter and tap matching result -> exits search and jumps straight to that message in the full thread
            searchInput.performTextClearance()
            searchInput.performTextInput("cafe")
            waitForIdle()
            onNodeWithText("Meet at the café near the ridge").performClick()
            waitForIdle()
            onNodeWithContentDescription("Search").assertExists()
            onNodeWithText("Meet at the café near the ridge").assertExists()
        }
    }
}
