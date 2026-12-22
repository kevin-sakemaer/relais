// SPDX-License-Identifier: CC-BY-NC-SA-4.0
// Copyright (c) 2026 Kevin Segaud - Relais non-commercial 1-to-1 video layer (separate from LXST).
package fr.sakemaer.relais.reticulum.lxst.video

import java.io.ByteArrayOutputStream

/**
 * RFC 6184 H.264 RTP payload packetizer & depacketizer supporting:
 * - Single NAL Unit packets
 * - STAP-A (`type 24`) aggregation for small parameter sets (SPS/PPS)
 * - FU-A (`type 28`) fragmentation across `maxRtpPayloadBytes`
 */
object H264RtpPacketizer {

    private const val NAL_TYPE_IDR = 5
    private const val NAL_TYPE_SPS = 7
    private const val NAL_TYPE_PPS = 8
    private const val NAL_TYPE_STAP_A = 24
    private const val NAL_TYPE_FU_A = 28
    private val ANNEX_B_START = byteArrayOf(0, 0, 0, 1)

    data class PacketizedFragment(
        val marker: Boolean,
        val payload: ByteArray,
    )

    data class DepacketizedResult(
        val frame: EncodedVideoFrame? = null,
        val requestKeyframe: Boolean = false,
    )

    data class ParamSets(
        val sps: ByteArray,
        val pps: ByteArray,
    ) {
        override fun equals(other: Any?): Boolean =
            other is ParamSets && sps.contentEquals(other.sps) && pps.contentEquals(other.pps)

        override fun hashCode(): Int = 31 * sps.contentHashCode() + pps.contentHashCode()
    }

    fun isH264KeyFrame(annexB: ByteArray): Boolean =
        splitAnnexBNals(annexB).any { nal -> nal.isNotEmpty() && (nal[0].toInt() and 0x1F) == NAL_TYPE_IDR }

    fun extractParamSets(annexB: ByteArray): ParamSets? {
        var sps: ByteArray? = null
        var pps: ByteArray? = null
        for (nal in splitAnnexBNals(annexB)) {
            val type = nal[0].toInt() and 0x1F
            if (type == NAL_TYPE_SPS && sps == null) sps = nal
            if (type == NAL_TYPE_PPS && pps == null) pps = nal
        }
        return if (sps != null && pps != null) ParamSets(sps, pps) else null
    }

    fun hasParamSets(annexB: ByteArray): Boolean = extractParamSets(annexB) != null

    fun splitAnnexBNals(annexB: ByteArray): List<ByteArray> {
        if (annexB.isEmpty()) return emptyList()
        val nals = ArrayList<ByteArray>()
        var i = 0
        var nalStart = -1
        while (i < annexB.size) {
            val scLen = startCodeLength(annexB, i)
            if (scLen > 0) {
                if (nalStart in 0 until i) {
                    nals += annexB.copyOfRange(nalStart, i)
                }
                i += scLen
                nalStart = i
            } else {
                i++
            }
        }
        if (nalStart in 0 until annexB.size) {
            nals += annexB.copyOfRange(nalStart, annexB.size)
        } else if (nalStart == -1) {
            nals += annexB
        }
        return nals.filter { it.isNotEmpty() }
    }

    fun packetize(
        annexBFrame: ByteArray,
        maxRtpPayloadBytes: Int,
    ): List<PacketizedFragment> {
        val nals = splitAnnexBNals(annexBFrame)
        if (nals.isEmpty()) return emptyList()
        val maxPayload = maxRtpPayloadBytes.coerceAtLeast(32)
        val out = ArrayList<PacketizedFragment>()

        var idx = 0
        while (idx < nals.size) {
            val nal = nals[idx]
            // Try STAP-A if multiple small NALs fit together in one RTP packet
            if (idx + 1 < nals.size && 1 + (2 + nal.size) + (2 + nals[idx + 1].size) <= maxPayload) {
                val stap = ByteArrayOutputStream(maxPayload)
                var maxNri = 0
                val startIdx = idx
                var totalBytes = 1
                while (idx < nals.size && totalBytes + 2 + nals[idx].size <= maxPayload) {
                    maxNri = maxOf(maxNri, nals[idx][0].toInt() and 0x60)
                    totalBytes += 2 + nals[idx].size
                    idx++
                }
                stap.write(maxNri or NAL_TYPE_STAP_A)
                for (k in startIdx until idx) {
                    val item = nals[k]
                    stap.write((item.size ushr 8) and 0xFF)
                    stap.write(item.size and 0xFF)
                    stap.write(item)
                }
                out += PacketizedFragment(marker = idx >= nals.size, payload = stap.toByteArray())
                continue
            }

            val isLastNal = idx == nals.lastIndex
            if (nal.size <= maxPayload) {
                out += PacketizedFragment(marker = isLastNal, payload = nal)
            } else {
                fragmentFuA(nal, maxPayload, isLastNal, out)
            }
            idx++
        }
        return out
    }

