package fr.sakemaer.relais.features.messaging.domain

import fr.sakemaer.relais.features.calls.domain.CallHistoryRecordPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConversationDateHeaderPolicyTest {

    private val today = LocalCalendarDay(epochDay = 20_805L, year = 2026, month = 12, dayOfMonth = 18)

    private fun dayAt(offsetDays: Long, year: Int = 2026, month: Int = 12, dayOfMonth: Int = (18 - offsetDays).toInt().coerceAtLeast(1)): LocalCalendarDay =
        LocalCalendarDay(epochDay = today.epochDay - offsetDays, year = year, month = month, dayOfMonth = dayOfMonth)

    @Test
    fun classifyCoversTodayYesterdayWeekMonthDayAndPreviousYear() {
        assertEquals(ConversationDateBucketKind.TODAY, ConversationDateHeaderPolicy.classify(dayAt(0L), today))
        assertEquals(ConversationDateBucketKind.TODAY, ConversationDateHeaderPolicy.classify(dayAt(-1L), today))
        assertEquals(ConversationDateBucketKind.YESTERDAY, ConversationDateHeaderPolicy.classify(dayAt(1L), today))
        for (d in 2L..6L) {
            assertEquals(ConversationDateBucketKind.WEEKDAY, ConversationDateHeaderPolicy.classify(dayAt(d), today))
        }
        assertEquals(ConversationDateBucketKind.MONTH_DAY, ConversationDateHeaderPolicy.classify(dayAt(7L), today))
        assertEquals(ConversationDateBucketKind.FULL_DATE, ConversationDateHeaderPolicy.classify(dayAt(400L, year = 2025, month = 11, dayOfMonth = 13), today))
    }

    @Test
    fun shouldShowStickyPillHidesTodayAndRespectsOverlayVisibility() {
        assertFalse(ConversationDateHeaderPolicy.shouldShowStickyPill(null, today, isScrollOverlayVisible = true))
        assertFalse(ConversationDateHeaderPolicy.shouldShowStickyPill(dayAt(1L), today, isScrollOverlayVisible = false))
        assertFalse(ConversationDateHeaderPolicy.shouldShowStickyPill(dayAt(0L), today, isScrollOverlayVisible = true))
        assertTrue(ConversationDateHeaderPolicy.shouldShowStickyPill(dayAt(1L), today, isScrollOverlayVisible = true))
        assertTrue(ConversationDateHeaderPolicy.shouldShowStickyPill(dayAt(4L), today, isScrollOverlayVisible = true))
        assertTrue(ConversationDateHeaderPolicy.shouldShowStickyPill(dayAt(30L), today, isScrollOverlayVisible = true))
    }

    @Test
    fun withDayDividersInsertsDividersAfterOldestItemOfEachDayForReversedTimeline() {
        assertTrue(ConversationDateHeaderPolicy.withDayDividers<String>(emptyList()) { dayAt(0L) }.isEmpty())

        val day2 = 2_000_000L
        val day1 = 1_000_000L
        val day0 = 500_000L
        val reversed = listOf<ConversationTimelineEntry<String>>(
            ConversationTimelineEntry.Message("today_latest", "m3", day2 + 200L),
            ConversationTimelineEntry.Call(ConversationCallEvent(1L, CallHistoryRecordPolicy.DIR_INCOMING, day2 + 100L, 12, true)),
            ConversationTimelineEntry.Message("yesterday", "m2", day1 + 50L),
            ConversationTimelineEntry.Message("older", "m1", day0 + 10L),
        )
        val dayMapper: (Long) -> LocalCalendarDay = { ts ->
            when {
                ts >= day2 -> dayAt(0L)
                ts >= day1 -> dayAt(1L)
                else -> dayAt(3L)
            }
        }
        val grouped = ConversationDateHeaderPolicy.withDayDividers(reversed, dayMapper)
        assertEquals(
            listOf(
                "m3",
                "call_1_${day2 + 100L}",
                "date_${today.epochDay}",
                "m2",
                "date_${today.epochDay - 1L}",
                "m1",
                "date_${today.epochDay - 3L}",
            ),
            grouped.map { it.itemKey },
        )
        val divider = grouped[2] as ConversationTimelineEntry.DateDivider
        assertEquals(today.epochDay, divider.day.epochDay)

        assertNull(ConversationDateHeaderPolicy.resolveTopVisibleDay(grouped, 0, hasLeadingItem = true, dayMapper))
        assertEquals(today, ConversationDateHeaderPolicy.resolveTopVisibleDay(grouped, 1, hasLeadingItem = true, dayMapper))
        assertEquals(today, ConversationDateHeaderPolicy.resolveTopVisibleDay(grouped, 2, hasLeadingItem = false, dayMapper))
        assertEquals(dayAt(3L), ConversationDateHeaderPolicy.resolveTopVisibleDay(grouped, 6, hasLeadingItem = false, dayMapper))
        assertNull(ConversationDateHeaderPolicy.resolveTopVisibleDay(grouped, 99, hasLeadingItem = false, dayMapper))
    }
}
