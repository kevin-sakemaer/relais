package fr.sakemaer.relais.features.messaging.domain

/**
 * Pure policy governing progressive message pagination and bounded LRU state caching
 * so opening a conversation renders immediately on Frame 0 before loading older history.
 */
object ConversationLoadPolicy {
    const val INITIAL_PAGE_LIMIT = 40
    const val FULL_HISTORY_LIMIT = 250
    const val FULL_HISTORY_DELAY_MS = 120L
    const val MAX_CACHED_CONVERSATIONS = 8

    fun cacheKey(conversationId: String, isGroup: Boolean): String =
        "${conversationId.trim().lowercase()}:$isGroup"

    fun resolvePageLimits(cachedMessageCount: Int): List<Int> =
        if (cachedMessageCount >= FULL_HISTORY_LIMIT) listOf(FULL_HISTORY_LIMIT)
        else listOf(INITIAL_PAGE_LIMIT, FULL_HISTORY_LIMIT)
}
