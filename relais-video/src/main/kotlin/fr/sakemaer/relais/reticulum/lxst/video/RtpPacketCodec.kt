// SPDX-License-Identifier: CC-BY-NC-SA-4.0
// Copyright (c) 2026 Kevin Segaud - Relais non-commercial 1-to-1 video layer (separate from LXST).
package fr.sakemaer.relais.reticulum.lxst.video

/**
 * Strict RFC 3550 fixed 12-byte RTP packet header encoder & decoder (`V=2, P=0, X=0, CC=0`).
 */
object RtpPacketCodec {
    const val HEADER_BYTES = 12
    private const val VERSION_2 = 2

    data class RtpPacket(
        val marker: Boolean,
        val payloadType: Int,
        val sequenceNumber: Int,
        val timestamp: Long,
        val ssrc: Int,
        val payload: ByteArray,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is RtpPacket) return false
            return marker == other.marker &&
                payloadType == other.payloadType &&
                sequenceNumber == other.sequenceNumber &&
                timestamp == other.timestamp &&
                ssrc == other.ssrc &&
                payload.contentEquals(other.payload)
        }

        override fun hashCode(): Int {
            var r = marker.hashCode()
            r = 31 * r + payloadType
            r = 31 * r + sequenceNumber
            r = 31 * r + timestamp.hashCode()
            r = 31 * r + ssrc
            r = 31 * r + payload.contentHashCode()
            return r
        }
    }

    fun encode(packet: RtpPacket): ByteArray {
        val out = ByteArray(HEADER_BYTES + packet.payload.size)
        out[0] = (VERSION_2 shl 6).toByte()
        out[1] = (((if (packet.marker) 0x80 else 0x00) or (packet.payloadType and 0x7F)) and 0xFF).toByte()
        val seq = packet.sequenceNumber and 0xFFFF
        out[2] = ((seq ushr 8) and 0xFF).toByte()
        out[3] = (seq and 0xFF).toByte()
        val ts = packet.timestamp and 0xFFFF_FFFFL
        out[4] = ((ts ushr 24) and 0xFF).toByte()
        out[5] = ((ts ushr 16) and 0xFF).toByte()
        out[6] = ((ts ushr 8) and 0xFF).toByte()
        out[7] = (ts and 0xFF).toByte()
        val ssrc = packet.ssrc
        out[8] = ((ssrc ushr 24) and 0xFF).toByte()
        out[9] = ((ssrc ushr 16) and 0xFF).toByte()
        out[10] = ((ssrc ushr 8) and 0xFF).toByte()
        out[11] = (ssrc and 0xFF).toByte()
        System.arraycopy(packet.payload, 0, out, HEADER_BYTES, packet.payload.size)
        return out
    }

    fun decode(raw: ByteArray): RtpPacket? {
        if (raw.size < HEADER_BYTES) return null
        val b0 = raw[0].toInt() and 0xFF
        val version = (b0 ushr 6) and 0x03
        if (version != VERSION_2) return null
        val padding = (b0 ushr 5) and 0x01
        val extension = (b0 ushr 4) and 0x01
        val csrcCount = b0 and 0x0F
        if (padding != 0 || extension != 0 || csrcCount != 0) return null

        val b1 = raw[1].toInt() and 0xFF
        val marker = (b1 and 0x80) != 0
        val payloadType = b1 and 0x7F
        val seq = ((raw[2].toInt() and 0xFF) shl 8) or (raw[3].toInt() and 0xFF)
        val ts = ((raw[4].toLong() and 0xFFL) shl 24) or
            ((raw[5].toLong() and 0xFFL) shl 16) or
            ((raw[6].toLong() and 0xFFL) shl 8) or
            (raw[7].toLong() and 0xFFL)
        val ssrc = ((raw[8].toInt() and 0xFF) shl 24) or
            ((raw[9].toInt() and 0xFF) shl 16) or
            ((raw[10].toInt() and 0xFF) shl 8) or
            (raw[11].toInt() and 0xFF)

        val payload = raw.copyOfRange(HEADER_BYTES, raw.size)
        return RtpPacket(
            marker = marker,
            payloadType = payloadType,
            sequenceNumber = seq,
            timestamp = ts,
            ssrc = ssrc,
            payload = payload,
        )
    }

    fun isNewerSequence(seq: Int, prev: Int): Boolean {
        val diff = (seq - prev) and 0xFFFF
        return diff in 1..0x7FFF
    }

    fun seqDelta(seq: Int, prev: Int): Int = (seq - prev) and 0xFFFF
}
