package fr.sakemaer.relais.features.messaging.domain

data class TextLinkSpan(
    val start: Int,
    val end: Int,
    val displayText: String,
    val url: String,
)

object MessageLinkParser {

    private val RAW_URL_REGEX = Regex(
        """(?i)(?<![A-Za-z0-9@._-])((?:https?://|www\.)[^\s<>"{}|\\^`\[\]]+)""",
    )
    private val SIMPLE_TRAILING_PUNCT = setOf('.', ',', ';', ':', '!', '?', '\'', '"', '»', '”', '’', ']', '}')

    fun extractLinks(text: String): List<TextLinkSpan> {
        if (text.isBlank()) return emptyList()
        val out = ArrayList<TextLinkSpan>()
        for (match in RAW_URL_REGEX.findAll(text)) {
            val raw = match.groupValues[1]
            var end = match.range.first + raw.length
            while (end > match.range.first) {
                val lastChar = text[end - 1]
                val trimUnmatchedParen = lastChar == ')' && hasExtraClosingParen(text.substring(match.range.first, end))
                if (lastChar in SIMPLE_TRAILING_PUNCT || trimUnmatchedParen) {
                    end--
                } else {
                    break
                }
            }
            val display = text.substring(match.range.first, end)
            val candidateUrl = if (display.startsWith("www.", ignoreCase = true)) {
                "https://$display"
            } else {
                display
            }
            val normalized = normalizeBrowserUrl(candidateUrl) ?: continue
            out += TextLinkSpan(
                start = match.range.first,
                end = end,
                displayText = display,
                url = normalized,
            )
        }
        return out
    }

    fun normalizeBrowserUrl(rawUrl: String): String? {
        val clean = rawUrl.trim()
        val lower = clean.lowercase()
        val rest = when {
            lower.startsWith("https://") -> clean.substring(8)
            lower.startsWith("http://") -> clean.substring(7)
            else -> return null
        }
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        val host = authority.substringAfterLast('@').substringBefore(':')
        val validHost = host.isNotBlank() &&
            !host.startsWith('.') &&
            !host.endsWith('.') &&
            (host.contains('.') || host.equals("localhost", ignoreCase = true))
        return if (validHost) clean else null
    }

    private fun hasExtraClosingParen(s: String): Boolean {
        var balance = 0
        for (c in s) {
            if (c == '(') balance++
            else if (c == ')') balance--
        }
        return balance < 0
    }
}
