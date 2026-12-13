package fr.sakemaer.relais.features.messaging.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SentenceCapitalizationPolicyTest {

    private fun typeSequentially(input: String): String {
        var text = ""
        var suppress: Int? = null
        for (ch in input) {
            val res = SentenceCapitalizationPolicy.applyInputChange(text, text + ch, suppress)
            text = res.text
            suppress = res.suppressIndex
        }
        return text
    }

    @Test
    fun capitalizesFirstLetterAndAfterSentenceEndingsAndNewlines() {
        assertEquals("Bonjour", typeSequentially("bonjour"))
        assertEquals("   Bonjour", typeSequentially("   bonjour"))
        assertEquals("Bonjour. Ça va ? Oui ! Super… À bientôt", typeSequentially("bonjour. ça va ? oui ! super… à bientôt"))
        assertEquals("Première phrase !\nDeuxième ligne", typeSequentially("première phrase !\ndeuxième ligne"))
        assertEquals("Un œuf ? \"Oui\" ! («Ça»)", typeSequentially("un œuf ? \"oui\" ! («ça»)"))
    }

    @Test
    fun leavesDomainsMidSentenceAndNonSingleCharEditsUntouched() {
        assertEquals("Visite relais.sakemaer.fr dès que possible", typeSequentially("visite relais.sakemaer.fr dès que possible"))
        assertEquals("Texte (avec parenthèse) ok", typeSequentially("texte (avec parenthèse) ok"))
        assertEquals("123 test", typeSequentially("123 test"))

        // Multi-char paste must not be rewritten
        val pasted = SentenceCapitalizationPolicy.applyInputChange("", "https://relais.sakemaer.fr")
        assertEquals("https://relais.sakemaer.fr", pasted.text)
        assertNull(pasted.suppressIndex)

        // No-op preserves state
        val same = SentenceCapitalizationPolicy.applyInputChange("Bonjour", "Bonjour", suppressedIndex = 2)
        assertEquals("Bonjour", same.text)
        assertEquals(2, same.suppressIndex)

        // Single-char replacement (not insertion/deletion) returns text untouched
        val replaced = SentenceCapitalizationPolicy.applyInputChange("ab", "ac")
        assertEquals("ac", replaced.text)
        assertNull(replaced.suppressIndex)

        // Non-insertion same+1 length (multiple changes causing prefix+suffix != shorter.length)
        assertEquals(-1, SentenceCapitalizationPolicy.findSingleEditIndex("abc", "axyd"))
        assertEquals(1, SentenceCapitalizationPolicy.findSingleEditIndex("ac", "abc"))
        assertEquals("bonjour monde", SentenceCapitalizationPolicy.applyInputChange("bnjour monde", "bonjour monde").text)
        assertEquals("Bonjour monde", SentenceCapitalizationPolicy.applyInputChange("onjour monde", "bonjour monde").text)
        assertEquals("ab abc", SentenceCapitalizationPolicy.applyInputChange("ab bc", "ab abc").text)
        assertEquals("Abc", SentenceCapitalizationPolicy.applyInputChange("bc", "abc").text)
        val badInsert = SentenceCapitalizationPolicy.applyInputChange("abc", "axyd")
        assertEquals("axyd", badInsert.text)

        // Mid-word lowercase, already uppercase, or symbol at start
        assertEquals("BOnjour", SentenceCapitalizationPolicy.applyInputChange("Bnj", "Bnj").let {
            SentenceCapitalizationPolicy.applyInputChange("Bonjour", "BOnjour").text
        })
        assertEquals("A", SentenceCapitalizationPolicy.applyInputChange("", "A").text)
        assertEquals("@alice", SentenceCapitalizationPolicy.applyInputChange("", "@").let {
            SentenceCapitalizationPolicy.applyInputChange(it.text, "@alice").text
        })
    }

    @Test
    fun backspacingAutoCapitalizedLetterAllowsLowercaseOverride() {
        // User types "h" -> "H"
        val r1 = SentenceCapitalizationPolicy.applyInputChange("", "h")
        assertEquals("H", r1.text)
        assertNull(r1.suppressIndex)

        // User presses Backspace to erase "H" -> suppression armed at index 0
        val r2 = SentenceCapitalizationPolicy.applyInputChange("H", "")
        assertEquals("", r2.text)
        assertEquals(0, r2.suppressIndex)

        // User retypes "h" -> stays lowercase "h"
        val r3 = SentenceCapitalizationPolicy.applyInputChange("", "h", r2.suppressIndex)
        assertEquals("h", r3.text)
        assertNull(r3.suppressIndex)

        // Deleting a lowercase character clears suppression
        val delLower = SentenceCapitalizationPolicy.applyInputChange("ab", "a")
        assertEquals("a", delLower.text)
        assertNull(delLower.suppressIndex)

        // Invalid deletion index (-1) also clears suppression
        val badDel = SentenceCapitalizationPolicy.applyInputChange("abcd", "xyz")
        assertEquals("xyz", badDel.text)
        assertNull(badDel.suppressIndex)
    }

    @Test
    fun shouldCapitalizeAtCoversBoundaryAndEscapeCases() {
        assertTrue(SentenceCapitalizationPolicy.shouldCapitalizeAt("", 0))
        assertTrue(SentenceCapitalizationPolicy.shouldCapitalizeAt("   a", 3))
        assertTrue(SentenceCapitalizationPolicy.shouldCapitalizeAt("a\rb", 2))
        assertTrue(SentenceCapitalizationPolicy.shouldCapitalizeAt("a.\tb", 3))
        assertFalse(SentenceCapitalizationPolicy.shouldCapitalizeAt("a.b", 2))
    }
}
