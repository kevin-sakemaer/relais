package fr.sakemaer.relais.features.messaging.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConversationLoadPolicyTest {

    @Test
    fun cacheKeyNormalizesCaseWhitespaceAndGroupFlag() {
        assertEquals("aabbcc:false", ConversationLoadPolicy.cacheKey("  AaBbCc ", false))
        assertEquals("aabbcc:true", ConversationLoadPolicy.cacheKey("aabbcc", true))
    }

    @Test
    fun resolvePageLimitsLoadsRecentWindowFirstUnlessFullHistoryCached() {
        assertTrue(ConversationLoadPolicy.INITIAL_PAGE_LIMIT < ConversationLoadPolicy.FULL_HISTORY_LIMIT)
        assertTrue(ConversationLoadPolicy.FULL_HISTORY_DELAY_MS > 0L)
        assertTrue(ConversationLoadPolicy.MAX_CACHED_CONVERSATIONS > 0)

        assertEquals(
            listOf(ConversationLoadPolicy.INITIAL_PAGE_LIMIT, ConversationLoadPolicy.FULL_HISTORY_LIMIT),
            ConversationLoadPolicy.resolvePageLimits(0),
        )
        assertEquals(
            listOf(ConversationLoadPolicy.INITIAL_PAGE_LIMIT, ConversationLoadPolicy.FULL_HISTORY_LIMIT),
            ConversationLoadPolicy.resolvePageLimits(ConversationLoadPolicy.FULL_HISTORY_LIMIT - 1),
        )
        assertEquals(
            listOf(ConversationLoadPolicy.FULL_HISTORY_LIMIT),
            ConversationLoadPolicy.resolvePageLimits(ConversationLoadPolicy.FULL_HISTORY_LIMIT),
        )
        assertEquals(
            listOf(ConversationLoadPolicy.FULL_HISTORY_LIMIT),
            ConversationLoadPolicy.resolvePageLimits(ConversationLoadPolicy.FULL_HISTORY_LIMIT + 50),
        )
    }
}
