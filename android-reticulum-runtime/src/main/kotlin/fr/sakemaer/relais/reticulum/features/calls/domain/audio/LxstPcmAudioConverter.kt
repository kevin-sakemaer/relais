package fr.sakemaer.relais.reticulum.features.calls.domain.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure Kotlin PCM-16 / LXST RAW frame audio conversion utilities.
 */
object LxstPcmAudioConverter {

    fun monoPcm16ToStereo(mono: ByteArray): ByteArray {
        val samples = mono.size ushr 1
        val out = ByteArray(samples * 4)
        var inPos = 0
        var outPos = 0
        while (inPos + 1 < mono.size) {
            val lo = mono[inPos]
            val hi = mono[inPos + 1]
            out[outPos] = lo
            out[outPos + 1] = hi
            out[outPos + 2] = lo
            out[outPos + 3] = hi
            inPos += 2
            outPos += 4
        }
        return out
    }

    fun downmixInterleavedToMonoPcm16(pcm: ByteArray, channels: Int): ByteArray {
        if (channels <= 1 || pcm.size < 2) return pcm
        val totalFrames = pcm.size / (2 * channels)
        if (totalFrames <= 0) return ByteArray(0)
        val inBuf = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        val out = ByteArray(totalFrames * 2)
        val outBuf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        for (f in 0 until totalFrames) {
            var sum = 0
            for (c in 0 until channels) {
                sum += inBuf.short.toInt()
            }
            val avg = (sum / channels).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            outBuf.putShort(avg.toShort())
        }
        return out
    }

    fun decodeLxstRawToMonoPcm16(frameBytes: ByteArray): ByteArray? {
        if (frameBytes.size <= 1) return null
        val header = frameBytes[0].toInt() and 0xFF
        val channels = (header and 0x3F) + 1
        val bitdepthCode = (header ushr 6) and 0x03
        val sampleBytes = when (bitdepthCode) {
            0 -> 2 // float16
            1 -> 4 // float32
            else -> return null
        }
        val payloadBytes = frameBytes.size - 1
        val frameStride = sampleBytes * channels
        val totalFrames = payloadBytes / frameStride
        if (totalFrames <= 0) return null

        val bb = ByteBuffer.wrap(frameBytes, 1, totalFrames * frameStride).order(ByteOrder.LITTLE_ENDIAN)
        val out = ByteArray(totalFrames * 2)
        val outBb = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        for (f in 0 until totalFrames) {
            var acc = 0f
            for (c in 0 until channels) {
                val sample = if (bitdepthCode == 0) {
                    halfToFloat(bb.short.toInt() and 0xFFFF)
                } else {
                    bb.float
                }
                acc += sample
            }
            val mono = ((acc / channels) * 32767f).toInt().coerceIn(-32768, 32767)
            outBb.putShort(mono.toShort())
        }
        return out
    }

    fun halfToFloat(hbits: Int): Float {
        var mant = hbits and 0x03FF
        var exp = hbits and 0x7C00
        if (exp == 0x7C00) {
            exp = 0x3FC00
        } else if (exp != 0) {
            exp += 0x1C000
            if (mant == 0 && exp > 0x1C400) {
                return Float.fromBits(((hbits and 0x8000) shl 16) or (exp shl 13) or 0x3FF)
            }
        } else if (mant != 0) {
            exp = 0x1C400
            do {
                mant = mant shl 1
                exp -= 0x400
            } while ((mant and 0x400) == 0)
            mant = mant and 0x3FF
        }
        return Float.fromBits(((hbits and 0x8000) shl 16) or ((exp or mant) shl 13))
    }
}
