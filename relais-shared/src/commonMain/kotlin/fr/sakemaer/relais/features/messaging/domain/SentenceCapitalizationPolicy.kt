package fr.sakemaer.relais.features.messaging.domain

data class SentenceAutoCapResult(
    val text: String,
    val suppressIndex: Int?,
)

/**
 * Pure domain policy for sentence-level auto-capitalization in conversation composers
 * (particularly desktop hardware keyboards where IME capitalization hints are ignored).
 */
object SentenceCapitalizationPolicy {

    fun applyInputChange(
        previous: String,
        next: String,
        suppressedIndex: Int? = null,
    ): SentenceAutoCapResult {
        if (next == previous) {
            return SentenceAutoCapResult(next, suppressedIndex)
        }
        if (next.length == previous.length - 1) {
            val deletedIdx = findSingleEditIndex(shorter = next, longer = previous)
            if (deletedIdx >= 0 && previous[deletedIdx].isUpperCase()) {
                return SentenceAutoCapResult(next, deletedIdx)
            }
            return SentenceAutoCapResult(next, null)
        }
        if (next.length != previous.length + 1) {
            return SentenceAutoCapResult(next, null)
        }
        val insertIdx = findSingleEditIndex(shorter = previous, longer = next)
        if (insertIdx < 0 || suppressedIndex == insertIdx) {
            return SentenceAutoCapResult(next, null)
        }
        val ch = next[insertIdx]
        if (ch.isLowerCase() && shouldCapitalizeAt(next, insertIdx)) {
            val chars = next.toCharArray()
            chars[insertIdx] = ch.uppercaseChar()
            return SentenceAutoCapResult(chars.concatToString(), null)
        }
        return SentenceAutoCapResult(next, null)
    }

    fun shouldCapitalizeAt(text: String, index: Int): Boolean {
        if (index <= 0) return true
        var i = index - 1
        var sawSpace = false
        while (i >= 0) {
            val ch = text[i]
            when (ch) {
                '\n', '\r' -> return true
                ' ', '\t' -> {
                    sawSpace = true
                    i--
                }
                '"', '(', '\u00AB' -> i--
                else -> return sawSpace && (ch == '.' || ch == '!' || ch == '?' || ch == '\u2026')
            }
        }
        return true
    }

    fun findSingleEditIndex(shorter: String, longer: String): Int {
        var prefix = 0
        val shorterLen = shorter.length
        while (prefix < shorterLen && shorter[prefix] == longer[prefix]) {
            prefix++
        }
        var suffix = 0
        val remaining = shorterLen - prefix
        val longerOffset = longer.length - 1
        val shorterOffset = shorterLen - 1
        while (suffix < remaining && shorter[shorterOffset - suffix] == longer[longerOffset - suffix]) {
            suffix++
        }
        return if (prefix + suffix == shorterLen) prefix else -1
    }
}
