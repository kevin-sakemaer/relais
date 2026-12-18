package fr.sakemaer.relais.features.messaging.domain

import java.text.Normalizer
import java.util.Locale

/**
 * Pure domain policy for accent-insensitive, case-insensitive, multi-word in-conversation
 * message search, match-range highlighting, and jump-index resolution on reversed timelines.
 */
object ConversationMessageSearchPolicy {

    private val COMBINING_MARKS = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val WHITESPACE = Regex("\\s+")

    fun normalize(raw: String): String =
        COMBINING_MARKS.replace(Normalizer.normalize(raw.trim(), Normalizer.Form.NFD), "")
            .lowercase(Locale.ROOT)

    fun tokenize(rawQuery: String): List<String> {
        val norm = normalize(rawQuery)
        if (norm.isEmpty()) return emptyList()
        return norm.split(WHITESPACE).filter { it.isNotEmpty() }
    }

    fun matchesMessage(
        tokens: List<String>,
        body: String,
        attachmentName: String,
        senderDisplayName: String? = null,
        contactCardName: String? = null,
    ): Boolean {
        if (tokens.isEmpty()) return true
        val haystacks = listOfNotNull(body, attachmentName, senderDisplayName, contactCardName)
            .map(::normalize)
            .filter { it.isNotEmpty() }
        return tokens.all { token -> haystacks.any { it.contains(token) } }
    }

    fun <M> filterMessages(
        messages: List<M>,
        rawQuery: String,
        bodyOf: (M) -> String,
        attachmentNameOf: (M) -> String,
        senderNameOf: (M) -> String? = { null },
        contactCardNameOf: (M) -> String? = { null },
    ): List<M> {
        val tokens = tokenize(rawQuery)
        if (tokens.isEmpty()) return messages
        return messages.filter { msg ->
            matchesMessage(
                tokens = tokens,
                body = bodyOf(msg),
                attachmentName = attachmentNameOf(msg),
                senderDisplayName = senderNameOf(msg),
                contactCardName = contactCardNameOf(msg),
            )
        }
    }

    fun findMatchRanges(text: String, rawQuery: String): List<IntRange> {
        val tokens = tokenize(rawQuery)
        if (text.isEmpty() || tokens.isEmpty()) return emptyList()

        val normChars = StringBuilder(text.length)
        val normOrigIdx = ArrayList<Int>(text.length)
        for (i in text.indices) {
            val cleaned = COMBINING_MARKS.replace(
                Normalizer.normalize(text[i].toString(), Normalizer.Form.NFD),
                "",
            ).lowercase(Locale.ROOT)
            for (ch in cleaned) {
                normChars.append(ch)
                normOrigIdx.add(i)
            }
        }
        val haystack = normChars.toString()
        val rawRanges = ArrayList<IntRange>()
        for (token in tokens) {
            var from = 0
            while (from <= haystack.length - token.length) {
                val hit = haystack.indexOf(token, from)
                if (hit < 0) break
                val startOrig = normOrigIdx[hit]
                var endOrig = normOrigIdx[hit + token.length - 1]
                while (endOrig + 1 < text.length &&
                    Character.getType(text[endOrig + 1]) == Character.NON_SPACING_MARK.toInt()
                ) {
                    endOrig++
                }
                rawRanges.add(startOrig..endOrig)
                from = hit + 1
            }
        }
        if (rawRanges.isEmpty()) return emptyList()
        rawRanges.sortBy { it.first }
        val merged = ArrayList<IntRange>(rawRanges.size)
        var current = rawRanges[0]
        for (i in 1 until rawRanges.size) {
            val next = rawRanges[i]
            if (next.first <= current.last + 1) {
                current = current.first..maxOf(current.last, next.last)
            } else {
                merged.add(current)
                current = next
            }
        }
        merged.add(current)
        return merged
    }

    fun <T> findMessageLazyIndex(
        entries: List<T>,
        targetMessageHash: String,
        hasLeadingItem: Boolean = false,
        hashOf: (T) -> String?,
    ): Int? {
        val clean = targetMessageHash.trim()
        if (clean.isEmpty()) return null
        val found = entries.indexOfFirst { hashOf(it)?.trim().equals(clean, ignoreCase = true) }
        if (found < 0) return null
        return if (hasLeadingItem) found + 1 else found
    }
}
