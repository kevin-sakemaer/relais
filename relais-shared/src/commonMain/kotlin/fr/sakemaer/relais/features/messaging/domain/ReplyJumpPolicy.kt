package fr.sakemaer.relais.features.messaging.domain

/**
 * Resolves the LazyColumn item index of the original message referenced by a reply quote.
 */
object ReplyJumpPolicy {

    fun <T> findTargetLazyIndex(
        messages: List<T>,
        replyToHash: String,
        replyQuote: String,
        excludeHash: String = "",
        hasLeadingItem: Boolean = false,
        hashOf: (T) -> String,
        bodyOf: (T) -> String,
        attachmentNameOf: (T) -> String,
    ): Int? {
        val targetHash = replyToHash.trim()
        val selfHash = excludeHash.trim()
        var found = if (targetHash.isNotEmpty()) {
            messages.indexOfFirst { hashOf(it).trim().equals(targetHash, ignoreCase = true) }
        } else {
            -1
        }
        if (found < 0) {
            val cleanQuote = replyQuote.trim()
            if (cleanQuote.isNotEmpty()) {
                found = messages.indexOfFirst { item ->
                    val itemHash = hashOf(item).trim()
                    val isSelf = selfHash.isNotEmpty() && itemHash.equals(selfHash, ignoreCase = true)
                    val candidate = bodyOf(item).ifBlank { attachmentNameOf(item) }.trim()
                    !isSelf && candidate.isNotEmpty() && candidate.startsWith(cleanQuote, ignoreCase = true)
                }
            }
        }
        if (found < 0) return null
        return if (hasLeadingItem) found + 1 else found
    }
}
