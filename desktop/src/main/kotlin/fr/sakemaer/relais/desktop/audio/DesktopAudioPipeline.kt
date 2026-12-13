package fr.sakemaer.relais.desktop.audio

import fr.sakemaer.relais.reticulum.audio.ConcentusOpusCodec
import fr.sakemaer.relais.reticulum.lxst.LxstCallProfile
import fr.sakemaer.relais.reticulum.lxst.LxstConstants
import fr.sakemaer.relais.reticulum.lxst.OpusFrameRepacker
import fr.sakemaer.relais.reticulum.media.OggOpusContainer
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine
import javax.sound.sampled.TargetDataLine

class DesktopAudioPipeline {
    private val sampleRate = 48_000
    private val pcmFormat = AudioFormat(sampleRate.toFloat(), 16, 1, true, false)

    private val running = AtomicBoolean(false)
    private val muted = AtomicBoolean(false)
    private val transmitAllowed = AtomicBoolean(true)

    @Volatile private var encoder: ConcentusOpusCodec.StreamEncoder? = null
    @Volatile private var decoder: ConcentusOpusCodec.StreamDecoder? = null
    @Volatile private var micLine: TargetDataLine? = null
    @Volatile private var speakerLine: SourceDataLine? = null
    @Volatile private var captureThread: Thread? = null

    private val voiceRecActive = AtomicBoolean(false)
    private val voiceRecStream = ByteArrayOutputStream()
    private val voicePlayActive = AtomicBoolean(false)

    fun setMuted(isMuted: Boolean) { muted.set(isMuted) }
    fun setTransmitAllowed(allowed: Boolean) { transmitAllowed.set(allowed) }

    fun startCallAudio(profile: LxstCallProfile, onEncodedFrame: (Int, ByteArray) -> Unit) {
        stopCallAudio()
        running.set(true)
        encoder = ConcentusOpusCodec.StreamEncoder(sampleRate, 1, profile.bitrateBps)
        decoder = ConcentusOpusCodec.StreamDecoder(sampleRate, 1)

        speakerLine = runCatching {
            val info = DataLine.Info(SourceDataLine::class.java, pcmFormat)
            (AudioSystem.getLine(info) as SourceDataLine).apply { open(pcmFormat); start() }
        }.getOrNull()

        micLine = runCatching {
            val info = DataLine.Info(TargetDataLine::class.java, pcmFormat)
            (AudioSystem.getLine(info) as TargetDataLine).apply { open(pcmFormat); start() }
        }.getOrNull()

        val mic = micLine ?: return
        captureThread = Thread({
            val enc = encoder ?: return@Thread
            val frameBytes = enc.frameSamplesPerChannel * 2
            val buf = ByteArray(frameBytes)
            while (running.get()) {
                val n = mic.read(buf, 0, frameBytes)
                if (n < frameBytes) continue
                if (muted.get() || !transmitAllowed.get()) continue
                enc.encodePcm16Frame(buf)?.let { pkt ->
                    onEncodedFrame(LxstConstants.CODEC_OPUS, pkt)
                }
            }
        }, "RelaisDesktopMic").apply { isDaemon = true; start() }
    }

    fun switchProfile(profile: LxstCallProfile) {
        encoder = ConcentusOpusCodec.StreamEncoder(sampleRate, 1, profile.bitrateBps)
    }

    fun onRemoteAudioFrame(codecId: Int, frameBytes: ByteArray) {
        if (!running.get() || codecId != LxstConstants.CODEC_OPUS) return
        val dec = decoder ?: return
        val spk = speakerLine ?: return
        for (pkt in OpusFrameRepacker.parsePacket(frameBytes)?.subFrames ?: listOf(frameBytes)) {
            val pcm = dec.decodePacketToMonoPcm16(pkt) ?: continue
            runCatching { spk.write(pcm, 0, pcm.size) }
        }
    }

    fun stopCallAudio() {
        running.set(false)
        captureThread?.interrupt()
        captureThread = null
        runCatching { micLine?.stop(); micLine?.close() }
        runCatching { speakerLine?.stop(); speakerLine?.close() }
        micLine = null
        speakerLine = null
    }

    fun startVoiceNoteRecording(): Boolean {
        if (voiceRecActive.get()) return false
        val line = runCatching {
            val info = DataLine.Info(TargetDataLine::class.java, pcmFormat)
            (AudioSystem.getLine(info) as TargetDataLine).apply { open(pcmFormat); start() }
        }.getOrNull() ?: return false
        voiceRecStream.reset()
        voiceRecActive.set(true)
        Thread({
            val tmp = ByteArray(1920)
            while (voiceRecActive.get()) {
                val n = line.read(tmp, 0, tmp.size)
                if (n > 0) synchronized(voiceRecStream) { voiceRecStream.write(tmp, 0, n) }
            }
            runCatching { line.stop(); line.close() }
        }, "RelaisVoiceNoteRec").apply { isDaemon = true; start() }
        return true
    }

    fun stopVoiceNoteRecording(): Pair<ByteArray, Long>? {
        if (!voiceRecActive.compareAndSet(true, false)) return null
        val pcm = synchronized(voiceRecStream) { voiceRecStream.toByteArray() }
        if (pcm.size < 1920) return null
        val packets = ConcentusOpusCodec.encodeAllPcm16(pcm, sampleRate, 1, 24_000)
        if (packets.isEmpty()) return null
        val ogg = OggOpusContainer.mux(packets, sampleRate, 1)
        val durationMs = (pcm.size.toLong() * 1000L) / (sampleRate * 2L)
        return ogg to durationMs
    }

    fun playVoiceNote(oggBytes: ByteArray, onFinished: () -> Unit) {
        stopVoiceNotePlayback()
        val demuxed = OggOpusContainer.demuxWithInfo(oggBytes) ?: run { onFinished(); return }
        val pcm = ConcentusOpusCodec.decodeAllPacketsToMonoPcm16(demuxed.packets, sampleRate, demuxed.channels) ?: run { onFinished(); return }
        voicePlayActive.set(true)
        Thread({
            runCatching {
                val info = DataLine.Info(SourceDataLine::class.java, pcmFormat)
                val line = (AudioSystem.getLine(info) as SourceDataLine).apply { open(pcmFormat); start() }
                var off = 0
                while (voicePlayActive.get() && off < pcm.size) {
                    val chunk = minOf(3840, pcm.size - off)
                    line.write(pcm, off, chunk)
                    off += chunk
                }
                line.drain(); line.stop(); line.close()
            }
            voicePlayActive.set(false)
            onFinished()
        }, "RelaisVoiceNotePlay").apply { isDaemon = true; start() }
    }

    fun stopVoiceNotePlayback() {
        voicePlayActive.set(false)
    }
}
