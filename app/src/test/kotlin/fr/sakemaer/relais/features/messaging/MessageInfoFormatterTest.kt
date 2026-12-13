package fr.sakemaer.relais.features.messaging

import fr.sakemaer.relais.features.messaging.domain.model.MessageDeliveryStatus
import fr.sakemaer.relais.features.messaging.presentation.DeliveryTimestampDisplay
import fr.sakemaer.relais.features.messaging.presentation.formatMediaDurationMs
import fr.sakemaer.relais.features.messaging.presentation.formatMediaSizeBytes
import fr.sakemaer.relais.features.messaging.presentation.resolveOutgoingDeliveryDisplay
import org.junit.Assert.assertEquals
import org.junit.Test

class MessageInfoFormatterTest {

    @Test
    fun resolveOutgoingDeliveryDisplayHandlesTimestampsAndStates() {
        assertEquals(
            DeliveryTimestampDisplay.TIMESTAMP,
            resolveOutgoingDeliveryDisplay(MessageDeliveryStatus.DELIVERED, 1_700_000_000_000L),
        )
        assertEquals(
            DeliveryTimestampDisplay.CONFIRMED_NO_TIME,
            resolveOutgoingDeliveryDisplay(MessageDeliveryStatus.DELIVERED, 0L),
        )
        assertEquals(
            DeliveryTimestampDisplay.TIMESTAMP,
            resolveOutgoingDeliveryDisplay(MessageDeliveryStatus.SENT_RELAY, 1_700_000_000_000L),
        )
        assertEquals(
            DeliveryTimestampDisplay.PENDING,
            resolveOutgoingDeliveryDisplay(MessageDeliveryStatus.SENDING, 0L),
        )
        assertEquals(
            DeliveryTimestampDisplay.PENDING,
            resolveOutgoingDeliveryDisplay(MessageDeliveryStatus.QUEUED_WAITING_ONLINE, 0L),
        )
        assertEquals(
            DeliveryTimestampDisplay.FAILED,
            resolveOutgoingDeliveryDisplay(MessageDeliveryStatus.FAILED, 0L),
        )
    }

    @Test
    fun mediaSizeAndDurationFormattersWorkCleanly() {
        assertEquals("", formatMediaSizeBytes(0L))
        assertEquals("512 B", formatMediaSizeBytes(512L))
        assertEquals("12 KB", formatMediaSizeBytes(12_400L))
        assertEquals("2.5 MB", formatMediaSizeBytes(2_621_440L))

        assertEquals("", formatMediaDurationMs(0L))
        assertEquals("0:09", formatMediaDurationMs(9_000L))
        assertEquals("2:05", formatMediaDurationMs(125_000L))
    }
}
