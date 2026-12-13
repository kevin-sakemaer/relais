package fr.sakemaer.relais.reticulum.audio

import fr.sakemaer.relais.reticulum.media.OggOpusContainer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sin

class ConcentusOpusCodecTest {

    @Test
    fun concentusEncodesPcmAndRoundTripsThroughOggOpusContainer() {
        val sampleRate = 48_000
        val numFrames = 10 // 200 ms
        val samplesPerFrame = sampleRate / 50
        val totalSamples = numFrames * samplesPerFrame
        val pcmBytes = ByteArray(totalSamples * 2)
        val bb = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until totalSamples) {
            val sample = (sin(2.0 * Math.PI * 440.0 * i / sampleRate) * 12000.0).toInt().toShort()
            bb.putShort(sample)
        }

        val packets = ConcentusOpusCodec.encodeAllPcm16(pcmBytes, sampleRate, 1, 24_000)
        assertEquals(numFrames, packets.size)
        assertTrue(packets.all { it.isNotEmpty() })

        val ogg = OggOpusContainer.mux(packets, inputSampleRateHz = sampleRate, channels = 1)
        assertTrue(OggOpusContainer.isOggContainer(ogg))

        val demuxed = OggOpusContainer.demux(ogg)
        assertNotNull(demuxed)
        assertEquals(numFrames, demuxed!!.size)

        val decodedPcm = ConcentusOpusCodec.decodeAllPacketsToMonoPcm16(demuxed, sampleRate, 1)
        assertNotNull(decodedPcm)
        assertEquals(pcmBytes.size, decodedPcm!!.size)
    }
}
