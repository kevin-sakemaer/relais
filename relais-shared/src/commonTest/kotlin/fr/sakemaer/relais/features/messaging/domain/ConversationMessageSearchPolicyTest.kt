package fr.sakemaer.relais.features.messaging.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConversationMessageSearchPolicyTest {

    private data class FakeMsg(
        val hash: String,
        val body: String,
        val file: String = "",
        val sender: String? = null,
        val cardName: String? = null,
        val replyQuote: String = "",
    )

    @Test
    fun normalizeAndTokenizeStripAccentsLowercaseAndSplitWhitespace() {
        assertEquals("cafe   rendez-vous", ConversationMessageSearchPolicy.normalize("  Café   Rendez-vous  "))
        assertEquals(emptyList(), ConversationMessageSearchPolicy.tokenize(""))
        assertEquals(emptyList(), ConversationMessageSearchPolicy.tokenize("   \t  "))
        assertEquals(listOf("ridge", "cafe"), ConversationMessageSearchPolicy.tokenize("  Ridge   Café "))
    }

    @Test
    fun filterMessagesMatchesMultiTokenAcrossBodyFileSenderAndCardIgnoringReplyQuote() {
        val m1 = FakeMsg("h1", "Hey! Ready for the ridge mesh test?")
        val m2 = FakeMsg("h2", "Café au refuge", file = "itineraire_gps.gpx", sender = "Céline")
        val m3 = FakeMsg("h3", "", cardName = "Éric Dupont")
        val m4 = FakeMsg("h4", "Ok!", replyQuote = "ridge mesh test")
        val all = listOf(m1, m2, m3, m4)

        assertEquals(all, ConversationMessageSearchPolicy.filterMessages(all, "", { it.body }, { it.file }, { it.sender }, { it.cardName }))
        assertEquals(all, ConversationMessageSearchPolicy.filterMessages(all, "   ", { it.body }, { it.file }, { it.sender }, { it.cardName }))
        assertEquals(listOf(m1), ConversationMessageSearchPolicy.filterMessages(all, "ridge TEST", { it.body }, { it.file }, { it.sender }, { it.cardName }))
        assertEquals(listOf(m2), ConversationMessageSearchPolicy.filterMessages(all, "cafe celine", { it.body }, { it.file }, { it.sender }, { it.cardName }))
        assertEquals(listOf(m2), ConversationMessageSearchPolicy.filterMessages(all, "itineraire gpx", { it.body }, { it.file }, { it.sender }, { it.cardName }))
        assertEquals(listOf(m3), ConversationMessageSearchPolicy.filterMessages(all, "eric dupont", { it.body }, { it.file }, { it.sender }, { it.cardName }))
        assertTrue(ConversationMessageSearchPolicy.filterMessages(all, "introuvable", { it.body }, { it.file }, { it.sender }, { it.cardName }).isEmpty())
        assertTrue(ConversationMessageSearchPolicy.matchesMessage(emptyList(), "", ""))
        assertFalse(ConversationMessageSearchPolicy.matchesMessage(listOf("missing"), "", ""))
    }

    @Test
    fun filterMessagesUsesDefaultNullSenderAndCardProviders() {
        val m1 = FakeMsg("h1", "Bonjour")
        val m2 = FakeMsg("h2", "Bonsoir")
        val filtered = ConversationMessageSearchPolicy.filterMessages(listOf(m1, m2), "jour", { it.body }, { it.file })
        assertEquals(listOf(m1), filtered)
    }

    @Test
    fun findMatchRangesHandlesAccentsDecomposedMarksOverlapsAndDisjointHits() {
        assertEquals(emptyList(), ConversationMessageSearchPolicy.findMatchRanges("", "cafe"))
        assertEquals(emptyList(), ConversationMessageSearchPolicy.findMatchRanges("Café", ""))
        assertEquals(emptyList(), ConversationMessageSearchPolicy.findMatchRanges("Hello", "xyz"))
        assertEquals(listOf(0..3), ConversationMessageSearchPolicy.findMatchRanges("Café au lait", "cafe"))
        assertEquals(listOf(0..4), ConversationMessageSearchPolicy.findMatchRanges("Cafe\u0301!", "cafe"))
        assertEquals(listOf(0..2), ConversationMessageSearchPolicy.findMatchRanges("aaa", "aa"))
        assertEquals(
            listOf(0..4, 15..18),
            ConversationMessageSearchPolicy.findMatchRanges("Ridge and mesh test", "ridge test"),
        )
    }

    @Test
    fun findMessageLazyIndexResolvesWithAndWithoutLeadingItem() {
        val entries = listOf("date_1", "h1", "call_1", "h2")
        val hashOf: (String) -> String? = { s -> if (s.startsWith("h")) s else null }

        assertNull(ConversationMessageSearchPolicy.findMessageLazyIndex(entries, "  ", false, hashOf))
        assertNull(ConversationMessageSearchPolicy.findMessageLazyIndex(entries, "h99", false, hashOf))
        assertEquals(1, ConversationMessageSearchPolicy.findMessageLazyIndex(entries, "H1", hashOf = hashOf))
        assertEquals(4, ConversationMessageSearchPolicy.findMessageLazyIndex(entries, "h2", hasLeadingItem = true, hashOf))
    }
}
