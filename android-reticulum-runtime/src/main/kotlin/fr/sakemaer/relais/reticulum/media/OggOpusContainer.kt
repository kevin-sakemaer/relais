package fr.sakemaer.relais.reticulum.media

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin RFC 7845 Ogg/Opus container muxer and demuxer for LXMF voice notes (`AM_OPUS_OGG = 0x10`).
 */
object OggOpusContainer {

    data class DemuxedOggOpus(
        val packets: List<ByteArray>,
        val channels: Int = 1,
        val preSkip: Int = 0,
        val inputSampleRateHz: Int = 48_000,
    )

    private const val SERIAL = 0x424C4B4F // 'BLKO'
    private const val MAX_PACKETS_PER_PAGE = 25
    private const val MAX_LACING_PER_PAGE = 240

    private val OGG_MAGIC = byteArrayOf('O'.code.toByte(), 'g'.code.toByte(), 'g'.code.toByte(), 'S'.code.toByte())
    private val OPUS_HEAD_MAGIC = "OpusHead".toByteArray(Charsets.US_ASCII)
    private val OPUS_TAGS_MAGIC = "OpusTags".toByteArray(Charsets.US_ASCII)

    private val CRC_TABLE: IntArray = IntArray(256).apply {
        for (i in 0 until 256) {
            var r = i shl 24
            for (bit in 0 until 8) {
                r = if ((r and Int.MIN_VALUE) != 0) (r shl 1) xor 0x04C11DB7 else r shl 1
            }
            this[i] = r
        }
    }

    fun isOggContainer(bytes: ByteArray): Boolean =
        bytes.size >= 4 &&
            bytes[0] == OGG_MAGIC[0] &&
            bytes[1] == OGG_MAGIC[1] &&
            bytes[2] == OGG_MAGIC[2] &&
            bytes[3] == OGG_MAGIC[3]

    fun mux(
        opusPackets: List<ByteArray>,
        inputSampleRateHz: Int = 48_000,
        channels: Int = 1,
        preSkip: Int = 312,
    ): ByteArray {
        val out = ByteArrayOutputStream(opusPackets.sumOf { it.size } + 512)
        var pageSeq = 0

        val opusHead = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(OPUS_HEAD_MAGIC)
            put(1)
            put(channels.coerceIn(1, 2).toByte())
            putShort(preSkip.toShort())
            putInt(inputSampleRateHz)
            putShort(0)
            put(0)
        }.array()
        writePage(out, 0x02, 0L, SERIAL, pageSeq++, listOf(opusHead))

