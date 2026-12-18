package fr.sakemaer.relais.features.messaging.domain

import fr.sakemaer.relais.features.calls.domain.CallHistoryRecordPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConversationTimelinePolicyTest {

    private data class FakeMsg(
        val hash: String,
        val ts: Long,
        val body: String = "",
        val name: String = "",
    )

    @Test
    fun matchesConversationByDestOrIdentityAndRejectsGroupsAndSelfNote() {
        val convId = "AA11".repeat(8)
        val idHash = "BB22".repeat(8)
        assertTrue(ConversationTimelinePolicy.matchesConversation(convId, false, false, idHash, "aa11".repeat(8), ""))
        assertTrue(ConversationTimelinePolicy.matchesConversation(convId, false, false, " $idHash ", "other", "bb22".repeat(8)))
        assertFalse(ConversationTimelinePolicy.matchesConversation(convId, true, false, idHash, convId, idHash))
        assertFalse(ConversationTimelinePolicy.matchesConversation(convId, false, true, idHash, convId, idHash))
        assertFalse(ConversationTimelinePolicy.matchesConversation("   ", false, false, idHash, "", idHash))
        assertFalse(ConversationTimelinePolicy.matchesConversation(convId, false, false, "", "other", ""))
        assertFalse(ConversationTimelinePolicy.matchesConversation(convId, false, false, idHash, "other", "cc33".repeat(8)))

        assertTrue(ConversationTimelinePolicy.isOngoingCallForConversation(convId, false, false, idHash, true, "aa11".repeat(8), ""))
        assertFalse(ConversationTimelinePolicy.isOngoingCallForConversation(convId, false, false, idHash, false, "aa11".repeat(8), ""))
        assertFalse(ConversationTimelinePolicy.isOngoingCallForConversation(convId, true, false, idHash, true, convId, idHash))
    }

    @Test
    fun buildReversedTimelineInterleavesCallsBetweenMessagesChronologically() {
        val m3 = FakeMsg("m3", 3_000L, body = "latest")
        val m2 = FakeMsg("m2", 2_000L, body = "middle")
        val m1 = FakeMsg("m1", 1_000L, body = "oldest")
        val calls = listOf(
            ConversationCallEvent(id = 10L, direction = CallHistoryRecordPolicy.DIR_INCOMING, startedAtMs = 1_500L, durationSec = 42, hasVideo = false),
            ConversationCallEvent(id = 11L, direction = CallHistoryRecordPolicy.DIR_OUTGOING, startedAtMs = 2_500L, durationSec = 95, hasVideo = true),
            ConversationCallEvent(id = 12L, direction = CallHistoryRecordPolicy.DIR_MISSED, startedAtMs = 2_000L, durationSec = 0, hasVideo = false),
        )

        val entries = ConversationTimelinePolicy.buildReversedTimeline(
            messagesNewestFirst = listOf(m3, m2, m1),
            calls = calls,
            messageHashOf = { it.hash },
            messageTimestampOf = { it.ts },
        )

        assertEquals(6, entries.size)
        assertEquals(listOf("m3", "call_11_2500", "m2", "call_12_2000", "call_10_1500", "m1"), entries.map { it.itemKey })
        assertEquals(2_500L, (entries[1] as ConversationTimelineEntry.Call).timestampMs)
        assertEquals(95, (entries[1] as ConversationTimelineEntry.Call).call.durationSec)
        assertEquals("latest", (entries[0] as ConversationTimelineEntry.Message).message.body)
        assertEquals(3_000L, entries[0].timestampMs)

        val targetIdx = ReplyJumpPolicy.findTargetLazyIndex(
            messages = entries,
            replyToHash = "m1",
            replyQuote = "",
            hasLeadingItem = false,
            hashOf = { if (it is ConversationTimelineEntry.Message) it.message.hash else it.itemKey },
            bodyOf = { if (it is ConversationTimelineEntry.Message) it.message.body else "" },
            attachmentNameOf = { if (it is ConversationTimelineEntry.Message) it.message.name else "" },
        )
        assertEquals(5, targetIdx)
    }

    @Test
    fun buildReversedTimelineHandlesMessagesOnlyAndCallsOnly() {
        val m1 = FakeMsg("m1", 1_000L)
        val msgOnly = ConversationTimelinePolicy.buildReversedTimeline(
            messagesNewestFirst = listOf(m1),
            calls = emptyList(),
            messageHashOf = { it.hash },
            messageTimestampOf = { it.ts },
        )
        assertEquals(listOf("m1"), msgOnly.map { it.itemKey })

        val callsOnly = ConversationTimelinePolicy.buildReversedTimeline<FakeMsg>(
            messagesNewestFirst = emptyList(),
            calls = listOf(
                ConversationCallEvent(1L, CallHistoryRecordPolicy.DIR_MISSED, 500L, 0, false),
                ConversationCallEvent(2L, CallHistoryRecordPolicy.DIR_OUTGOING, 500L, 12, true),
            ),
            messageHashOf = { it.hash },
            messageTimestampOf = { it.ts },
        )
        assertEquals(listOf("call_2_500", "call_1_500"), callsOnly.map { it.itemKey })
    }

    @Test
    fun formatDurationAndLabelsAndMetadataCoverAllCases() {
        assertNull(ConversationTimelinePolicy.formatDuration(0))
        assertNull(ConversationTimelinePolicy.formatDuration(-5))
        assertEquals("0:05", ConversationTimelinePolicy.formatDuration(5))
        assertEquals("0:42", ConversationTimelinePolicy.formatDuration(42))
        assertEquals("2:15", ConversationTimelinePolicy.formatDuration(135))
        assertEquals("1:02:09", ConversationTimelinePolicy.formatDuration(3729))

        assertEquals("calls_event_voice_outgoing", ConversationTimelinePolicy.resolveCallLabelKey(CallHistoryRecordPolicy.DIR_OUTGOING, false))
        assertEquals("calls_event_video_outgoing", ConversationTimelinePolicy.resolveCallLabelKey(CallHistoryRecordPolicy.DIR_OUTGOING, true))
        assertEquals("calls_event_voice_missed", ConversationTimelinePolicy.resolveCallLabelKey(CallHistoryRecordPolicy.DIR_MISSED, false))
        assertEquals("calls_event_video_missed", ConversationTimelinePolicy.resolveCallLabelKey(CallHistoryRecordPolicy.DIR_MISSED, true))
        assertEquals("calls_event_voice_incoming", ConversationTimelinePolicy.resolveCallLabelKey(CallHistoryRecordPolicy.DIR_INCOMING, false))
        assertEquals("calls_event_video_incoming", ConversationTimelinePolicy.resolveCallLabelKey(CallHistoryRecordPolicy.DIR_INCOMING, true))

        assertEquals("14:32 · 2:15", ConversationTimelinePolicy.formatCallMetadata("14:32", 135, CallHistoryRecordPolicy.DIR_INCOMING, "No answer"))
        assertEquals("14:32 · No answer", ConversationTimelinePolicy.formatCallMetadata("14:32", 0, CallHistoryRecordPolicy.DIR_OUTGOING, "No answer"))
        assertEquals("14:32", ConversationTimelinePolicy.formatCallMetadata("14:32", 0, CallHistoryRecordPolicy.DIR_MISSED, "No answer"))
        assertEquals("14:32", ConversationTimelinePolicy.formatCallMetadata("14:32", 0, CallHistoryRecordPolicy.DIR_INCOMING, "No answer"))
    }
}
