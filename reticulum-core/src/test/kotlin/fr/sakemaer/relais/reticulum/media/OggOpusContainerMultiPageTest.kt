package fr.sakemaer.relais.reticulum.media

import fr.sakemaer.relais.reticulum.audio.ConcentusOpusCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OggOpusContainerMultiPageTest {

    @Test
    fun multiPageOggOpusRoundTripsVoiceNotesExceedingSinglePageCap() {
        val sampleRate = 48_000
        // 60 frames = 1.2s (> 25 packets per page -> spans multiple Ogg pages)
        val frameSamples = sampleRate / 50
        val pcm = ByteArray(60 * frameSamples * 2) { (it and 0x1F).toByte() }
        val packets = ConcentusOpusCodec.encodeAllPcm16(pcm, sampleRate, 1, 24_000)
        assertEquals(60, packets.size)

        val ogg = OggOpusContainer.mux(packets, inputSampleRateHz = sampleRate, channels = 1)
        assertTrue(OggOpusContainer.isOggContainer(ogg))

        // Count OggS capture patterns: 1 (OpusHead) + 1 (OpusTags) + ceil(60/25)=3 audio pages = 5
        var oggPages = 0
        for (i in 0..(ogg.size - 4)) {
            if (ogg[i] == 'O'.code.toByte() &&
                ogg[i + 1] == 'g'.code.toByte() &&
                ogg[i + 2] == 'g'.code.toByte() &&
                ogg[i + 3] == 'S'.code.toByte()
            ) {
                oggPages++
            }
        }
        assertTrue("Expected multi-page Ogg stream (>= 5 pages), got $oggPages", oggPages >= 5)

        val info = OggOpusContainer.demuxWithInfo(ogg)
        assertNotNull(info)
        assertEquals(60, info!!.packets.size)
        assertEquals(1, info.channels)
        assertEquals(sampleRate, info.inputSampleRateHz)
        assertNotNull(ConcentusOpusCodec.decodeAllPacketsToMonoPcm16(info.packets, sampleRate, info.channels))
    }
}
