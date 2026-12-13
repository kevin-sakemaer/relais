package fr.sakemaer.relais.features.messaging.domain

/**
 * Partitions conversations into active (pinned first, then newest) and archived (newest first).
 */
fun <T> partitionAndSortConversations(
    items: List<T>,
    isArchived: (T) -> Boolean,
    isPinned: (T) -> Boolean,
    sortTimestampMs: (T) -> Long,
): Pair<List<T>, List<T>> {
    val active = items.filterNot(isArchived).sortedWith(
        compareByDescending<T> { isPinned(it) }.thenByDescending { sortTimestampMs(it) },
    )
    val archived = items.filter(isArchived).sortedByDescending(sortTimestampMs)
    return active to archived
}
