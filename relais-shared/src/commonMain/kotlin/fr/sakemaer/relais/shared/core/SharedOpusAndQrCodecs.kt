package fr.sakemaer.relais.shared.core

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import io.github.jaredmdobson.concentus.OpusApplication
import io.github.jaredmdobson.concentus.OpusDecoder
import io.github.jaredmdobson.concentus.OpusEncoder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

object SharedQrCodec {

    data class QrMatrix(
        val width: Int,
        val height: Int,
        val bits: BooleanArray,
    ) {
        fun get(x: Int, y: Int): Boolean = bits[y * width + x]
    }

    fun encodeMatrix(payload: String, sizePx: Int = 512): QrMatrix? {
        if (payload.isBlank()) return null
        return runCatching {
            val hints = mapOf(
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 2,
                EncodeHintType.CHARACTER_SET to "UTF-8",
            )
            val m = MultiFormatWriter().encode(payload, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val bits = BooleanArray(m.width * m.height)
            for (y in 0 until m.height) {
                for (x in 0 until m.width) {
                    bits[y * m.width + x] = m.get(x, y)
                }
            }
            QrMatrix(m.width, m.height, bits)
        }.getOrNull()
    }
}

object SharedOpusCodec {

    private const val MAX_PACKET_BYTES = 1500

    class StreamEncoder(
        sampleRateHz: Int = 48_000,
        channels: Int = 1,
        bitrateBps: Int = 24_000,
    ) {
        private val ch = channels.coerceIn(1, 2)
        private val encoder = OpusEncoder(sampleRateHz, ch, OpusApplication.OPUS_APPLICATION_VOIP).apply {
            bitrate = bitrateBps
        }
        val frameSamplesPerChannel: Int = sampleRateHz / 50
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
        sampleRateHz: Int = 48_000,
        channels: Int = 1,
    ) {
        private val ch = channels.coerceIn(1, 2)
        private val decoder = OpusDecoder(sampleRateHz, ch)
        private val maxFrameSamples = (sampleRateHz / 1000) * 120 * ch
        private val pcmShorts = ShortArray(maxFrameSamples)

        fun decodePacketToMonoPcm16(packet: ByteArray): ByteArray? {
            if (packet.isEmpty()) return null
            return runCatching {
                val decoded = decoder.decode(packet, 0, packet.size, pcmShorts, 0, maxFrameSamples / ch, false)
                if (decoded <= 0) return@runCatching null
                val out = ByteArray(decoded * 2)
                val outBb = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until decoded) {
                    val sample = if (ch == 1) pcmShorts[i] else ((pcmShorts[i * 2].toInt() + pcmShorts[i * 2 + 1].toInt()) / 2).toShort()
                    outBb.putShort(sample)
                }
                out
            }.getOrNull()
        }
    }

    fun encodeAllPcm16(
        pcmBytes: ByteArray,
        sampleRateHz: Int = 48_000,
        bitrateBps: Int = 24_000,
    ): List<ByteArray> {
        val enc = StreamEncoder(sampleRateHz, 1, bitrateBps)
        val frameBytes = enc.frameSamplesPerChannel * 2
        val out = ArrayList<ByteArray>()
        var off = 0
        while (off + frameBytes <= pcmBytes.size) {
            enc.encodePcm16Frame(pcmBytes.copyOfRange(off, off + frameBytes))?.let(out::add)
            off += frameBytes
        }
        return out
    }

    fun decodeAllToMonoPcm16(packets: List<ByteArray>, sampleRateHz: Int = 48_000, channels: Int = 1): ByteArray? {
        if (packets.isEmpty()) return null
        val dec = StreamDecoder(sampleRateHz, channels)
        val baos = ByteArrayOutputStream()
        for (pkt in packets) {
            dec.decodePacketToMonoPcm16(pkt)?.let { baos.write(it) }
        }
        return baos.toByteArray().takeIf { it.isNotEmpty() }
    }
}

object SharedOggOpusCodec {

    data class DemuxedOggOpus(
        val packets: List<ByteArray>,
        val channels: Int = 1,
        val preSkip: Int = 0,
        val inputSampleRateHz: Int = 48_000,
    )

    private const val SERIAL = 0x424C4B4F
    private val OGG_MAGIC = byteArrayOf('O'.code.toByte(), 'g'.code.toByte(), 'g'.code.toByte(), 'S'.code.toByte())
    private val OPUS_HEAD = "OpusHead".toByteArray(Charsets.US_ASCII)
    private val OPUS_TAGS = "OpusTags".toByteArray(Charsets.US_ASCII)

