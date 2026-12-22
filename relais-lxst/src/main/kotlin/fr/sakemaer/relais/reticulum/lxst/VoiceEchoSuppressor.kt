/*
 * Relais app-specific Kotlin lxst.telephony interoperability implementation (:relais-lxst).
 * Based on LXST - Copyright (c) Mark Qvist (unsigned.io), https://github.com/markqvist/LXST
 * Upstream LXST license: CC BY-NC-ND 4.0 (https://creativecommons.org/licenses/by-nc-nd/4.0/)
 * Strictly non-commercial; excluded from CC BY-NC-SA 4.0 derivative/redistribution grants (see relais-lxst/LICENSE).
 */
package fr.sakemaer.relais.reticulum.lxst

import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/**
 * Pure-Kotlin far-end envelope-tracked acoustic echo and nonlinear residual suppressor for 48 kHz mono PCM16.
 *
 * Tracks a sliding delay window of played far-end frames ([onFarEndPlayed]) and attenuates matching
 * speaker-to-mic acoustic coupling on near-end capture ([processNearEndInPlace]) while preserving
 * local speech during double-talk via an adaptive coupling ratio and per-sample linear gain ramping.
 */
class VoiceEchoSuppressor(
    private val echoFloorGain: Float = 0.04f,
    private val initialCouplingGain: Float = 0.80f,
    private val minCouplingGain: Float = 0.08f,
    private val maxCouplingGain: Float = 1.35f,
    private val farActiveThreshold: Float = 0.008f,
    private val doubleTalkStartRatio: Float = 1.35f,
    private val doubleTalkClearRatio: Float = 2.40f,
    private val windowFrames: Int = 20,
    private val hangoverFrames: Int = 3,
) {
    private val lock = Any()
    private val enabled = AtomicBoolean(true)
    private val ringCapacity = maxOf(windowFrames * 2, 32)
    private val farRmsRing = FloatArray(ringCapacity)
    private val farTickRing = LongArray(ringCapacity) { Long.MIN_VALUE }

    private var farWriteIdx = 0
    private var captureTick = 0L
    private var couplingGain = initialCouplingGain
    private var currentGain = 1.0f
    private var hangoverRemaining = 0
    private var farActiveRunFrames = 0
    private var hpfPrevX = 0f
    private var hpfPrevY = 0f
    private var hpfScratch = FloatArray(FRAME_SAMPLES)

    fun setEnabled(isEnabled: Boolean) {
        val prev = enabled.getAndSet(isEnabled)
        if (isEnabled && !prev) {
            synchronized(lock) {
                currentGain = 1.0f
                hangoverRemaining = 0
                farActiveRunFrames = 0
            }
        }
    }

    fun isEnabled(): Boolean = enabled.get()

    fun reset() {
        synchronized(lock) {
            farRmsRing.fill(0f)
            farTickRing.fill(Long.MIN_VALUE)
            farWriteIdx = 0
            captureTick = 0L
            couplingGain = initialCouplingGain
            currentGain = 1.0f
            hangoverRemaining = 0
            farActiveRunFrames = 0
            hpfPrevX = 0f
            hpfPrevY = 0f
        }
    }

    /** Records a played 48 kHz mono PCM16 far-end buffer into the acoustic delay window. */
    fun onFarEndPlayed(monoPcm16: ByteArray) {
        val totalSamples = monoPcm16.size / 2
        if (totalSamples <= 0) return
        var sampleOff = 0
        while (sampleOff < totalSamples) {
            val count = minOf(FRAME_SAMPLES, totalSamples - sampleOff)
            val rms = computeNormalizedRms(monoPcm16, sampleOff * 2, count)
            synchronized(lock) {
                farRmsRing[farWriteIdx] = rms
                farTickRing[farWriteIdx] = captureTick
                farWriteIdx = (farWriteIdx + 1) % ringCapacity
            }
            sampleOff += count
        }
    }

    /** Applies 100 Hz high-pass filtering and echo attenuation in place to a 48 kHz mono PCM16 frame. */
    fun processNearEndInPlace(monoPcm16: ByteArray) {
        if (!enabled.get()) return
        val totalSamples = monoPcm16.size / 2
        if (totalSamples <= 0) return
        var sampleOff = 0
        while (sampleOff < totalSamples) {
            val count = minOf(FRAME_SAMPLES, totalSamples - sampleOff)
            processChunk(monoPcm16, sampleOff * 2, count)
            sampleOff += count
        }
    }

    private fun processChunk(pcm: ByteArray, byteOffset: Int, sampleCount: Int) {
        if (hpfScratch.size < sampleCount) {
            hpfScratch = FloatArray(sampleCount)
        }
        var sumSq = 0.0
        for (i in 0 until sampleCount) {
            val lo = pcm[byteOffset + i * 2].toInt() and 0xFF
            val hi = pcm[byteOffset + i * 2 + 1].toInt()
            val x = ((hi shl 8) or lo).toFloat() / PCM_SCALE
            val y = HPF_ALPHA * (hpfPrevY + x - hpfPrevX)
            hpfPrevX = x
            hpfPrevY = y
            hpfScratch[i] = y
            sumSq += y * y
        }
        val nearRms = sqrt((sumSq / sampleCount).toFloat())

        val startGain: Float
        val endGain: Float
        synchronized(lock) {
            val farEnv = queryFarEndEnvelopeAndAdvanceTick()
            val targetGain = computeTargetGainLocked(nearRms, farEnv)
            val alpha = if (targetGain < currentGain) ATTACK_ALPHA else RELEASE_ALPHA
            startGain = currentGain
            endGain = (startGain + alpha * (targetGain - startGain)).coerceIn(echoFloorGain, 1.0f)
            currentGain = endGain
        }

        val step = (endGain - startGain) / sampleCount
        for (i in 0 until sampleCount) {
            val g = startGain + step * i
            val sample = (hpfScratch[i] * g * PCM_SCALE)
                .toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            pcm[byteOffset + i * 2] = (sample and 0xFF).toByte()
            pcm[byteOffset + i * 2 + 1] = ((sample ushr 8) and 0xFF).toByte()
        }
    }

    private fun queryFarEndEnvelopeAndAdvanceTick(): Float {
        var maxEnv = 0f
        val flatLimit = (windowFrames * 7) / 10
        val decaySpan = (windowFrames - flatLimit).coerceAtLeast(1)
        for (s in 0 until ringCapacity) {
            val tick = farTickRing[s]
            if (tick == Long.MIN_VALUE) continue
            val age = (captureTick - tick).coerceAtLeast(0L)
            if (age >= windowFrames) continue
            val weight = if (age < flatLimit) {
                1.0f
            } else {
                val frac = (age - flatLimit).toFloat() / decaySpan.toFloat()
                (1.0f - 0.55f * frac).coerceIn(0.45f, 1.0f)
            }
            val weighted = farRmsRing[s] * weight
            if (weighted > maxEnv) maxEnv = weighted
        }
        captureTick++
        return maxEnv
    }

    private fun computeTargetGainLocked(nearRms: Float, farEnv: Float): Float {
        if (farEnv >= farActiveThreshold) {
            farActiveRunFrames++
            hangoverRemaining = hangoverFrames
            if (farEnv >= farActiveThreshold * 2f) {
                val rawObserved = nearRms / farEnv
                if (rawObserved > couplingGain && rawObserved <= couplingGain * 1.45f) {
                    couplingGain = (couplingGain * 0.92f + rawObserved * 0.08f)
                        .coerceIn(minCouplingGain, maxCouplingGain)
                } else if (rawObserved < couplingGain && farActiveRunFrames >= COUPLING_DECAY_WARMUP_FRAMES) {
                    val clamped = rawObserved.coerceIn(minCouplingGain, maxCouplingGain)
                    couplingGain = (couplingGain * 0.96f + clamped * 0.04f)
                        .coerceIn(minCouplingGain, maxCouplingGain)
                }
            }
            val predictedEcho = (farEnv * couplingGain).coerceAtLeast(1e-5f)
            val ratio = nearRms / predictedEcho
            return when {
                ratio <= doubleTalkStartRatio -> echoFloorGain
                ratio >= doubleTalkClearRatio -> 1.0f
                else -> {
                    val t = (ratio - doubleTalkStartRatio) / (doubleTalkClearRatio - doubleTalkStartRatio)
                    echoFloorGain + (1.0f - echoFloorGain) * (t * t)
                }
            }
        }
        farActiveRunFrames = 0
        return if (hangoverRemaining > 0 && nearRms < farActiveThreshold * 3f) {
            hangoverRemaining--
            currentGain
        } else {
            hangoverRemaining = 0
            1.0f
        }
    }

    private fun computeNormalizedRms(pcm: ByteArray, byteOffset: Int, sampleCount: Int): Float {
        var sumSq = 0.0
        for (i in 0 until sampleCount) {
            val lo = pcm[byteOffset + i * 2].toInt() and 0xFF
            val hi = pcm[byteOffset + i * 2 + 1].toInt()
            val x = ((hi shl 8) or lo).toFloat() / PCM_SCALE
            sumSq += x * x
        }
        return sqrt((sumSq / sampleCount).toFloat())
    }

    private companion object {
        const val FRAME_SAMPLES = 960
        const val PCM_SCALE = 32768f
        const val HPF_ALPHA = 0.987f
        const val ATTACK_ALPHA = 0.75f
        const val RELEASE_ALPHA = 0.25f
        const val COUPLING_DECAY_WARMUP_FRAMES = 8
    }
}
