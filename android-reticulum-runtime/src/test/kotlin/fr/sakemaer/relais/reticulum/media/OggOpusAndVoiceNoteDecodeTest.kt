package fr.sakemaer.relais.reticulum.media

import fr.sakemaer.relais.reticulum.audio.ConcentusOpusCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sin

class OggOpusAndVoiceNoteDecodeTest {

    @Test
    fun oggOpusDemuxWithInfo_readsChannelsPreSkipAndSampleRate() {
        val sr = 48_000
        val samplesPerFrame = sr / 50
        val totalSamples = 8 * samplesPerFrame
        val pcmMono = ByteArray(totalSamples * 2)
        val bb = ByteBuffer.wrap(pcmMono).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until totalSamples) {
            bb.putShort((sin(2.0 * Math.PI * 520.0 * i / sr) * 9000.0).toInt().toShort())
        }
        val packets = ConcentusOpusCodec.encodeAllPcm16(pcmMono, sr, 1, 24_000)
        val ogg = OggOpusContainer.mux(packets, inputSampleRateHz = 16_000, channels = 1, preSkip = 312)

        val info = OggOpusContainer.demuxWithInfo(ogg)
        assertNotNull(info)
        assertEquals(1, info!!.channels)
        assertEquals(312, info.preSkip)
        assertEquals(16_000, info.inputSampleRateHz)
        assertEquals(packets.size, info.packets.size)

        val decoded = OpusVoiceNoteCodec.decodeToPcm16(LxmfAttachmentsCodec.AUDIO_MODE_OPUS, ogg)
        assertNotNull(decoded)
        assertEquals(48_000, decoded!!.first)
        assertEquals(pcmMono.size - 312 * 2, decoded.second.size)

        val estMs = OpusVoiceNoteCodec.estimateDurationMs(LxmfAttachmentsCodec.AUDIO_MODE_OPUS, ogg)
        assertTrue("Expected positive duration, got $estMs", estMs in 140L..170L)
    }

    @Test
    fun stereoSidebandOggOpus_decodesCleanlyAndUnsupportedCodec2ReturnsNull() {
        val sr = 48_000
        val frames = 5
        val frameSamples = sr / 50
        val stereoPcm = ByteArray(frames * frameSamples * 2 * 2)
        val bb = ByteBuffer.wrap(stereoPcm).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames * frameSamples) {
            val s = (sin(2.0 * Math.PI * 330.0 * i / sr) * 8000.0).toInt().toShort()
            bb.putShort(s)
            bb.putShort(s)
        }
        val stereoPackets = ConcentusOpusCodec.encodeAllPcm16(stereoPcm, sr, channels = 2, bitrateBps = 32_000)
        val stereoOgg = OggOpusContainer.mux(stereoPackets, inputSampleRateHz = 48_000, channels = 2, preSkip = 0)

        val info = OggOpusContainer.demuxWithInfo(stereoOgg)
        assertNotNull(info)
        assertEquals(2, info!!.channels)

        val decoded = OpusVoiceNoteCodec.decodeToPcm16(0x16, stereoOgg)
        assertNotNull(decoded)
        assertEquals(frames * frameSamples * 2, decoded!!.second.size)

        // Codec2 or unknown custom non-Opus payload must NEVER return raw encrypted/compressed static
        assertNull(OpusVoiceNoteCodec.decodeToPcm16(0x04, ByteArray(128) { 0x55 }))
        assertNull(OpusVoiceNoteCodec.decodeToPcm16(0xFF, "NOT_AUDIO".encodeToByteArray()))
        assertEquals(0L, OpusVoiceNoteCodec.estimateDurationMs(0x04, ByteArray(128) { 0x55 }))
    }
}
