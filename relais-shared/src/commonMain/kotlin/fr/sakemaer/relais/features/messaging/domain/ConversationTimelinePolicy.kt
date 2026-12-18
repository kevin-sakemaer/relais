package fr.sakemaer.relais.features.messaging.domain

import fr.sakemaer.relais.features.calls.domain.CallHistoryRecordPolicy

data class ConversationCallEvent(
    val id: Long,
    val direction: String,
    val startedAtMs: Long,
    val durationSec: Int,
    val hasVideo: Boolean,
)

sealed interface ConversationTimelineEntry<out M> {
    val itemKey: String
    val timestampMs: Long

    data class Message<M>(
        val message: M,
        override val itemKey: String,
        override val timestampMs: Long,
    ) : ConversationTimelineEntry<M>

    data class Call(
        val call: ConversationCallEvent,
    ) : ConversationTimelineEntry<Nothing> {
        override val itemKey: String = "call_${call.id}_${call.startedAtMs}"
        override val timestampMs: Long = call.startedAtMs
    }

    data class DateDivider(
        val day: LocalCalendarDay,
        override val timestampMs: Long,
    ) : ConversationTimelineEntry<Nothing> {
        override val itemKey: String = "date_${day.epochDay}"
    }
}

/**
 * Pure domain policy matching 1-to-1 call history records to conversations, interleaving them
 * chronologically with messages for reversed timelines, and formatting call durations/labels.
 */
object ConversationTimelinePolicy {

    fun matchesConversation(
        conversationId: String,
        isGroup: Boolean,
        isSelfNote: Boolean,
        contactIdentityHash: String,
        callPeerDestHash: String,
        callPeerIdentityHash: String,
    ): Boolean {
        if (isGroup || isSelfNote) return false
        val targetConv = conversationId.trim().lowercase()
        if (targetConv.isEmpty()) return false
        if (callPeerDestHash.trim().lowercase() == targetConv) return true
        val targetId = contactIdentityHash.trim().lowercase()
        return targetId.isNotEmpty() && callPeerIdentityHash.trim().lowercase() == targetId
    }

    fun isOngoingCallForConversation(
        conversationId: String,
        isGroup: Boolean,
        isSelfNote: Boolean,
        contactIdentityHash: String,
        callOngoing: Boolean,
        activeCallDestHash: String,
        activeCallPeerIdentityHash: String,
    ): Boolean = callOngoing && matchesConversation(
        conversationId = conversationId,
        isGroup = isGroup,
        isSelfNote = isSelfNote,
        contactIdentityHash = contactIdentityHash,
        callPeerDestHash = activeCallDestHash,
        callPeerIdentityHash = activeCallPeerIdentityHash,
    )

    fun <M> buildReversedTimeline(
        messagesNewestFirst: List<M>,
        calls: List<ConversationCallEvent>,
        messageHashOf: (M) -> String,
        messageTimestampOf: (M) -> Long,
    ): List<ConversationTimelineEntry<M>> {
        if (calls.isEmpty()) {
            return messagesNewestFirst.map { msg ->
                ConversationTimelineEntry.Message(
                    message = msg,
                    itemKey = messageHashOf(msg),
                    timestampMs = messageTimestampOf(msg),
                )
            }
        }
        val combined = ArrayList<ConversationTimelineEntry<M>>(messagesNewestFirst.size + calls.size)
        for (msg in messagesNewestFirst) {
            combined.add(
                ConversationTimelineEntry.Message(
                    message = msg,
                    itemKey = messageHashOf(msg),
                    timestampMs = messageTimestampOf(msg),
                ),
            )
        }
        val sortedCalls = calls.sortedWith(
            compareByDescending<ConversationCallEvent> { it.startedAtMs }.thenByDescending { it.id },
        )
        for (call in sortedCalls) {
            combined.add(ConversationTimelineEntry.Call(call))
        }
        return combined.sortedWith(compareByDescending { it.timestampMs })
    }

    fun formatDuration(durationSec: Int): String? {
        if (durationSec <= 0) return null
        val mins = durationSec / 60
        val secs = (durationSec % 60).toString().padStart(2, '0')
        if (mins < 60) return "$mins:$secs"
        val hours = mins / 60
        val remMins = (mins % 60).toString().padStart(2, '0')
        return "$hours:$remMins:$secs"
    }

    fun resolveCallLabelKey(direction: String, hasVideo: Boolean): String = when (direction) {
        CallHistoryRecordPolicy.DIR_OUTGOING ->
            if (hasVideo) "calls_event_video_outgoing" else "calls_event_voice_outgoing"
        CallHistoryRecordPolicy.DIR_MISSED ->
            if (hasVideo) "calls_event_video_missed" else "calls_event_voice_missed"
        else ->
            if (hasVideo) "calls_event_video_incoming" else "calls_event_voice_incoming"
    }

    fun formatCallMetadata(
        timeText: String,
        durationSec: Int,
        direction: String,
        noAnswerLabel: String,
    ): String {
        val dur = formatDuration(durationSec)
        return when {
            dur != null -> "$timeText · $dur"
            direction == CallHistoryRecordPolicy.DIR_OUTGOING -> "$timeText · $noAnswerLabel"
            else -> timeText
        }
    }
}
