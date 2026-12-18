package fr.sakemaer.relais.features.messaging.domain

enum class ConversationDateBucketKind {
    TODAY,
    YESTERDAY,
    WEEKDAY,
    MONTH_DAY,
    FULL_DATE,
}

data class LocalCalendarDay(
    val epochDay: Long,
    val year: Int,
    val month: Int,
    val dayOfMonth: Int,
)

/**
 * Pure domain policy for grouping reversed conversation timelines by local calendar day
 * and controlling when the auto-hiding floating date pill is displayed while scrolling.
 */
object ConversationDateHeaderPolicy {

    const val STICKY_AUTO_HIDE_DELAY_MS = 1_500L

    fun classify(day: LocalCalendarDay, today: LocalCalendarDay): ConversationDateBucketKind {
        val diff = today.epochDay - day.epochDay
        return when {
            diff <= 0L -> ConversationDateBucketKind.TODAY
            diff == 1L -> ConversationDateBucketKind.YESTERDAY
            diff in 2L..6L -> ConversationDateBucketKind.WEEKDAY
            day.year == today.year -> ConversationDateBucketKind.MONTH_DAY
            else -> ConversationDateBucketKind.FULL_DATE
        }
    }

    fun shouldShowStickyPill(
        topVisibleDay: LocalCalendarDay?,
        today: LocalCalendarDay,
        isScrollOverlayVisible: Boolean,
    ): Boolean {
        if (!isScrollOverlayVisible || topVisibleDay == null) return false
        return classify(topVisibleDay, today) != ConversationDateBucketKind.TODAY
    }

    fun <M> withDayDividers(
        reversedEntries: List<ConversationTimelineEntry<M>>,
        dayOfTimestamp: (Long) -> LocalCalendarDay,
    ): List<ConversationTimelineEntry<M>> {
        if (reversedEntries.isEmpty()) return emptyList()
        val out = ArrayList<ConversationTimelineEntry<M>>(reversedEntries.size + 8)
        for (idx in reversedEntries.indices) {
            val entry = reversedEntries[idx]
            out.add(entry)
            val currentDay = dayOfTimestamp(entry.timestampMs)
            val nextEntry = reversedEntries.getOrNull(idx + 1)
            val nextDay = if (nextEntry != null) dayOfTimestamp(nextEntry.timestampMs) else null
            if (nextDay == null || nextDay.epochDay != currentDay.epochDay) {
                out.add(ConversationTimelineEntry.DateDivider(day = currentDay, timestampMs = entry.timestampMs))
            }
        }
        return out
    }

    fun resolveTopVisibleDay(
        entries: List<ConversationTimelineEntry<*>>,
        topLazyIndex: Int,
        hasLeadingItem: Boolean,
        dayOfTimestamp: (Long) -> LocalCalendarDay,
    ): LocalCalendarDay? {
        val entryIdx = if (hasLeadingItem) topLazyIndex - 1 else topLazyIndex
        val entry = entries.getOrNull(entryIdx) ?: return null
        return if (entry is ConversationTimelineEntry.DateDivider) {
            entry.day
        } else {
            dayOfTimestamp(entry.timestampMs)
        }
    }
}