    private fun fragmentFuA(
        nal: ByteArray,
        maxPayload: Int,
        isLastNal: Boolean,
        out: MutableList<PacketizedFragment>,
    ) {
        val nalHeader = nal[0].toInt() and 0xFF
        val nri = nalHeader and 0x60
        val nalType = nalHeader and 0x1F
        val fuIndicator = (nri or NAL_TYPE_FU_A).toByte()
        val chunkMax = (maxPayload - 2).coerceAtLeast(16)
        var offset = 1
        var first = true
        while (offset < nal.size) {
            val len = minOf(chunkMax, nal.size - offset)
            val isEnd = offset + len >= nal.size
            val fuHeader = ((if (first) 0x80 else 0) or (if (isEnd) 0x40 else 0) or nalType).toByte()
            val frag = ByteArray(2 + len)
            frag[0] = fuIndicator
            frag[1] = fuHeader
            System.arraycopy(nal, offset, frag, 2, len)
            out += PacketizedFragment(marker = isLastNal && isEnd, payload = frag)
            offset += len
            first = false
        }
    }

    private fun startCodeLength(data: ByteArray, idx: Int): Int {
        if (idx + 3 < data.size && data[idx] == 0.toByte() && data[idx + 1] == 0.toByte() &&
            data[idx + 2] == 0.toByte() && data[idx + 3] == 1.toByte()
        ) return 4
        if (idx + 2 < data.size && data[idx] == 0.toByte() && data[idx + 1] == 0.toByte() &&
            data[idx + 2] == 1.toByte()
        ) return 3
        return 0
    }

    class Depacketizer {
        private var currentTimestamp: Long = -1L
        private var expectedNextSeq: Int = -1
        private var dropCurrentFrame = false
        private var seqGapBeforeFrame = false
        private var fuActive = false
        private val fuBuffer = ByteArrayOutputStream(8_192)
        private val frameOut = ByteArrayOutputStream(16_384)
        private var hasKeyNal = false
        private var cachedSps: ByteArray? = null
        private var cachedPps: ByteArray? = null

        fun reset() {
            currentTimestamp = -1L
            expectedNextSeq = -1
            dropCurrentFrame = false
            seqGapBeforeFrame = false
            fuActive = false
            fuBuffer.reset()
            frameOut.reset()
            hasKeyNal = false
            cachedSps = null
            cachedPps = null
        }

