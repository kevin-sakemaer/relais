package fr.sakemaer.relais.features.domain

import fr.sakemaer.relais.features.messaging.domain.ConversationAutoScrollPolicy
import fr.sakemaer.relais.features.messaging.domain.ConversationScrollDecision
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConversationAutoScrollPolicyTest {

    @Test
    fun pinnedToBottomRequiresZeroIndexAndZeroOffset() {
        assertTrue(ConversationAutoScrollPolicy.isPinnedToBottom(0, 0))
        assertFalse(ConversationAutoScrollPolicy.isPinnedToBottom(0, 1))
        assertFalse(ConversationAutoScrollPolicy.isPinnedToBottom(1, 0))
        assertFalse(ConversationAutoScrollPolicy.isPinnedToBottom(2, 40))
    }

    @Test
    fun decideAutoScrollPreservesUserScrollAndScrollsOnNewMessagesOrTypingWhenPinned() {
        assertEquals(
            ConversationScrollDecision.KEEP_POSITION,
            ConversationAutoScrollPolicy.decideAutoScroll(
                previousNewestHash = "m1",
                currentNewestHash = "m2",
                currentNewestIsOutgoing = true,
                currentNewestWasAlreadySeen = false,
                hadTypingIndicator = false,
                hasTypingIndicator = true,
                wasPinnedToBottom = true,
                isUserScrolling = true,
            ),
        )
        assertEquals(
            ConversationScrollDecision.KEEP_POSITION,
            ConversationAutoScrollPolicy.decideAutoScroll(
                previousNewestHash = null,
                currentNewestHash = "m1",
                currentNewestIsOutgoing = false,
                currentNewestWasAlreadySeen = false,
                hadTypingIndicator = false,
                hasTypingIndicator = false,
                wasPinnedToBottom = true,
                isUserScrolling = false,
            ),
        )
        assertEquals(
            ConversationScrollDecision.KEEP_POSITION,
            ConversationAutoScrollPolicy.decideAutoScroll(
                previousNewestHash = "m1",
                currentNewestHash = null,
                currentNewestIsOutgoing = false,
                currentNewestWasAlreadySeen = false,
                hadTypingIndicator = false,
                hasTypingIndicator = false,
                wasPinnedToBottom = true,
                isUserScrolling = false,
            ),
        )
        assertEquals(
            ConversationScrollDecision.KEEP_POSITION,
            ConversationAutoScrollPolicy.decideAutoScroll(
                previousNewestHash = "m2",
                currentNewestHash = "m1",
                currentNewestIsOutgoing = false,
                currentNewestWasAlreadySeen = true,
                hadTypingIndicator = false,
                hasTypingIndicator = false,
                wasPinnedToBottom = true,
                isUserScrolling = false,
            ),
        )
        assertEquals(
            ConversationScrollDecision.KEEP_POSITION,
            ConversationAutoScrollPolicy.decideAutoScroll(
                previousNewestHash = "m1",
                currentNewestHash = "m2",
                currentNewestIsOutgoing = false,
                currentNewestWasAlreadySeen = false,
                hadTypingIndicator = false,
                hasTypingIndicator = false,
                wasPinnedToBottom = false,
                isUserScrolling = false,
            ),
        )
        assertEquals(
            ConversationScrollDecision.SCROLL_TO_BOTTOM,
            ConversationAutoScrollPolicy.decideAutoScroll(
                previousNewestHash = "m1",
                currentNewestHash = "m2",
                currentNewestIsOutgoing = true,
                currentNewestWasAlreadySeen = false,
                hadTypingIndicator = false,
                hasTypingIndicator = false,
                wasPinnedToBottom = false,
                isUserScrolling = false,
            ),
        )
        assertEquals(
            ConversationScrollDecision.SCROLL_TO_BOTTOM,
            ConversationAutoScrollPolicy.decideAutoScroll(
                previousNewestHash = "m1",
                currentNewestHash = "m2",
                currentNewestIsOutgoing = false,
                currentNewestWasAlreadySeen = false,
                hadTypingIndicator = false,
                hasTypingIndicator = false,
                wasPinnedToBottom = true,
                isUserScrolling = false,
            ),
        )
        assertEquals(
            ConversationScrollDecision.SCROLL_TO_BOTTOM,
            ConversationAutoScrollPolicy.decideAutoScroll(
                previousNewestHash = "m1",
                currentNewestHash = "m1",
                currentNewestIsOutgoing = false,
                currentNewestWasAlreadySeen = true,
                hadTypingIndicator = false,
                hasTypingIndicator = true,
                wasPinnedToBottom = true,
                isUserScrolling = false,
            ),
        )
        assertEquals(
            ConversationScrollDecision.KEEP_POSITION,
            ConversationAutoScrollPolicy.decideAutoScroll(
                previousNewestHash = "m1",
                currentNewestHash = "m1",
                currentNewestIsOutgoing = false,
                currentNewestWasAlreadySeen = true,
                hadTypingIndicator = false,
                hasTypingIndicator = true,
                wasPinnedToBottom = false,
                isUserScrolling = false,
            ),
        )
        assertEquals(
            ConversationScrollDecision.KEEP_POSITION,
            ConversationAutoScrollPolicy.decideAutoScroll(
                previousNewestHash = "m1",
                currentNewestHash = "m1",
                currentNewestIsOutgoing = false,
                currentNewestWasAlreadySeen = true,
                hadTypingIndicator = true,
                hasTypingIndicator = true,
                wasPinnedToBottom = true,
                isUserScrolling = false,
            ),
        )
    }
}
