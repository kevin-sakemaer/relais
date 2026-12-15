package fr.sakemaer.relais.shared.ui.components

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import fr.sakemaer.relais.features.messaging.domain.ConversationAutoScrollPolicy
import fr.sakemaer.relais.features.messaging.domain.ConversationScrollDecision

/**
 * Keeps reversed conversation lists pinned to bottom when new messages or typing indicators
 * arrive while the user is at the bottom, without resetting user scroll when reading history.
 */
@Composable
fun SharedConversationAutoScrollEffect(
    conversationKey: String,
    listState: LazyListState,
    newestMessageHash: String?,
    newestMessageIsOutgoing: Boolean,
    knownMessageHashes: Set<String>,
    hasTypingIndicator: Boolean,
) {
    val latestNewestHash by rememberUpdatedState(newestMessageHash)
    val latestHasTyping by rememberUpdatedState(hasTypingIndicator)

    val seenHashes = remember(conversationKey) { HashSet<String>().apply { addAll(knownMessageHashes) } }
    var lastNewestHash by remember(conversationKey) { mutableStateOf(newestMessageHash.orEmpty()) }
    var lastHasTyping by remember(conversationKey) { mutableStateOf(hasTypingIndicator) }
    var settledNewestHash by remember(conversationKey) { mutableStateOf(newestMessageHash.orEmpty()) }
    var settledHasTyping by remember(conversationKey) { mutableStateOf(hasTypingIndicator) }
    var wasPinnedToBottom by remember(conversationKey) { mutableStateOf(true) }
    var autoScrollInFlight by remember(conversationKey) { mutableStateOf(false) }

    LaunchedEffect(conversationKey, listState) {
        snapshotFlow {
            Triple(
                listState.isScrollInProgress,
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
            )
        }.collect { (scrolling, idx, offset) ->
            if (autoScrollInFlight) return@collect
            if (ConversationAutoScrollPolicy.isPinnedToBottom(idx, offset)) {
                wasPinnedToBottom = true
            } else if (
                scrolling ||
                offset > 0 ||
                (latestNewestHash.orEmpty() == settledNewestHash && latestHasTyping == settledHasTyping)
            ) {
                wasPinnedToBottom = false
            }
        }
    }

    LaunchedEffect(conversationKey, newestMessageHash, hasTypingIndicator) {
        val currentHash = newestMessageHash.orEmpty()
        val alreadySeen = currentHash.isNotEmpty() && currentHash in seenHashes
        knownMessageHashes.forEach { seenHashes.add(it) }
        val decision = ConversationAutoScrollPolicy.decideAutoScroll(
            previousNewestHash = lastNewestHash,
            currentNewestHash = currentHash.ifEmpty { null },
            currentNewestIsOutgoing = newestMessageIsOutgoing,
            currentNewestWasAlreadySeen = alreadySeen,
            hadTypingIndicator = lastHasTyping,
            hasTypingIndicator = hasTypingIndicator,
            wasPinnedToBottom = wasPinnedToBottom,
            isUserScrolling = listState.isScrollInProgress,
        )
        lastNewestHash = currentHash
        lastHasTyping = hasTypingIndicator
        if (decision == ConversationScrollDecision.SCROLL_TO_BOTTOM) {
            autoScrollInFlight = true
            try {
                listState.animateScrollToItem(0)
                wasPinnedToBottom = true
            } finally {
                autoScrollInFlight = false
            }
        }
        settledNewestHash = currentHash
        settledHasTyping = hasTypingIndicator
    }
}