        fun push(packet: RtpPacketCodec.RtpPacket): DepacketizedResult {
            val payload = packet.payload
            if (payload.isEmpty()) {
                reset()
                return DepacketizedResult(requestKeyframe = true)
            }
            var askKf = false
            if (currentTimestamp != packet.timestamp) {
                if ((frameOut.size() > 0 || fuActive) && !dropCurrentFrame) askKf = true
                seqGapBeforeFrame = expectedNextSeq != -1 && (packet.sequenceNumber and 0xFFFF) != expectedNextSeq
                frameOut.reset()
                fuBuffer.reset()
                fuActive = false
                hasKeyNal = false
                dropCurrentFrame = false
                currentTimestamp = packet.timestamp
                expectedNextSeq = (packet.sequenceNumber + 1) and 0xFFFF
            } else {
                if (dropCurrentFrame) return DepacketizedResult(requestKeyframe = false)
                if ((packet.sequenceNumber and 0xFFFF) != expectedNextSeq) {
                    dropCurrentFrame = true
                    fuActive = false
                    fuBuffer.reset()
                    frameOut.reset()
                    return DepacketizedResult(requestKeyframe = true)
                }
                expectedNextSeq = (packet.sequenceNumber + 1) and 0xFFFF
            }

            val nalType = payload[0].toInt() and 0x1F
            when {
                nalType in 1..23 -> appendNal(payload)
                nalType == NAL_TYPE_STAP_A -> if (!decodeStapA(payload)) {
                    dropCurrentFrame = true
                    return DepacketizedResult(requestKeyframe = true)
                }
                nalType == NAL_TYPE_FU_A -> if (!decodeFuA(payload)) {
                    dropCurrentFrame = true
                    return DepacketizedResult(requestKeyframe = true)
                }
                else -> Unit
            }

            if (!packet.marker || dropCurrentFrame) {
                return DepacketizedResult(requestKeyframe = askKf)
            }

            val assembled = frameOut.toByteArray()
            frameOut.reset()
            if (assembled.isEmpty()) return DepacketizedResult(requestKeyframe = true)
            if (hasKeyNal) {
                val inlineHasParams = hasParamSets(assembled)
                if (!inlineHasParams && seqGapBeforeFrame) {
                    return DepacketizedResult(requestKeyframe = true)
                }
                val withParams = prependParamSetsIfNeeded(assembled, true)
                if (!hasParamSets(withParams)) {
                    return DepacketizedResult(requestKeyframe = true)
                }
                return DepacketizedResult(
                    frame = EncodedVideoFrame(
                        codec = VideoCodec.H264,
                        data = withParams,
                        timestamp90kHz = packet.timestamp,
                        isKeyFrame = true,
                    ),
                    requestKeyframe = askKf,
                )
            }
            return DepacketizedResult(
                frame = EncodedVideoFrame(
                    codec = VideoCodec.H264,
                    data = assembled,
                    timestamp90kHz = packet.timestamp,
                    isKeyFrame = false,
                ),
                requestKeyframe = askKf,
            )
        }

        private fun appendNal(nal: ByteArray) {
            if (nal.isEmpty()) return
            val type = nal[0].toInt() and 0x1F
            if (type == NAL_TYPE_SPS) cachedSps = nal
            if (type == NAL_TYPE_PPS) cachedPps = nal
            if (type == NAL_TYPE_IDR) hasKeyNal = true
            frameOut.write(ANNEX_B_START)
            frameOut.write(nal)
        }

        private fun decodeStapA(payload: ByteArray): Boolean {
            var pos = 1
            while (pos + 2 <= payload.size) {
                val len = ((payload[pos].toInt() and 0xFF) shl 8) or (payload[pos + 1].toInt() and 0xFF)
                pos += 2
                if (len <= 0 || pos + len > payload.size) return false
                appendNal(payload.copyOfRange(pos, pos + len))
                pos += len
            }
            return pos == payload.size
        }

        private fun decodeFuA(payload: ByteArray): Boolean {
            if (payload.size < 3) return false
            val fuInd = payload[0].toInt() and 0xFF
            val fuHdr = payload[1].toInt() and 0xFF
            val start = (fuHdr and 0x80) != 0
            val end = (fuHdr and 0x40) != 0
            val nalType = fuHdr and 0x1F
            if (start) {
                fuBuffer.reset()
                fuBuffer.write((fuInd and 0xE0) or nalType)
                fuActive = true
            } else if (!fuActive) {
                return false
            }
            fuBuffer.write(payload, 2, payload.size - 2)
            if (end) {
                fuActive = false
                appendNal(fuBuffer.toByteArray())
                fuBuffer.reset()
            }
            return true
        }

        private fun prependParamSetsIfNeeded(annexB: ByteArray, isKey: Boolean): ByteArray {
            if (!isKey) return annexB
            val sps = cachedSps ?: return annexB
            val pps = cachedPps ?: return annexB
            val nals = splitAnnexBNals(annexB)
            val alreadyHasSps = nals.any { it.isNotEmpty() && (it[0].toInt() and 0x1F) == NAL_TYPE_SPS }
            if (alreadyHasSps) return annexB
            val out = ByteArrayOutputStream(annexB.size + sps.size + pps.size + 8)
            out.write(ANNEX_B_START); out.write(sps)
            out.write(ANNEX_B_START); out.write(pps)
            out.write(annexB)
            return out.toByteArray()
        }
    }
}