        val vendor = "Relais".toByteArray(Charsets.UTF_8)
        val opusTags = ByteBuffer.allocate(8 + 4 + vendor.size + 4).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(OPUS_TAGS_MAGIC)
            putInt(vendor.size)
            put(vendor)
            putInt(0)
        }.array()
        writePage(out, 0x00, 0L, SERIAL, pageSeq++, listOf(opusTags))

        if (opusPackets.isNotEmpty()) {
            var granule = 0L
            val batch = ArrayList<ByteArray>(MAX_PACKETS_PER_PAGE)
            var batchLacingCount = 0
            for (pkt in opusPackets) {
                if (pkt.isEmpty()) continue
                val segs = (pkt.size / 255) + 1
                if (batch.isNotEmpty() &&
                    (batch.size >= MAX_PACKETS_PER_PAGE || batchLacingCount + segs > MAX_LACING_PER_PAGE)
                ) {
                    writePage(out, 0x00, granule, SERIAL, pageSeq++, batch)
                    batch.clear()
                    batchLacingCount = 0
                }
                batch.add(pkt)
                batchLacingCount += segs
                granule += opusPacketDurationSamples48k(pkt)
            }
            if (batch.isNotEmpty()) {
                writePage(out, 0x04, granule, SERIAL, pageSeq, batch)
            }
        }
        return out.toByteArray()
    }

    fun demux(oggBytes: ByteArray): List<ByteArray>? = demuxWithInfo(oggBytes)?.packets

    fun demuxWithInfo(oggBytes: ByteArray): DemuxedOggOpus? {
        if (!isOggContainer(oggBytes)) return null
        val packets = ArrayList<ByteArray>()
        var currentPkt = ByteArrayOutputStream()
        var pos = 0
        var channels = 1
        var preSkip = 0
        var inputSampleRateHz = 48_000

        while (pos + 27 <= oggBytes.size) {
            if (oggBytes[pos] != OGG_MAGIC[0] ||
                oggBytes[pos + 1] != OGG_MAGIC[1] ||
                oggBytes[pos + 2] != OGG_MAGIC[2] ||
                oggBytes[pos + 3] != OGG_MAGIC[3]
            ) break
            val numSegments = oggBytes[pos + 26].toInt() and 0xFF
            val tableStart = pos + 27
            val bodyStart = tableStart + numSegments
            if (bodyStart > oggBytes.size) break

            var cursor = bodyStart
            for (s in 0 until numSegments) {
                val segLen = oggBytes[tableStart + s].toInt() and 0xFF
                if (cursor + segLen > oggBytes.size) {
                    return packets.takeIf { it.isNotEmpty() }?.let {
                        DemuxedOggOpus(it, channels, preSkip, inputSampleRateHz)
                    }
                }
                if (segLen > 0) currentPkt.write(oggBytes, cursor, segLen)
                cursor += segLen
                if (segLen < 255) {
                    val finished = currentPkt.toByteArray()
                    currentPkt = ByteArrayOutputStream()
                    if (finished.isNotEmpty()) {
                        if (isOpusHeadPacket(finished)) {
                            if (finished.size >= 19) {
                                channels = (finished[9].toInt() and 0xFF).coerceIn(1, 2)
                                preSkip = ByteBuffer.wrap(finished, 10, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
                                inputSampleRateHz = ByteBuffer.wrap(finished, 12, 4).order(ByteOrder.LITTLE_ENDIAN).int
                            }
                        } else if (!isOpusTagsPacket(finished)) {
                            packets.add(finished)
                        }
                    }
                }
            }
            pos = cursor
        }
        return packets.takeIf { it.isNotEmpty() }?.let {
            DemuxedOggOpus(it, channels, preSkip, inputSampleRateHz)
        }
    }

    private fun isOpusHeadPacket(pkt: ByteArray): Boolean =
        pkt.size >= 8 && OPUS_HEAD_MAGIC.indices.all { pkt[it] == OPUS_HEAD_MAGIC[it] }

    private fun isOpusTagsPacket(pkt: ByteArray): Boolean =
        pkt.size >= 8 && OPUS_TAGS_MAGIC.indices.all { pkt[it] == OPUS_TAGS_MAGIC[it] }

    fun opusPacketDurationSamples48k(pkt: ByteArray): Long {
        if (pkt.isEmpty()) return 960L
        val toc = pkt[0].toInt() and 0xFF
        val config = (toc ushr 3) and 0x1F
        val code = toc and 0x03
        val frameSamples = when {
            config <= 11 -> when (config and 0x03) {
                0 -> 480L; 1 -> 960L; 2 -> 1920L; else -> 2880L
            }
            config <= 15 -> if ((config and 0x01) == 0) 480L else 960L
            else -> when (config and 0x03) {
                0 -> 120L; 1 -> 240L; 2 -> 480L; else -> 960L
            }
        }
        val frameCount = when (code) {
            0 -> 1; 1, 2 -> 2; else -> if (pkt.size >= 2) (pkt[1].toInt() and 0x3F).coerceAtLeast(1) else 1
        }
        return frameSamples * frameCount
    }

    private fun writePage(
        out: ByteArrayOutputStream,
        headerTypeFlags: Int,
        granulePosition: Long,
        serial: Int,
        pageSeq: Int,
        packets: List<ByteArray>,
    ) {
        val lacing = ByteArrayOutputStream()
        val body = ByteArrayOutputStream()
        for (pkt in packets) {
            var remaining = pkt.size
            while (remaining >= 255) {
                lacing.write(255)
                remaining -= 255
            }
            lacing.write(remaining)
            body.write(pkt)
        }
        val lacingBytes = lacing.toByteArray()
        val bodyBytes = body.toByteArray()
        val page = ByteArray(27 + lacingBytes.size + bodyBytes.size)
        val bb = ByteBuffer.wrap(page).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(OGG_MAGIC)
        bb.put(0)
        bb.put(headerTypeFlags.toByte())
        bb.putLong(granulePosition)
        bb.putInt(serial)
        bb.putInt(pageSeq)
        bb.putInt(0)
        bb.put(lacingBytes.size.toByte())
        bb.put(lacingBytes)
        bb.put(bodyBytes)
        val crc = computeOggCrc32(page)
        ByteBuffer.wrap(page, 22, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(crc)
        out.write(page)
    }

    fun computeOggCrc32(data: ByteArray): Int {
        var crc = 0
        for (b in data) {
            val idx = ((crc ushr 24) xor (b.toInt() and 0xFF)) and 0xFF
            crc = (crc shl 8) xor CRC_TABLE[idx]
        }
        return crc
    }
}
