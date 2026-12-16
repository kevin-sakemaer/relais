package fr.sakemaer.relais.features.media

import fr.sakemaer.relais.data.db.DeliveryState
import fr.sakemaer.relais.data.db.MessageKind
import fr.sakemaer.relais.data.db.MessageRow
import fr.sakemaer.relais.data.db.ConversationType
import fr.sakemaer.relais.features.media.data.RelaisMediaHelper
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundAttachmentClassifier
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.service.RelaisStreamingOutboundHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class AndroidStreamingMediaTest {

    @Test
    fun spaceCheckStreamingThresholdAndSpooledClassificationWorkCorrectly() {
        val dir = Files.createTempDirectory("relais_and_stream_").toFile()
        try {
            assertTrue(RelaisMediaHelper.hasSufficientSpace(dir, 1024L, minHeadroomBytes = 1024L))
            assertFalse(RelaisMediaHelper.hasSufficientSpace(dir, Long.MAX_VALUE / 2, minHeadroomBytes = 1024L))

            val smallText = MessageRow("h1", "c1", ConversationType.DIRECT, "c1", true, "hi", MessageKind.TEXT, DeliveryState.SENDING, timestampMs = 0L)
            assertFalse(RelaisStreamingOutboundHelper.shouldStreamMessage(smallText))

            val largeVid = MessageRow("h2", "c1", ConversationType.DIRECT, "c1", true, "", MessageKind.VIDEO, DeliveryState.SENDING, attachmentPath = "v1.bin", attachmentSizeBytes = 10_000_000L, timestampMs = 0L)
            assertTrue(RelaisStreamingOutboundHelper.shouldStreamMessage(largeVid))

            val decoded = LxmfAttachmentsCodec.DecodedAttachments(
                files = listOf(LxmfAttachmentsCodec.FileAttachment("archive.zip", ByteArray(0), "/tmp/zip.bin", 300_000_000L, byteArrayOf(0x50, 0x4B, 0x03, 0x04))),
            )
            val att = InboundAttachmentClassifier.buildAttachmentData(decoded)
            assertEquals("FILE", att?.kind)
            assertEquals("/tmp/zip.bin", att?.spooledFilePath)
            assertEquals(300_000_000L, att?.byteSize)
        } finally {
            dir.deleteRecursively()
        }
    }
}