    private val CRC_TABLE: IntArray = IntArray(256).apply {
        for (i in 0 until 256) {
            var r = i shl 24
            repeat(8) { r = if ((r and Int.MIN_VALUE) != 0) (r shl 1) xor 0x04C11DB7 else r shl 1 }
            this[i] = r
        }
    }

    fun mux(opusPackets: List<ByteArray>, inputSampleRateHz: Int = 48_000, channels: Int = 1, preSkip: Int = 312): ByteArray {
        val out = ByteArrayOutputStream()
        var seq = 0
        val head = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(OPUS_HEAD); put(1); put(channels.coerceIn(1, 2).toByte()); putShort(preSkip.toShort())
            putInt(inputSampleRateHz); putShort(0); put(0)
        }.array()
        writePage(out, 0x02, 0L, seq++, listOf(head))
        val vendor = "Relais".toByteArray(Charsets.UTF_8)
        val tags = ByteBuffer.allocate(16 + vendor.size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(OPUS_TAGS); putInt(vendor.size); put(vendor); putInt(0)
        }.array()
        writePage(out, 0x00, 0L, seq++, listOf(tags))
        if (opusPackets.isNotEmpty()) {
            writePage(out, 0x04, opusPackets.size.toLong() * 960L, seq, opusPackets)
        }
        return out.toByteArray()
    }

    fun demux(oggBytes: ByteArray): DemuxedOggOpus? {
        if (oggBytes.size < 27 || !oggBytes.copyOfRange(0, 4).contentEquals(OGG_MAGIC)) return null
        val packets = ArrayList<ByteArray>()
        var current = ByteArrayOutputStream()
        var pos = 0
        var channels = 1
        var preSkip = 0
        var sr = 48_000
        while (pos + 27 <= oggBytes.size && oggBytes.copyOfRange(pos, pos + 4).contentEquals(OGG_MAGIC)) {
            val segCount = oggBytes[pos + 26].toInt() and 0xFF
            val bodyStart = pos + 27 + segCount
            if (bodyStart > oggBytes.size) break
            var cur = bodyStart
            for (i in 0 until segCount) {
                val segLen = oggBytes[pos + 27 + i].toInt() and 0xFF
                if (cur + segLen > oggBytes.size) break
                current.write(oggBytes, cur, segLen)
                cur += segLen
                if (segLen < 255) {
                    val pkt = current.toByteArray()
                    current = ByteArrayOutputStream()
                    if (pkt.size >= 19 && pkt.copyOfRange(0, 8).contentEquals(OPUS_HEAD)) {
                        val bb = ByteBuffer.wrap(pkt).order(ByteOrder.LITTLE_ENDIAN)
                        channels = (bb.get(9).toInt() and 0xFF).coerceIn(1, 2)
                        preSkip = bb.getShort(10).toInt() and 0xFFFF
                        sr = bb.getInt(12)
                    } else if (!(pkt.size >= 8 && pkt.copyOfRange(0, 8).contentEquals(OPUS_TAGS))) {
                        if (pkt.isNotEmpty()) packets.add(pkt)
                    }
                }
            }
            pos = cur
        }
        return DemuxedOggOpus(packets, channels, preSkip, sr)
    }

    private fun writePage(out: ByteArrayOutputStream, headerType: Int, granule: Long, seq: Int, packets: List<ByteArray>) {
        val segs = ArrayList<Byte>()
        val body = ByteArrayOutputStream()
        for (p in packets) {
            var rem = p.size
            while (rem >= 255) { segs.add(255.toByte()); rem -= 255 }
            segs.add(rem.toByte())
            body.write(p)
        }
        val hdr = ByteBuffer.allocate(27 + segs.size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(OGG_MAGIC); put(0); put(headerType.toByte()); putLong(granule); putInt(SERIAL); putInt(seq); putInt(0)
            put(segs.size.toByte()); segs.forEach { put(it) }
        }.array()
        val bodyBytes = body.toByteArray()
        var crc = 0
        for (b in hdr) crc = (crc shl 8) xor CRC_TABLE[((crc ushr 24) xor (b.toInt() and 0xFF)) and 0xFF]
        for (b in bodyBytes) crc = (crc shl 8) xor CRC_TABLE[((crc ushr 24) xor (b.toInt() and 0xFF)) and 0xFF]
        ByteBuffer.wrap(hdr, 22, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(crc)
        out.write(hdr)
        out.write(bodyBytes)
    }
}
