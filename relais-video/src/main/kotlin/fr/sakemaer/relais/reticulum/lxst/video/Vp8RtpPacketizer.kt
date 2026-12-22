// SPDX-License-Identifier: CC-BY-NC-SA-4.0
// Copyright (c) 2026 Kevin Segaud - Relais non-commercial 1-to-1 video layer (separate from LXST).
package fr.sakemaer.relais.reticulum.lxst.video

import java.io.ByteArrayOutputStream

/**
 * RFC 7741 VP8 RTP payload packetizer & depacketizer.
 *
 * Uses the standard 1-byte VP8 payload descriptor (`S = 0x10` for start of frame/partition,
 * `0x00` for continuation fragments) and reassembles complete frames per RTP timestamp.
 */
object Vp8RtpPacketizer {

    data class PacketizedFragment(
        val marker: Boolean,
        val payload: ByteArray,
    )

    data class DepacketizedResult(
        val frame: EncodedVideoFrame? = null,
        val requestKeyframe: Boolean = false,
    )

    fun isVp8KeyFrame(frameBytes: ByteArray): Boolean =
        frameBytes.isNotEmpty() && (frameBytes[0].toInt() and 0x01) == 0

    fun packetize(
        vp8Frame: ByteArray,
        maxRtpPayloadBytes: Int,
    ): List<PacketizedFragment> {
        if (vp8Frame.isEmpty()) return emptyList()
        val chunkLimit = (maxRtpPayloadBytes - 1).coerceAtLeast(16)
        val out = ArrayList<PacketizedFragment>((vp8Frame.size + chunkLimit - 1) / chunkLimit)
        var offset = 0
        var first = true
        while (offset < vp8Frame.size) {
            val len = minOf(chunkLimit, vp8Frame.size - offset)
            val payload = ByteArray(1 + len)
            payload[0] = if (first) 0x10 else 0x00
            System.arraycopy(vp8Frame, offset, payload, 1, len)
            offset += len
            out += PacketizedFragment(marker = offset >= vp8Frame.size, payload = payload)
            first = false
        }
        return out
    }

    class Depacketizer {
        private var currentTimestamp: Long = -1L
        private var expectedNextSeq: Int = -1
        private var collecting = false
        private var dropCurrentFrame = false
        private val buffer = ByteArrayOutputStream(8_192)

        fun reset() {
            currentTimestamp = -1L
            expectedNextSeq = -1
            collecting = false
            dropCurrentFrame = false
            buffer.reset()
        }

        fun push(packet: RtpPacketCodec.RtpPacket): DepacketizedResult {
            val payload = packet.payload
            val descLen = parseDescriptorLength(payload) ?: run {
                reset()
                return DepacketizedResult(requestKeyframe = true)
            }
            val startOfPartition = (payload[0].toInt() and 0x10) != 0
            val partIdx = payload[0].toInt() and 0x07
            val isFrameStart = startOfPartition && partIdx == 0
            var askKf = false

            if (currentTimestamp != packet.timestamp) {
                if (collecting && !dropCurrentFrame) {
                    askKf = true
                }
                buffer.reset()
                currentTimestamp = packet.timestamp
                if (isFrameStart) {
                    collecting = true
                    dropCurrentFrame = false
                    expectedNextSeq = (packet.sequenceNumber + 1) and 0xFFFF
                } else {
                    collecting = false
                    dropCurrentFrame = true
                    askKf = true
                }
            } else {
                if (!collecting || dropCurrentFrame) {
                    return DepacketizedResult(requestKeyframe = askKf)
                }
                if ((packet.sequenceNumber and 0xFFFF) != expectedNextSeq) {
                    dropCurrentFrame = true
                    collecting = false
                    buffer.reset()
                    return DepacketizedResult(requestKeyframe = true)
                }
                expectedNextSeq = (packet.sequenceNumber + 1) and 0xFFFF
            }

            if (dropCurrentFrame || !collecting) {
                return DepacketizedResult(requestKeyframe = askKf)
            }

            val dataLen = payload.size - descLen
            if (dataLen > 0) {
                buffer.write(payload, descLen, dataLen)
            }

            if (!packet.marker) {
                return DepacketizedResult(requestKeyframe = askKf)
            }

            val assembled = buffer.toByteArray()
            buffer.reset()
            collecting = false
            if (assembled.isEmpty()) {
                return DepacketizedResult(requestKeyframe = true)
            }
            return DepacketizedResult(
                frame = EncodedVideoFrame(
                    codec = VideoCodec.VP8,
                    data = assembled,
                    timestamp90kHz = packet.timestamp,
                    isKeyFrame = isVp8KeyFrame(assembled),
                ),
                requestKeyframe = askKf,
            )
        }

        private fun parseDescriptorLength(payload: ByteArray): Int? {
            if (payload.isEmpty()) return null
            var idx = 1
            val x = (payload[0].toInt() and 0x80) != 0
            if (x) {
                if (idx >= payload.size) return null
                val ext = payload[idx++].toInt() and 0xFF
                if ((ext and 0x80) != 0) { // I: PictureID
                    if (idx >= payload.size) return null
                    val m = (payload[idx].toInt() and 0x80) != 0
                    idx += if (m) 2 else 1
                }
                if ((ext and 0x40) != 0) idx += 1 // L: TL0PICIDX
                if ((ext and 0x20) != 0 || (ext and 0x10) != 0) idx += 1 // T/K: TID/Y/KEYIDX
            }
            return if (idx <= payload.size) idx else null
        }
    }
}
