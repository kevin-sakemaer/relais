package fr.sakemaer.relais.shared.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.features.messaging.domain.ConversationDateBucketKind
import fr.sakemaer.relais.features.messaging.domain.ConversationDateHeaderPolicy
import fr.sakemaer.relais.features.messaging.domain.ConversationTimelineEntry
import fr.sakemaer.relais.features.messaging.domain.LocalCalendarDay
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

fun localCalendarDayOf(timestampMs: Long): LocalCalendarDay {
    val cal = Calendar.getInstance().apply { timeInMillis = timestampMs }
    val year = cal.get(Calendar.YEAR)
    val month1 = cal.get(Calendar.MONTH) + 1
    val dom = cal.get(Calendar.DAY_OF_MONTH)
    val y = if (month1 <= 2) year - 1 else year
    val era = Math.floorDiv(y, 400)
    val yoe = y - era * 400
    val m = month1 + (if (month1 > 2) -3 else 9)
    val doy = (153 * m + 2) / 5 + dom - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    val epochDay = era * 146_097L + doe - 719_468L
    return LocalCalendarDay(epochDay = epochDay, year = year, month = month1, dayOfMonth = dom)
}

fun formatConversationDateLabel(
    day: LocalCalendarDay,
    today: LocalCalendarDay,
    todayLabel: String,
    yesterdayLabel: String,
    locale: Locale = Locale.getDefault(),
): String {
    val kind = ConversationDateHeaderPolicy.classify(day, today)
    if (kind == ConversationDateBucketKind.TODAY) return todayLabel
    if (kind == ConversationDateBucketKind.YESTERDAY) return yesterdayLabel
    val noonDate = Calendar.getInstance().apply {
        clear()
        set(day.year, day.month - 1, day.dayOfMonth, 12, 0, 0)
    }.time
    val pattern = when (kind) {
        ConversationDateBucketKind.WEEKDAY -> "EEEE"
        ConversationDateBucketKind.MONTH_DAY -> "d MMM"
        else -> "d MMM yyyy"
    }
    val raw = SimpleDateFormat(pattern, locale).format(noonDate)
    return if (kind == ConversationDateBucketKind.WEEKDAY) {
        raw.replaceFirstChar { ch -> if (ch.isLowerCase()) ch.titlecase(locale) else ch.toString() }
    } else {
        raw
    }
}

@Composable
fun SharedConversationDateDividerRow(
    label: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(50),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
    }
}

/**
 * Auto-hiding floating date pill anchored at top-center while scrolling through past days.
 * Automatically stays hidden for [ConversationDateBucketKind.TODAY] and fades out after
 * [ConversationDateHeaderPolicy.STICKY_AUTO_HIDE_DELAY_MS] of scroll inactivity.
 */
@Composable
fun SharedConversationFloatingDatePill(
    conversationKey: String,
    listState: LazyListState,
    entries: List<ConversationTimelineEntry<*>>,
    hasLeadingItem: Boolean,
    todayLabel: String,
    yesterdayLabel: String,
    modifier: Modifier = Modifier,
) {
    val today = remember(conversationKey, entries.size) { localCalendarDayOf(System.currentTimeMillis()) }
    val topVisibleDay by remember(entries, hasLeadingItem) {
        derivedStateOf {
            val topIdx = listState.layoutInfo.visibleItemsInfo.maxOfOrNull { it.index } ?: return@derivedStateOf null
            ConversationDateHeaderPolicy.resolveTopVisibleDay(entries, topIdx, hasLeadingItem, ::localCalendarDayOf)
        }
    }
    var overlayVisible by remember(conversationKey) { mutableStateOf(false) }
    var settledInitialIndex by remember(conversationKey) { mutableStateOf(false) }
    var cachedLabel by remember(conversationKey) { mutableStateOf("") }

    val currentLabel = topVisibleDay?.let {
        formatConversationDateLabel(it, today, todayLabel, yesterdayLabel)
    }.orEmpty()
    if (currentLabel.isNotEmpty() &&
        topVisibleDay != null &&
        ConversationDateHeaderPolicy.classify(topVisibleDay!!, today) != ConversationDateBucketKind.TODAY
    ) {
        cachedLabel = currentLabel
    }

    LaunchedEffect(conversationKey, listState.firstVisibleItemIndex) {
        if (!settledInitialIndex) {
            settledInitialIndex = true
            return@LaunchedEffect
        }
        val day = topVisibleDay
        if (day != null && ConversationDateHeaderPolicy.classify(day, today) != ConversationDateBucketKind.TODAY) {
            overlayVisible = true
        }
    }

    LaunchedEffect(conversationKey, listState.isScrollInProgress, topVisibleDay?.epochDay, overlayVisible) {
        val day = topVisibleDay
        if (day == null || ConversationDateHeaderPolicy.classify(day, today) == ConversationDateBucketKind.TODAY) {
            overlayVisible = false
        } else if (listState.isScrollInProgress) {
            overlayVisible = true
        } else if (overlayVisible) {
            delay(ConversationDateHeaderPolicy.STICKY_AUTO_HIDE_DELAY_MS)
            overlayVisible = false
        }
    }

    val visible = ConversationDateHeaderPolicy.shouldShowStickyPill(topVisibleDay, today, overlayVisible) &&
        cachedLabel.isNotEmpty()
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(150)),
        exit = fadeOut(tween(300)),
        modifier = modifier,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            shape = RoundedCornerShape(50),
            tonalElevation = 2.dp,
            shadowElevation = 2.dp,
        ) {
            Text(
                text = cachedLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
    }
}
