package fr.sakemaer.relais.features.messaging.domain

enum class ConversationScrollDecision {
    KEEP_POSITION,
    SCROLL_TO_BOTTOM,
}

/** Pure policy determining whether a reversed chat list should auto-scroll to index 0. */
object ConversationAutoScrollPolicy {

    fun isPinnedToBottom(
        firstVisibleItemIndex: Int,
        firstVisibleItemScrollOffset: Int,
    ): Boolean = firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset == 0

    fun decideAutoScroll(
        previousNewestHash: String?,
        currentNewestHash: String?,
        currentNewestIsOutgoing: Boolean,
        currentNewestWasAlreadySeen: Boolean,
        hadTypingIndicator: Boolean,
        hasTypingIndicator: Boolean,
        wasPinnedToBottom: Boolean,
        isUserScrolling: Boolean,
    ): ConversationScrollDecision {
        if (isUserScrolling) return ConversationScrollDecision.KEEP_POSITION
        val newMessageArrived = !currentNewestHash.isNullOrBlank() &&
            previousNewestHash != null &&
            currentNewestHash != previousNewestHash &&
            !currentNewestWasAlreadySeen
        if (newMessageArrived) {
            return if (wasPinnedToBottom || currentNewestIsOutgoing) {
                ConversationScrollDecision.SCROLL_TO_BOTTOM
            } else {
                ConversationScrollDecision.KEEP_POSITION
            }
        }
        if (!hadTypingIndicator && hasTypingIndicator && wasPinnedToBottom) {
            return ConversationScrollDecision.SCROLL_TO_BOTTOM
        }
        return ConversationScrollDecision.KEEP_POSITION
    }
}
