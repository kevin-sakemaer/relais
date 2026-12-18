package fr.sakemaer.relais.desktop.audio

import fr.sakemaer.relais.reticulum.audio.ConcentusOpusCodec
import fr.sakemaer.relais.reticulum.lxst.LxstCallProfile
import fr.sakemaer.relais.reticulum.lxst.LxstConstants
import fr.sakemaer.relais.reticulum.lxst.LxstPcmConverter
import fr.sakemaer.relais.reticulum.lxst.OpusFrameRepacker
import fr.sakemaer.relais.reticulum.lxst.VoiceEchoSuppressor
import fr.sakemaer.relais.reticulum.media.OggOpusContainer
import java.io.ByteArrayOutputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine
import javax.sound.sampled.TargetDataLine

class DesktopAudioPipeline {
    private val sampleRate = 48_000
    private val monoPcmFormat = AudioFormat(sampleRate.toFloat(), 16, 1, true, false)
    private val stereoPcmFormat = AudioFormat(sampleRate.toFloat(), 16, 2, true, false)
    private val speakerBufferBytesMono = 5_760 // 60 ms at 48 kHz mono 16-bit
    private val fallbackSpeakerBufferBytesMono = 19_200 // 200 ms fallback
    private val micBufferBytesMono = 7_680 // 80 ms at 48 kHz mono 16-bit

    private val running = AtomicBoolean(false)
    private val muted = AtomicBoolean(false)
    private val transmitAllowed = AtomicBoolean(true)
    private val configEpoch = AtomicInteger(0)

    @Volatile private var currentProfile: LxstCallProfile = LxstCallProfile.DEFAULT
    @Volatile private var micLine: TargetDataLine? = null
    @Volatile private var speakerLine: SourceDataLine? = null
    @Volatile private var speakerStereo: Boolean = false
    @Volatile private var captureThread: Thread? = null
    @Volatile private var playbackThread: Thread? = null

    private val rxQueue = ArrayBlockingQueue<Pair<Int, ByteArray>>(8)
    private val echoSuppressor = VoiceEchoSuppressor(
        echoFloorGain = 0.04f,
        initialCouplingGain = 0.80f,
        minCouplingGain = 0.08f,
        maxCouplingGain = 1.35f,
        windowFrames = 20,
    )

    private val voiceRecActive = AtomicBoolean(false)
    private val voiceRecStream = ByteArrayOutputStream()
    private val voicePlayActive = AtomicBoolean(false)

    fun setMuted(isMuted: Boolean) { muted.set(isMuted) }
    fun setTransmitAllowed(allowed: Boolean) { transmitAllowed.set(allowed) }

    fun startCallAudio(profile: LxstCallProfile, onEncodedFrame: (Int, ByteArray) -> Unit) {
        stopCallAudio()
        echoSuppressor.reset()
        currentProfile = profile
        configEpoch.incrementAndGet()
        running.set(true)

        openSpeakerLine()
        startPlaybackThread()
        openMicLine()
        val mic = micLine ?: return
        startCaptureThread(mic, onEncodedFrame)
    }

    private fun openSpeakerLine() {
        for (bufBytes in intArrayOf(speakerBufferBytesMono, fallbackSpeakerBufferBytesMono)) {
            val mono = runCatching {
                val info = DataLine.Info(SourceDataLine::class.java, monoPcmFormat)
                (AudioSystem.getLine(info) as SourceDataLine).apply {
                    open(monoPcmFormat, bufBytes)
                    start()
                }
            }.getOrNull()
            if (mono != null) {
                speakerLine = mono
                speakerStereo = false
                return
            }
        }
        for (bufBytes in intArrayOf(speakerBufferBytesMono * 2, fallbackSpeakerBufferBytesMono * 2)) {
            val stereo = runCatching {
                val info = DataLine.Info(SourceDataLine::class.java, stereoPcmFormat)
                (AudioSystem.getLine(info) as SourceDataLine).apply {
                    open(stereoPcmFormat, bufBytes)
                    start()
                }
            }.getOrNull()
            if (stereo != null) {
                speakerLine = stereo
                speakerStereo = true
                return
            }
        }
        speakerLine = null
        speakerStereo = false
    }

    private fun openMicLine() {
        micLine = runCatching {
            val info = DataLine.Info(TargetDataLine::class.java, monoPcmFormat)
            (AudioSystem.getLine(info) as TargetDataLine).apply { open(monoPcmFormat, micBufferBytesMono); start() }
        }.getOrElse {
            runCatching {
                val info = DataLine.Info(TargetDataLine::class.java, monoPcmFormat)
                (AudioSystem.getLine(info) as TargetDataLine).apply { open(monoPcmFormat); start() }
            }.getOrNull()
        }
    }

