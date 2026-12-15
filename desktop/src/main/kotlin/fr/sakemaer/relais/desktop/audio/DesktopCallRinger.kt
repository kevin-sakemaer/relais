package fr.sakemaer.relais.desktop.audio

import fr.sakemaer.relais.reticulum.lxst.LxstPcmConverter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine
import kotlin.math.PI
import kotlin.math.sin

/**
 * Synthesizes and plays a gentle dual-tone incoming call ringtone on Desktop using JavaSound.
 */
class DesktopCallRinger(
    private val lineOpener: () -> Pair<SourceDataLine, Boolean>? = ::openDefaultRingLine,
) {
    private val ringing = AtomicBoolean(false)
    @Volatile private var ringThread: Thread? = null
    @Volatile private var activeLine: SourceDataLine? = null

    val isRinging: Boolean get() = ringing.get()

    fun start() {
        if (!ringing.compareAndSet(false, true)) return
        val toneMono = synthesizeRingBurstPcm16()
        val silenceMono = ByteArray(toneMono.size)
        ringThread = Thread({
            val opened = lineOpener()
            if (opened == null) {
                ringing.set(false)
                return@Thread
            }
            val (line, isStereo) = opened
            activeLine = line
            val toneOut = if (isStereo) LxstPcmConverter.monoPcm16ToStereo(toneMono) else toneMono
            val silenceOut = if (isStereo) LxstPcmConverter.monoPcm16ToStereo(silenceMono) else silenceMono
            val deadlineMs = System.currentTimeMillis() + MAX_RING_DURATION_MS
            try {
                while (ringing.get() && System.currentTimeMillis() < deadlineMs) {
                    if (!writeChunks(line, toneOut)) break
                    if (!writeChunks(line, silenceOut)) break
                    if (!writeChunks(line, silenceOut)) break
                }
            } finally {
                ringing.set(false)
                runCatching { line.flush(); line.stop(); line.close() }
                if (activeLine === line) activeLine = null
            }
        }, "RelaisDesktopRinger").apply { isDaemon = true; start() }
    }

    fun stop() {
        if (!ringing.compareAndSet(true, false)) return
        ringThread?.interrupt()
        runCatching { activeLine?.flush(); activeLine?.stop(); activeLine?.close() }
        runCatching { ringThread?.join(200) }
        ringThread = null
        activeLine = null
    }

    private fun writeChunks(line: SourceDataLine, bytes: ByteArray): Boolean {
        var off = 0
        while (off < bytes.size && ringing.get()) {
            val chunk = minOf(3840, bytes.size - off)
            val written = runCatching { line.write(bytes, off, chunk) }.getOrDefault(-1)
            if (written <= 0) return false
            off += written
        }
        return ringing.get()
    }

    companion object {
        private const val SAMPLE_RATE = 48_000
        private const val BURST_MS = 900
        private const val MAX_RING_DURATION_MS = 45_000L

        internal fun synthesizeRingBurstPcm16(): ByteArray {
            val samples = (SAMPLE_RATE * BURST_MS) / 1000
            val out = ByteArray(samples * 2)
            val bb = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
            val fadeSamples = SAMPLE_RATE / 40 // 25 ms fade in/out
            for (i in 0 until samples) {
                val env = when {
                    i < fadeSamples -> i.toDouble() / fadeSamples.toDouble()
                    i > samples - fadeSamples -> (samples - i).coerceAtLeast(0).toDouble() / fadeSamples.toDouble()
                    else -> 1.0
                }
                val t = i.toDouble() / SAMPLE_RATE.toDouble()
                val wave = 0.5 * (sin(2.0 * PI * 440.0 * t) + sin(2.0 * PI * 480.0 * t))
                val pcm = (wave * env * 0.18 * Short.MAX_VALUE).toInt().coerceIn(-32768, 32767)
                bb.putShort(pcm.toShort())
            }
            return out
        }

        private fun openDefaultRingLine(): Pair<SourceDataLine, Boolean>? {
            val monoFmt = AudioFormat(SAMPLE_RATE.toFloat(), 16, 1, true, false)
            val mono = runCatching {
                val info = DataLine.Info(SourceDataLine::class.java, monoFmt)
                (AudioSystem.getLine(info) as SourceDataLine).apply { open(monoFmt, 19_200); start() }
            }.getOrNull()
            if (mono != null) return mono to false
            val stereoFmt = AudioFormat(SAMPLE_RATE.toFloat(), 16, 2, true, false)
            val stereo = runCatching {
                val info = DataLine.Info(SourceDataLine::class.java, stereoFmt)
                (AudioSystem.getLine(info) as SourceDataLine).apply { open(stereoFmt, 38_400); start() }
            }.getOrNull()
            return stereo?.let { it to true }
        }
    }
}
