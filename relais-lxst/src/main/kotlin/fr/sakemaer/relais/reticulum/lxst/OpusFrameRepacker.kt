/*
 * Relais app-specific Kotlin lxst.telephony interoperability implementation (:relais-lxst).
 * Based on LXST - Copyright (c) Mark Qvist (unsigned.io), https://github.com/markqvist/LXST
 * Upstream LXST license: CC BY-NC-ND 4.0 (https://creativecommons.org/licenses/by-nc-nd/4.0/)
 * Strictly non-commercial; excluded from CC BY-NC-SA 4.0 derivative/redistribution grants (see relais-lxst/LICENSE).
 */
package fr.sakemaer.relais.reticulum.lxst

import java.io.ByteArrayOutputStream
import kotlin.math.abs

/**
 * Pure-Kotlin RFC 6716 Opus packet parser & multi-frame repacker.
 *
 * Android's `MediaCodec` (`c2.android.opus.encoder`) emits single 20 ms frames (`960` samples @ 48 kHz),
 * whereas standard LXST profiles (`MQ`, `HQ`, `SHQ`) negotiate 60 ms packets (`2880` samples @ 48 kHz)
 * with strict exact-sample ring buffers (e.g. Columba's native Oboe `PacketRingBuffer`).
 *
 * This lossless bitstream repacker combines 3 consecutive 20 ms Code 0 Opus frames into a single
 * RFC 6716 Code 3 VBR Opus packet (60 ms) so remote `libopus` decoders output exact `2880`-sample
 * frames without re-encoding.
 */
object OpusFrameRepacker {

    data class ParsedOpusPacket(
        val configAndStereo: Int,
        val subFrameDurationMs: Double,
        val subFrames: List<ByteArray>,
    ) {
        val totalDurationMs: Double get() = subFrameDurationMs * subFrames.size
    }

    fun frameDurationMsFromConfig(config: Int): Double = when (config) {
        in 0..11 -> when (config % 4) {
            0 -> 10.0
            1 -> 20.0
            2 -> 40.0
            else -> 60.0
        }
        in 12..15 -> if (config % 2 == 0) 10.0 else 20.0
        in 16..31 -> when (config % 4) {
            0 -> 2.5
            1 -> 5.0
            2 -> 10.0
            else -> 20.0
        }
        else -> 20.0
    }

    fun parsePacket(packet: ByteArray): ParsedOpusPacket? {
        if (packet.isEmpty()) return null
        val toc = packet[0].toInt() and 0xFF
        val config = (toc ushr 3) and 0x1F
        val code = toc and 0x03
        val configAndStereo = toc and 0xFC
        val subDur = frameDurationMsFromConfig(config)

        return when (code) {
            0 -> ParsedOpusPacket(
                configAndStereo = configAndStereo,
                subFrameDurationMs = subDur,
                subFrames = listOf(packet.copyOfRange(1, packet.size)),
            )
            1 -> {
                val rem = packet.size - 1
                if (rem < 0 || (rem and 1) != 0) return null
                val half = rem ushr 1
                ParsedOpusPacket(
                    configAndStereo = configAndStereo,
                    subFrameDurationMs = subDur,
                    subFrames = listOf(
                        packet.copyOfRange(1, 1 + half),
                        packet.copyOfRange(1 + half, packet.size),
                    ),
                )
            }
            2 -> {
                val (len0, nextPos) = decodeFrameLength(packet, 1) ?: return null
                if (nextPos + len0 > packet.size) return null
                ParsedOpusPacket(
                    configAndStereo = configAndStereo,
                    subFrameDurationMs = subDur,
                    subFrames = listOf(
                        packet.copyOfRange(nextPos, nextPos + len0),
                        packet.copyOfRange(nextPos + len0, packet.size),
                    ),
                )
            }
            3 -> {
                if (packet.size < 2) return null
                val countByte = packet[1].toInt() and 0xFF
                val vbr = (countByte and 0x80) != 0
                val hasPadding = (countByte and 0x40) != 0
                val m = countByte and 0x3F
                if (m == 0 || m > 48) return null
                if (m * subDur > 120.0 + 0.01) return null

                var pos = 2
                var padTotal = 0
                if (hasPadding) {
                    while (true) {
                        if (pos >= packet.size) return null
                        val p = packet[pos++].toInt() and 0xFF
                        if (p == 255) {
                            padTotal += 254
                        } else {
                            padTotal += p
                            break
                        }
                    }
                }
                val end = packet.size - padTotal
                if (end < pos) return null

                val frames = ArrayList<ByteArray>(m)
                if (!vbr) {
                    val rem = end - pos
                    if (rem % m != 0) return null
                    val each = rem / m
                    for (i in 0 until m) {
                        val s = pos + i * each
                        frames.add(packet.copyOfRange(s, s + each))
                    }
                } else {
                    val lengths = IntArray(m)
                    var sumPrefix = 0
                    for (i in 0 until m - 1) {
                        val (len, next) = decodeFrameLength(packet, pos) ?: return null
                        lengths[i] = len
                        sumPrefix += len
                        pos = next
                    }
                    val lastLen = end - pos - sumPrefix
                    if (lastLen < 0) return null
                    lengths[m - 1] = lastLen
                    var dataPos = pos
                    for (i in 0 until m) {
                        frames.add(packet.copyOfRange(dataPos, dataPos + lengths[i]))
                        dataPos += lengths[i]
                    }
                }
                ParsedOpusPacket(
                    configAndStereo = configAndStereo,
                    subFrameDurationMs = subDur,
                    subFrames = frames,
                )
            }
            else -> null
        }
    }

