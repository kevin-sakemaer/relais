package fr.sakemaer.relais.reticulum.audio

import io.github.jaredmdobson.concentus.OpusApplication
import io.github.jaredmdobson.concentus.OpusDecoder
import io.github.jaredmdobson.concentus.OpusEncoder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Java Concentus Opus encoder/decoder fallback for Android 8–9 (API 26–28)
 * where platform `MediaCodec("audio/opus")` encoder is unavailable.
 */
object ConcentusOpusCodec {

    private const val MAX_PACKET_BYTES = 1500

    class StreamEncoder(
        private val sampleRateHz: Int = 48_000,
        private val channels: Int = 1,
        private val bitrateBps: Int = 24_000,
    ) {
        private val ch = channels.coerceIn(1, 2)
        private val encoder = OpusEncoder(sampleRateHz, ch, OpusApplication.OPUS_APPLICATION_VOIP).apply {
            bitrate = bitrateBps
        }
        private val frameSamplesPerChannel = sampleRateHz / 50 // 20 ms
        private val outBuf = ByteArray(MAX_PACKET_BYTES)

        fun encodePcm16Frame(pcmBytes: ByteArray): ByteArray? {
            val expectedBytes = frameSamplesPerChannel * ch * 2
            if (pcmBytes.size < expectedBytes) return null
            val shorts = ShortArray(frameSamplesPerChannel * ch)
            ByteBuffer.wrap(pcmBytes, 0, expectedBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shorts)
            return runCatching {
                val len = encoder.encode(shorts, 0, frameSamplesPerChannel, outBuf, 0, outBuf.size)
                if (len > 0) outBuf.copyOf(len) else null
            }.getOrNull()
        }
    }

    class StreamDecoder(
        private val sampleRateHz: Int = 48_000,
        private val channels: Int = 1,
    ) {
        private val ch = channels.coerceIn(1, 2)
        private val decoder = OpusDecoder(sampleRateHz, ch)
        private val maxFrameSamples = (sampleRateHz / 1000) * 120 * ch // up to 120 ms
        private val pcmShorts = ShortArray(maxFrameSamples)

        fun decodePacketToMonoPcm16(packet: ByteArray): ByteArray? {
            if (packet.isEmpty()) return null
            return runCatching {
                val decodedPerCh = decoder.decode(packet, 0, packet.size, pcmShorts, 0, maxFrameSamples / ch, false)
                if (decodedPerCh <= 0) return@runCatching null
                val out = ByteArray(decodedPerCh * 2)
                val outBb = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
                if (ch == 1) {
                    for (i in 0 until decodedPerCh) {
                        outBb.putShort(pcmShorts[i])
                    }
                } else {
                    for (i in 0 until decodedPerCh) {
                        val avg = ((pcmShorts[i * 2].toInt() + pcmShorts[i * 2 + 1].toInt()) / 2).toShort()
                        outBb.putShort(avg)
                    }
                }
                out
            }.getOrNull()
        }
    }

    fun encodeAllPcm16(
        pcmBytes: ByteArray,
        sampleRateHz: Int = 48_000,
        channels: Int = 1,
        bitrateBps: Int = 24_000,
    ): List<ByteArray> {
        val frameBytes = (sampleRateHz / 50) * channels.coerceIn(1, 2) * 2
        if (pcmBytes.size < frameBytes) return emptyList()
        val enc = StreamEncoder(sampleRateHz, channels, bitrateBps)
        val packets = ArrayList<ByteArray>()
        var offset = 0
        while (offset + frameBytes <= pcmBytes.size) {
            val chunk = pcmBytes.copyOfRange(offset, offset + frameBytes)
            enc.encodePcm16Frame(chunk)?.let { packets.add(it) }
            offset += frameBytes
        }
        return packets
    }

    fun decodeAllPacketsToMonoPcm16(
        packets: List<ByteArray>,
        sampleRateHz: Int = 48_000,
        channels: Int = 1,
    ): ByteArray? {
        if (packets.isEmpty()) return null
        val dec = StreamDecoder(sampleRateHz, channels)
        val out = ByteArrayOutputStream()
        for (pkt in packets) {
            val pcm = dec.decodePacketToMonoPcm16(pkt) ?: continue
            out.write(pcm)
        }
        return out.toByteArray().takeIf { it.isNotEmpty() }
    }
}
