package fr.sakemaer.relais.reticulum.lxst

import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VoiceEchoSuppressorTest {

    @Test
    fun nearEndSpeechWithoutFarEndIsPreserved() {
        val suppressor = VoiceEchoSuppressor()
        var lastRatio = 0.0
        for (frame in 0 until 20) {
            val near = sinePcm16(freqHz = 500.0, amp = 8_000, phaseOffsetSamples = frame * 960)
            val before = rms(near)
            suppressor.processNearEndInPlace(near)
            lastRatio = rms(near) / before
        }
        assertTrue(lastRatio >= 0.94, "Expected clean near-end speech ratio >= 0.94, got $lastRatio")
    }

    @Test
    fun delayedAcousticEchoIsStronglyAttenuated() {
        val suppressor = VoiceEchoSuppressor()
        val delayFrames = 4 // 80 ms acoustic delay
        val farHistory = ArrayDeque<ByteArray>()
        var steadyRatioSum = 0.0
        var steadyCount = 0

        for (frame in 0 until 32) {
            val far = sinePcm16(freqHz = 600.0, amp = 10_000, phaseOffsetSamples = frame * 960)
            farHistory.addLast(far)
            suppressor.onFarEndPlayed(far)

            val near = if (frame >= delayFrames) {
                sinePcm16(freqHz = 600.0, amp = 4_000, phaseOffsetSamples = (frame - delayFrames) * 960)
            } else {
                ByteArray(1920)
            }
            val before = rms(near)
            suppressor.processNearEndInPlace(near)
            if (frame >= 14 && before > 0.0) {
                steadyRatioSum += rms(near) / before
                steadyCount++
            }
        }
        val avgRatio = steadyRatioSum / steadyCount
        assertTrue(avgRatio <= 0.10, "Expected >= 20 dB echo attenuation (ratio <= 0.10), got $avgRatio")
    }

    @Test
    fun closeRangeUnitGainFeedbackEchoIsSuppressed() {
        val suppressor = VoiceEchoSuppressor()
        val delayFrames = 3 // 60 ms delay
        var steadyRatioSum = 0.0
        var steadyCount = 0

        for (frame in 0 until 32) {
            val far = sinePcm16(freqHz = 700.0, amp = 10_000, phaseOffsetSamples = frame * 960)
            suppressor.onFarEndPlayed(far)

            val near = if (frame >= delayFrames) {
                sinePcm16(freqHz = 700.0, amp = 10_000, phaseOffsetSamples = (frame - delayFrames) * 960)
            } else {
                ByteArray(1920)
            }
            val before = rms(near)
            suppressor.processNearEndInPlace(near)
            if (frame >= 14 && before > 0.0) {
                steadyRatioSum += rms(near) / before
                steadyCount++
            }
        }
        val avgRatio = steadyRatioSum / steadyCount
        assertTrue(avgRatio <= 0.10, "Expected 1.0x feedback echo suppression (ratio <= 0.10), got $avgRatio")
    }

    @Test
    fun doubleTalkPreservesClearLocalSpeech() {
        val suppressor = VoiceEchoSuppressor()
        var ratioSum = 0.0
        var count = 0

        for (frame in 0 until 24) {
            val far = sinePcm16(freqHz = 450.0, amp = 4_000, phaseOffsetSamples = frame * 960)
            suppressor.onFarEndPlayed(far)
            val near = sinePcm16(freqHz = 650.0, amp = 18_000, phaseOffsetSamples = frame * 960)
            val before = rms(near)
            suppressor.processNearEndInPlace(near)
            if (frame >= 8) {
                ratioSum += rms(near) / before
                count++
            }
        }
        val avgRatio = ratioSum / count
        assertTrue(avgRatio >= 0.75, "Expected double-talk speech preserved (ratio >= 0.75), got $avgRatio")
    }

    @Test
    fun remoteSilenceAutomaticallyExpiresDelayWindow() {
        val suppressor = VoiceEchoSuppressor(windowFrames = 20, hangoverFrames = 3)
        repeat(10) { f ->
            suppressor.onFarEndPlayed(sinePcm16(freqHz = 500.0, amp = 12_000, phaseOffsetSamples = f * 960))
            suppressor.processNearEndInPlace(sinePcm16(freqHz = 500.0, amp = 2_000, phaseOffsetSamples = f * 960))
        }
        var recoveredRatio = 0.0
        repeat(32) { f ->
            val near = sinePcm16(freqHz = 550.0, amp = 7_000, phaseOffsetSamples = f * 960)
            val before = rms(near)
            suppressor.processNearEndInPlace(near)
            recoveredRatio = rms(near) / before
        }
        assertTrue(recoveredRatio >= 0.90, "Expected delay window expiry recovery >= 0.90, got $recoveredRatio")
    }

    @Test
    fun disabledModeIsBitExactBypass() {
        val suppressor = VoiceEchoSuppressor()
        suppressor.setEnabled(false)
        assertFalse(suppressor.isEnabled())

        suppressor.onFarEndPlayed(sinePcm16(freqHz = 500.0, amp = 15_000))
        val original = sinePcm16(freqHz = 500.0, amp = 3_000)
        val processed = original.copyOf()
        suppressor.processNearEndInPlace(processed)
        assertContentEquals(original, processed)

        suppressor.setEnabled(true)
        assertTrue(suppressor.isEnabled())
    }

    @Test
    fun handlesEdgeCasesAndResetCleanly() {
        val suppressor = VoiceEchoSuppressor()
        suppressor.onFarEndPlayed(ByteArray(0))
        suppressor.onFarEndPlayed(ByteArray(1))
        suppressor.processNearEndInPlace(ByteArray(0))
        suppressor.processNearEndInPlace(ByteArray(1))

        // Multi-frame 60 ms far-end buffer + full-scale near-end PCM clamping
        val far60ms = sinePcm16(freqHz = 500.0, amp = 10_000, samples = 960 * 3)
        suppressor.onFarEndPlayed(far60ms)
        val nearClip = ByteArray(1921)
        for (i in 0 until 960) {
            val s = if (i % 2 == 0) Short.MAX_VALUE.toInt() else Short.MIN_VALUE.toInt()
            nearClip[i * 2] = (s and 0xFF).toByte()
            nearClip[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
        }
        suppressor.processNearEndInPlace(nearClip)

        suppressor.reset()
        val afterReset = sinePcm16(freqHz = 500.0, amp = 8_000)
        val before = rms(afterReset)
        suppressor.processNearEndInPlace(afterReset)
        assertTrue(rms(afterReset) / before >= 0.90)
    }

    private fun sinePcm16(
        freqHz: Double,
        amp: Int,
        samples: Int = 960,
        phaseOffsetSamples: Int = 0,
    ): ByteArray {
        val out = ByteArray(samples * 2)
        for (i in 0 until samples) {
            val angle = 2.0 * PI * freqHz * (i + phaseOffsetSamples) / 48_000.0
            val v = (sin(angle) * amp).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            out[i * 2] = (v and 0xFF).toByte()
            out[i * 2 + 1] = ((v ushr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun rms(pcm: ByteArray): Double {
        val n = pcm.size / 2
        if (n <= 0) return 0.0
        var sum = 0.0
        for (i in 0 until n) {
            val lo = pcm[i * 2].toInt() and 0xFF
            val hi = pcm[i * 2 + 1].toInt()
            val s = ((hi shl 8) or lo).toDouble()
            sum += s * s
        }
        return sqrt(sum / n)
    }
}