    fun packSubFrames(configAndStereo: Int, subFrames: List<ByteArray>): ByteArray? {
        if (subFrames.isEmpty() || subFrames.size > 48) return null
        val tocBase = configAndStereo and 0xFC
        return when (subFrames.size) {
            1 -> {
                val f0 = subFrames[0]
                ByteArray(1 + f0.size).apply {
                    this[0] = tocBase.toByte()
                    System.arraycopy(f0, 0, this, 1, f0.size)
                }
            }
            2 -> {
                val f0 = subFrames[0]
                val f1 = subFrames[1]
                if (f0.size > 1275 || f1.size > 1275) return null
                val out = ByteArrayOutputStream(2 + f0.size + f1.size)
                out.write(tocBase or 0x02)
                writeFrameLength(out, f0.size)
                out.write(f0)
                out.write(f1)
                out.toByteArray()
            }
            else -> {
                val m = subFrames.size
                val out = ByteArrayOutputStream(2 + m + subFrames.sumOf { it.size })
                out.write(tocBase or 0x03)
                out.write(0x80 or (m and 0x3F))
                for (i in 0 until m - 1) {
                    val len = subFrames[i].size
                    if (len > 1275) return null
                    writeFrameLength(out, len)
                }
                if (subFrames[m - 1].size > 1275) return null
                for (f in subFrames) {
                    out.write(f)
                }
                out.toByteArray()
            }
        }
    }

    private fun decodeFrameLength(packet: ByteArray, offset: Int): Pair<Int, Int>? {
        if (offset >= packet.size) return null
        val b0 = packet[offset].toInt() and 0xFF
        return if (b0 < 252) {
            b0 to (offset + 1)
        } else {
            if (offset + 1 >= packet.size) return null
            val b1 = packet[offset + 1].toInt() and 0xFF
            (b0 + (b1 shl 2)) to (offset + 2)
        }
    }

    private fun writeFrameLength(out: ByteArrayOutputStream, len: Int) {
        if (len < 252) {
            out.write(len)
        } else {
            out.write(252 + (len and 0x03))
            out.write((len - 252) ushr 2)
        }
    }

    /**
     * Stateful accumulator converting arbitrary incoming Opus packets (typically 20 ms each from
     * Android `MediaCodec`) into packets matching [targetFrameMs] (e.g. 60 ms = 3 × 20 ms).
     */
    class Repacker(targetFrameMs: Int = 60) {
        private var targetMs: Int = targetFrameMs.coerceIn(10, 120)
        private val pendingFrames = ArrayList<ByteArray>(8)
        private var pendingConfigAndStereo: Int = -1
        private var pendingSubFrameMs: Double = 20.0

        @Synchronized
        fun setTargetFrameMs(ms: Int) {
            val clamped = ms.coerceIn(10, 120)
            if (targetMs != clamped) {
                targetMs = clamped
                resetLocked()
            }
        }

        @Synchronized
        fun reset() {
            resetLocked()
        }

        private fun resetLocked() {
            pendingFrames.clear()
            pendingConfigAndStereo = -1
        }

        @Synchronized
        fun push(opusPacket: ByteArray): List<ByteArray> {
            val parsed = parsePacket(opusPacket) ?: return emptyList()
            if (parsed.subFrames.isEmpty()) return emptyList()

            if (pendingFrames.isEmpty() && abs(parsed.totalDurationMs - targetMs.toDouble()) < 0.05) {
                return listOf(opusPacket)
            }

            if (pendingConfigAndStereo != -1 && pendingConfigAndStereo != parsed.configAndStereo) {
                pendingFrames.clear()
            }
            pendingConfigAndStereo = parsed.configAndStereo
            pendingSubFrameMs = parsed.subFrameDurationMs

            val emitted = ArrayList<ByteArray>(2)
            for (sf in parsed.subFrames) {
                pendingFrames.add(sf)
                val accumulatedMs = pendingFrames.size * pendingSubFrameMs
                if (accumulatedMs >= targetMs - 0.05) {
                    packSubFrames(pendingConfigAndStereo, pendingFrames)?.let { emitted.add(it) }
                    pendingFrames.clear()
                }
            }
            return emitted
        }
    }
}
