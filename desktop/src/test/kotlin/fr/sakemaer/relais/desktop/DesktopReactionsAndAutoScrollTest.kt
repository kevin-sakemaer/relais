package fr.sakemaer.relais.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.Density
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.core.SharedReaction
import fr.sakemaer.relais.shared.core.SharedTypingActivity
import fr.sakemaer.relais.shared.core.SharedTypingSummary
import fr.sakemaer.relais.shared.ui.components.SharedMessageReactionPills
import fr.sakemaer.relais.shared.ui.screens.SharedConversationPane
import fr.sakemaer.relais.shared.ui.theme.RelaisSharedTheme
import fr.sakemaer.relais.shared.ui.theme.SharedThemeMode
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class DesktopReactionsAndAutoScrollTest {

    @Test
    fun reactionPillsOverlapBubbleBottomWithout48dpMinimumInteractiveExpansion() {
        val peerDest = "11".repeat(16)
        val myDest = "22".repeat(16)
        DesktopComposeUiTest(width = 600, height = 400, density = Density(2f)).runTest {
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.DARK, languageTag = "en") {
                    Surface {
                        Column {
                            Surface {
                                androidx.compose.material3.Text("Reference bubble body")
                            }
                            SharedMessageReactionPills(
                                reactions = listOf(SharedReaction(myDest, "👍", 1_000L)),
                                isOutgoing = false,
                                myDestHash = myDest,
                                onReact = {},
                            )
                        }
                    }
                }
            }
            waitForIdle()
            val bubbleBounds = onNodeWithText("Reference bubble body").fetchSemanticsNode().boundsInRoot
            val pillBounds = onNodeWithText("👍").fetchSemanticsNode().boundsInRoot
            assertTrue(
                "Reaction pill top (${pillBounds.top}) must overlap bubble bottom (${bubbleBounds.bottom}), not detach below",
                pillBounds.top < bubbleBounds.bottom,
            )
            assertTrue(
                "Reaction pill height (${pillBounds.height}px) must stay compact (< 72px at 2x density, not 96px 48dp)",
                pillBounds.height < 72f,
            )
        }
    }

    @Test
    fun typingIndicatorScrollsIntoViewWhenPinnedAndUserScrollIsPreservedWhenScrolledUp() {
        val peerDest = "11".repeat(16)
        val myDest = "22".repeat(16)
        val initialMessages = (1..25).map { idx ->
            SharedMessage(
                messageHash = "msg_$idx",
                conversationId = peerDest,
                isGroup = false,
                senderDestHash = if (idx % 2 == 0) myDest else peerDest,
                outgoing = idx % 2 == 0,
                body = "History message number $idx with enough text to occupy vertical space",
                kind = SharedMessageKind.TEXT,
                deliveryState = SharedDeliveryState.DELIVERED,
                timestampMs = 1_734_100_000_000L + idx * 1_000L,
            )
        }
        var msgsState by mutableStateOf(initialMessages)
        var typingState by mutableStateOf<SharedTypingSummary?>(null)

        DesktopComposeUiTest(width = 720, height = 560, density = Density(1f)).runTest {
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.DARK, languageTag = "en") {
                    Box(modifier = Modifier.fillMaxSize()) {
                        SharedConversationPane(
                            conversationId = peerDest,
                            title = "Alice",
                            isGroup = false,
                            isSelfNote = false,
                            routeSummary = "Local · 1 hop",
                            isSharingLiveLocation = false,
                            messages = msgsState,
                            myDestHash = myDest,
                            senderNameResolver = { "Alice" },
                            typingSummary = typingState,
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
                        )
                    }
                }
            }
            waitForIdle()

            // 1. While pinned at bottom, appearing typing indicator must scroll into view visibly.
            typingState = SharedTypingSummary(SharedTypingActivity.TEXT, listOf("Alice"))
            mainClock.advanceTimeBy(450L)
            waitForIdle()
            val typingNode = onNodeWithContentDescription("typing…").fetchSemanticsNode()
            assertTrue(
                "Typing indicator must be visible inside viewport when pinned to bottom (bottom=${typingNode.boundsInRoot.bottom})",
                typingNode.boundsInRoot.bottom <= 560f && typingNode.boundsInRoot.top >= 0f,
            )

            typingState = null
            mainClock.advanceTimeBy(150L)
            waitForIdle()

            // 2. User scrolls up away from bottom; new incoming messages & typing must NOT reset scroll!
            onNode(hasScrollToIndexAction()).performScrollToIndex(15)
            mainClock.advanceTimeBy(150L)
            waitForIdle()
            val historyBoundsBefore = onNodeWithText("History message number 10 with enough text to occupy vertical space")
                .fetchSemanticsNode().boundsInRoot

            typingState = SharedTypingSummary(SharedTypingActivity.TEXT, listOf("Alice"))
            mainClock.advanceTimeBy(250L)
            waitForIdle()
            msgsState = initialMessages + SharedMessage(
                messageHash = "msg_26",
                conversationId = peerDest,
                isGroup = false,
                senderDestHash = peerDest,
                outgoing = false,
                body = "Brand new message 26",
                kind = SharedMessageKind.TEXT,
                deliveryState = SharedDeliveryState.DELIVERED,
                timestampMs = 1_734_100_050_000L,
            )
            mainClock.advanceTimeBy(450L)
            waitForIdle()

            val historyBoundsAfter = onNodeWithText("History message number 10 with enough text to occupy vertical space")
                .fetchSemanticsNode().boundsInRoot
            assertTrue(
                "User scroll position must remain preserved (beforeTop=${historyBoundsBefore.top}, afterTop=${historyBoundsAfter.top})",
                kotlin.math.abs(historyBoundsBefore.top - historyBoundsAfter.top) < 120f,
            )
            onNodeWithContentDescription("Message options").assertDoesNotExist()
        }
    }
}
