package fr.sakemaer.relais.features.messaging.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReplySwipePolicyTest {

    @Test
    fun incomingMessagesSwipeRightOnlyAndTriggerAtThreshold() {
        assertEquals(0f, ReplySwipePolicy.clampOffsetPx(outgoing = false, rawOffsetPx = -40f, maxOffsetPx = 150f))
        assertEquals(90f, ReplySwipePolicy.clampOffsetPx(outgoing = false, rawOffsetPx = 90f, maxOffsetPx = 150f))
        assertEquals(150f, ReplySwipePolicy.clampOffsetPx(outgoing = false, rawOffsetPx = 220f, maxOffsetPx = 150f))

        assertFalse(ReplySwipePolicy.shouldTriggerReply(outgoing = false, offsetPx = 111f, triggerThresholdPx = 112f))
        assertTrue(ReplySwipePolicy.shouldTriggerReply(outgoing = false, offsetPx = 112f, triggerThresholdPx = 112f))
        assertFalse(ReplySwipePolicy.shouldTriggerReply(outgoing = false, offsetPx = -120f, triggerThresholdPx = 112f))
    }

    @Test
    fun outgoingMessagesSwipeLeftOnlyForSelfReplyAndProgressClampsCleanly() {
        assertEquals(0f, ReplySwipePolicy.clampOffsetPx(outgoing = true, rawOffsetPx = 45f, maxOffsetPx = 150f))
        assertEquals(-80f, ReplySwipePolicy.clampOffsetPx(outgoing = true, rawOffsetPx = -80f, maxOffsetPx = 150f))
        assertEquals(-150f, ReplySwipePolicy.clampOffsetPx(outgoing = true, rawOffsetPx = -240f, maxOffsetPx = 150f))

        assertFalse(ReplySwipePolicy.shouldTriggerReply(outgoing = true, offsetPx = -111f, triggerThresholdPx = 112f))
        assertTrue(ReplySwipePolicy.shouldTriggerReply(outgoing = true, offsetPx = -112f, triggerThresholdPx = 112f))
        assertFalse(ReplySwipePolicy.shouldTriggerReply(outgoing = true, offsetPx = 120f, triggerThresholdPx = 112f))

        assertEquals(0f, ReplySwipePolicy.progress(50f, 0f))
        assertEquals(0.5f, ReplySwipePolicy.progress(-50f, 100f))
        assertEquals(1f, ReplySwipePolicy.progress(140f, 100f))
    }
}
