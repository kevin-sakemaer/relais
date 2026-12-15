package fr.sakemaer.relais.desktop

import fr.sakemaer.relais.desktop.audio.DesktopAudioPipeline
import fr.sakemaer.relais.desktop.audio.DesktopCallRinger
import fr.sakemaer.relais.reticulum.audio.ConcentusOpusCodec
import fr.sakemaer.relais.reticulum.lxst.LxstConstants
import fr.sakemaer.relais.reticulum.lxst.LxstPcmConverter
import fr.sakemaer.relais.reticulum.lxst.OpusFrameRepacker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.sin

class DesktopAudioPipelineTest {

    private fun generateSinePcm16(sampleRate: Int, durationMs: Int, freqHz: Double = 440.0): ByteArray {
        val samples = (sampleRate * durationMs) / 1000
        val out = ByteArray(samples * 2)
        val bb = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until samples) {
            val v = (sin(2.0 * PI * freqHz * i / sampleRate) * 12_000.0).toInt().toShort()
            bb.putShort(v)
        }
        return out
    }

    @Test
    fun decodesCode0AndCode3MultiFrameOpusPacketsWithTocIntact() {
        val enc = ConcentusOpusCodec.StreamEncoder(48_000, 1, 24_000)
        val dec = ConcentusOpusCodec.StreamDecoder(48_000, 1)
        val repacker = OpusFrameRepacker.Repacker(targetFrameMs = 60)

        val pcm20 = generateSinePcm16(48_000, 20)
        val pkt1 = enc.encodePcm16Frame(pcm20)!!
        val pkt2 = enc.encodePcm16Frame(pcm20)!!
        val pkt3 = enc.encodePcm16Frame(pcm20)!!

        // Single 20 ms Code 0 packet decodes cleanly to 1920 bytes of PCM.
        val decoded20 = DesktopAudioPipeline.decodeInboundAudioToMonoPcm16(LxstConstants.CODEC_OPUS, pkt1, dec)
        assertNotNull(decoded20)
        assertEquals(1920, decoded20!!.size)

        // 60 ms Code 3 VBR packet (Android MQ/HQ/SHQ) MUST decode to 5760 bytes with non-zero audio.
        assertEquals(emptyList<ByteArray>(), repacker.push(pkt1))
        assertEquals(emptyList<ByteArray>(), repacker.push(pkt2))
        val packed60 = repacker.push(pkt3).single()
        val decoded60 = DesktopAudioPipeline.decodeInboundAudioToMonoPcm16(LxstConstants.CODEC_OPUS, packed60, dec)
        assertNotNull("Code 3 60ms packet must decode directly without stripping TOC", decoded60)
        assertEquals(5760, decoded60!!.size)
        val peak = ByteBuffer.wrap(decoded60).order(ByteOrder.LITTLE_ENDIAN).let { bb ->
            var maxAbs = 0
            while (bb.remaining() >= 2) maxAbs = maxOf(maxAbs, kotlin.math.abs(bb.short.toInt()))
            maxAbs
        }
        assertTrue("Decoded Opus audio must be audible (peak=$peak)", peak > 500)
    }

    @Test
    fun decodesLxstRawAndAssemblesPartialMicReadsAndGeneratesValidRingBurst() {
        val dec = ConcentusOpusCodec.StreamDecoder(48_000, 1)
        // LXST RAW header: bitdepth=1 (float32), channels=1 -> (1 shl 6) or 0 = 0x40
        val rawFrame = ByteBuffer.allocate(1 + 4 * 4).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(0x40.toByte())
            putFloat(0.5f)
            putFloat(-0.5f)
            putFloat(0.25f)
            putFloat(0.0f)
        }.array()
        val rawPcm = DesktopAudioPipeline.decodeInboundAudioToMonoPcm16(LxstConstants.CODEC_RAW, rawFrame, dec)
        assertNotNull(rawPcm)
        assertEquals(8, rawPcm!!.size)

        val stereo = LxstPcmConverter.monoPcm16ToStereo(rawPcm)
        assertEquals(16, stereo.size)

        // Partial mic reads must be assembled into a complete frame instead of dropped.
        val source = ByteArray(100) { (it + 1).toByte() }
        var pos = 0
        val dest = ByteArray(100)
        val running = AtomicBoolean(true)
        val ok = DesktopAudioPipeline.readExactFrame(
            readFn = { buf, off, len ->
                val chunk = minOf(30, len, source.size - pos)
                System.arraycopy(source, pos, buf, off, chunk)
                pos += chunk
                chunk
            },
            buf = dest,
            isRunning = running,
        )
        assertTrue(ok)
        assertEquals(source.toList(), dest.toList())

        val ringPcm = DesktopCallRinger.synthesizeRingBurstPcm16()
        assertEquals(48_000 * 2 * 900 / 1000, ringPcm.size)
        assertFalse(ringPcm.all { it == 0.toByte() })
    }
}