    private fun startPlaybackThread() {
        playbackThread = Thread({
            val dec = ConcentusOpusCodec.StreamDecoder(sampleRate, 1)
            while (running.get()) {
                val frame = try {
                    rxQueue.poll(40, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    break
                } ?: continue
                val monoPcm = decodeInboundAudioToMonoPcm16(frame.first, frame.second, dec) ?: continue
                val spk = speakerLine ?: continue
                echoSuppressor.onFarEndPlayed(monoPcm)
                val outBytes = if (speakerStereo) LxstPcmConverter.monoPcm16ToStereo(monoPcm) else monoPcm
                runCatching { spk.write(outBytes, 0, outBytes.size) }
            }
        }, "RelaisDesktopSpk").apply { isDaemon = true; start() }
    }

    private fun startCaptureThread(mic: TargetDataLine, onEncodedFrame: (Int, ByteArray) -> Unit) {
        captureThread = Thread({
            var seenEpoch = -1
            var enc: ConcentusOpusCodec.StreamEncoder? = null
            var repacker: OpusFrameRepacker.Repacker? = null
            var encodeChannels = 1
            var monoBuf = ByteArray(1920)
            while (running.get()) {
                val epoch = configEpoch.get()
                if (epoch != seenEpoch || enc == null) {
                    val prof = currentProfile
                    encodeChannels = prof.channels.coerceIn(1, 2)
                    enc = ConcentusOpusCodec.StreamEncoder(sampleRate, encodeChannels, prof.bitrateBps)
                    repacker = if (prof.frameTimeMs > 20) OpusFrameRepacker.Repacker(prof.frameTimeMs) else null
                    monoBuf = ByteArray(enc.frameSamplesPerChannel * 2)
                    seenEpoch = epoch
                }
                if (!readExactFrame(mic, monoBuf, running)) continue
                echoSuppressor.processNearEndInPlace(monoBuf)
                if (muted.get() || !transmitAllowed.get()) {
                    repacker?.reset()
                    continue
                }
                val pcmIn = if (encodeChannels == 2) LxstPcmConverter.monoPcm16ToStereo(monoBuf) else monoBuf
                val encoded = enc.encodePcm16Frame(pcmIn) ?: continue
                val rep = repacker
                if (rep != null) {
                    rep.push(encoded).forEach { packed -> onEncodedFrame(LxstConstants.CODEC_OPUS, packed) }
                } else {
                    onEncodedFrame(LxstConstants.CODEC_OPUS, encoded)
                }
            }
        }, "RelaisDesktopMic").apply { isDaemon = true; start() }
    }

    fun switchProfile(profile: LxstCallProfile) {
        currentProfile = profile
        configEpoch.incrementAndGet()
    }

    fun onRemoteAudioFrame(codecId: Int, frameBytes: ByteArray) {
        if (!running.get()) return
        if (codecId != LxstConstants.CODEC_OPUS && codecId != LxstConstants.CODEC_RAW) return
        val item = codecId to frameBytes
        if (!rxQueue.offer(item)) {
            rxQueue.poll()
            rxQueue.offer(item)
        }
    }

    fun stopCallAudio() {
        running.set(false)
        captureThread?.interrupt()
        playbackThread?.interrupt()
        runCatching { micLine?.stop(); micLine?.close() }
        runCatching { speakerLine?.flush(); speakerLine?.stop(); speakerLine?.close() }
        runCatching { captureThread?.join(250) }
        runCatching { playbackThread?.join(250) }
        captureThread = null
        playbackThread = null
        micLine = null
        speakerLine = null
        rxQueue.clear()
        echoSuppressor.reset()
    }

    fun startVoiceNoteRecording(): Boolean {
        if (voiceRecActive.get()) return false
        val line = runCatching {
            val info = DataLine.Info(TargetDataLine::class.java, monoPcmFormat)
            (AudioSystem.getLine(info) as TargetDataLine).apply { open(monoPcmFormat); start() }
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
                val info = DataLine.Info(SourceDataLine::class.java, monoPcmFormat)
                val line = (AudioSystem.getLine(info) as SourceDataLine).apply { open(monoPcmFormat); start() }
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

    companion object {
        internal fun decodeInboundAudioToMonoPcm16(
            codecId: Int,
            frameBytes: ByteArray,
            decoder: ConcentusOpusCodec.StreamDecoder,
        ): ByteArray? = when (codecId) {
            LxstConstants.CODEC_OPUS -> decoder.decodePacketToMonoPcm16(frameBytes)
            LxstConstants.CODEC_RAW -> LxstPcmConverter.decodeLxstRawToMonoPcm16(frameBytes)
            else -> null
        }

        internal fun readExactFrame(
            readFn: (ByteArray, Int, Int) -> Int,
            buf: ByteArray,
            isRunning: AtomicBoolean,
        ): Boolean {
            var off = 0
            while (off < buf.size && isRunning.get()) {
                val n = readFn(buf, off, buf.size - off)
                if (n <= 0) return false
                off += n
            }
            return off == buf.size
        }

        private fun readExactFrame(
            mic: TargetDataLine,
            buf: ByteArray,
            isRunning: AtomicBoolean,
        ): Boolean = readExactFrame({ b, off, len -> mic.read(b, off, len) }, buf, isRunning)
    }
}
