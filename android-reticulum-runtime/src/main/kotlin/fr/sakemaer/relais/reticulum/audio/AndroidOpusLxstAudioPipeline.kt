package fr.sakemaer.relais.reticulum.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaRecorder
import android.util.Log
import fr.sakemaer.relais.reticulum.features.calls.domain.audio.LxstPcmAudioConverter
import fr.sakemaer.relais.reticulum.lxst.LxstCallProfile
import fr.sakemaer.relais.reticulum.lxst.LxstConstants
import fr.sakemaer.relais.reticulum.lxst.OpusFrameRepacker
import fr.sakemaer.relais.reticulum.lxst.VoiceEchoSuppressor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Low-latency real-time 48 kHz Opus voice capture & playback pipeline for LXST.
 * Uses platform `MediaCodec` (`audio/opus`) on Android 10+ and falls back automatically
 * to [ConcentusOpusCodec] on Android 8–9 (API 26–28) or devices missing platform Opus.
 */
class AndroidOpusLxstAudioPipeline(
    context: Context,
    private val scope: CoroutineScope,
    private val onEncodedFrameReady: suspend (codecId: Int, frameBytes: ByteArray) -> Unit,
) {
    private val appContext = context.applicationContext
    private val running = AtomicBoolean(false)
    val isMuted = AtomicBoolean(false)
    val isTransmitAllowed = AtomicBoolean(true)

    @Volatile
    var activeProfile: LxstCallProfile = LxstCallProfile.DEFAULT
        private set

    private val configEpoch = AtomicInteger(0)
    private val repacker = OpusFrameRepacker.Repacker(LxstCallProfile.DEFAULT.frameTimeMs)
    private var captureJob: Job? = null
    private var playbackJob: Job? = null
    private var rxQueue: Channel<Pair<Int, ByteArray>>? = null

    @Volatile private var audioTrack: AudioTrack? = null
    @Volatile private var audioFocusRequest: AudioFocusRequest? = null

    private val echoSuppressor = VoiceEchoSuppressor(
        echoFloorGain = 0.08f,
        initialCouplingGain = 0.30f,
        minCouplingGain = 0.10f,
        maxCouplingGain = 0.90f,
        windowFrames = 16,
    ).apply { setEnabled(false) }

    fun setSpeakerphoneActive(active: Boolean) {
        echoSuppressor.setEnabled(active)
        Log.i(TAG, "Speakerphone residual echo suppressor enabled=$active")
    }

    fun updateProfile(profile: LxstCallProfile) {
        if (activeProfile != profile) {
            activeProfile = profile
            repacker.setTargetFrameMs(profile.frameTimeMs)
            configEpoch.incrementAndGet()
            Log.i(TAG, "Profile updated -> ${profile.shortLabel} (${profile.frameTimeMs}ms, ${profile.bitrateBps}bps)")
        }
    }

    fun setTransmitAllowed(allowed: Boolean) {
        val prev = isTransmitAllowed.getAndSet(allowed)
        if (!allowed && prev) repacker.reset()
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (!running.compareAndSet(false, true)) return
        echoSuppressor.reset()
        audioFocusRequest = AndroidCallAudioEffects.acquireVoipSession(appContext)
        val playMin = AudioTrack.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(FRAME_PCM_BYTES * 2)

        val track = buildLowLatencyAudioTrack(playMin)
        audioTrack = track

        val queue = Channel<Pair<Int, ByteArray>>(capacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        rxQueue = queue
        playbackJob = scope.launch(Dispatchers.IO) { runDecoderLoop(queue, track) }
        captureJob = scope.launch(Dispatchers.IO) { runCaptureAndEncodeLoop() }
    }

    private fun buildLowLatencyAudioTrack(playMin: Int): AudioTrack? {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val fmt = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE_HZ)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val lowLatency = runCatching {
            AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(fmt)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .setBufferSizeInBytes(playMin).setTransferMode(AudioTrack.MODE_STREAM)
                .build().also { it.play() }
        }.getOrNull()
        if (lowLatency != null) return lowLatency
        return runCatching {
            AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(fmt)
                .setBufferSizeInBytes(playMin * 2).setTransferMode(AudioTrack.MODE_STREAM)
                .build().also { it.play() }
        }.getOrNull()
    }

    fun playRemoteFrame(codecId: Int, frameBytes: ByteArray) {
        if (running.get() && frameBytes.isNotEmpty()) rxQueue?.trySend(codecId to frameBytes)
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        rxQueue?.close()
        rxQueue = null
        captureJob?.cancel()
        captureJob = null
        playbackJob?.cancel()
        playbackJob = null
        val t = audioTrack
        audioTrack = null
        runCatching { t?.stop() }
        runCatching { t?.release() }
        echoSuppressor.reset()
        echoSuppressor.setEnabled(false)
        val req = audioFocusRequest
        audioFocusRequest = null
        AndroidCallAudioEffects.releaseVoipSession(appContext, req)
    }

    @SuppressLint("MissingPermission")
    private suspend fun CoroutineScope.runCaptureAndEncodeLoop() {
        val recMin = AudioRecord.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(FRAME_PCM_BYTES * 2)

        val recorder = buildVoiceRecorder(recMin) ?: return
        val fx = AndroidCallAudioEffects.attachCaptureEffects(recorder.audioSessionId, TAG)

        var currentEpoch = configEpoch.get()
        var currentProfile = activeProfile
        repacker.setTargetFrameMs(currentProfile.frameTimeMs)
        var mcEncoder: MediaCodec? = AndroidOpusMediaCodecFactory.createOpusEncoder(currentProfile.bitrateBps, currentProfile.channels, SAMPLE_RATE_HZ)
        var swEncoder: ConcentusOpusCodec.StreamEncoder? = if (mcEncoder == null) {
            ConcentusOpusCodec.StreamEncoder(SAMPLE_RATE_HZ, currentProfile.channels, currentProfile.bitrateBps)
        } else null

        val pcmFrame = ByteArray(FRAME_PCM_BYTES)
        val info = MediaCodec.BufferInfo()
        var ptsUs = 0L

        runCatching { recorder.startRecording() }.onFailure { Log.e(TAG, "startRecording failed: ${it.message}") }
        try {
            while (isActive && running.get()) {
                if (!readExactFrame(recorder, pcmFrame)) break
                echoSuppressor.processNearEndInPlace(pcmFrame)
                val latestEpoch = configEpoch.get()
                if (latestEpoch != currentEpoch) {
                    currentEpoch = latestEpoch
                    currentProfile = activeProfile
                    runCatching { mcEncoder?.stop() }
                    runCatching { mcEncoder?.release() }
                    repacker.setTargetFrameMs(currentProfile.frameTimeMs)
                    mcEncoder = AndroidOpusMediaCodecFactory.createOpusEncoder(currentProfile.bitrateBps, currentProfile.channels, SAMPLE_RATE_HZ)
                    swEncoder = if (mcEncoder == null) {
                        ConcentusOpusCodec.StreamEncoder(SAMPLE_RATE_HZ, currentProfile.channels, currentProfile.bitrateBps)
                    } else null
                    ptsUs = 0L
                }
                if (!isTransmitAllowed.get() || isMuted.get()) {
                    repacker.reset()
                    continue
                }
                val encInput = if (currentProfile.channels >= 2) LxstPcmAudioConverter.monoPcm16ToStereo(pcmFrame) else pcmFrame
                val activeMc = mcEncoder
                if (activeMc != null) {
                    ptsUs = encodeWithMediaCodec(activeMc, info, encInput, ptsUs)
                } else {
                    val pkt = swEncoder?.encodePcm16Frame(encInput) ?: continue
                    emitRepacked(pkt)
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Capture loop stopped: ${t.message}")
        } finally {
            repacker.reset()
            runCatching { mcEncoder?.stop() }
            runCatching { mcEncoder?.release() }
            fx.release()
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        }
    }

    @SuppressLint("MissingPermission")
    private fun buildVoiceRecorder(recMin: Int): AudioRecord? {
        val fmt = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE_HZ)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()
        for (bufBytes in intArrayOf(recMin, recMin * 2)) {
            val rec = runCatching {
                AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(bufBytes)
                    .build()
            }.onFailure { Log.w(TAG, "AudioRecord build($bufBytes) failed: ${it.message}") }.getOrNull()
            if (rec != null && rec.state == AudioRecord.STATE_INITIALIZED) return rec
            runCatching { rec?.release() }
        }
        return null
    }

    private suspend fun encodeWithMediaCodec(
        codec: MediaCodec,
        info: MediaCodec.BufferInfo,
        encInput: ByteArray,
        ptsUs: Long,
    ): Long {
        var nextPts = ptsUs
        val inIdx = codec.dequeueInputBuffer(10_000L)
        if (inIdx >= 0) {
            val inBuf = codec.getInputBuffer(inIdx)
            if (inBuf != null && encInput.size <= inBuf.capacity()) {
                inBuf.clear()
                inBuf.put(encInput, 0, encInput.size)
                codec.queueInputBuffer(inIdx, 0, encInput.size, nextPts, 0)
                nextPts += FRAME_DURATION_US
            }
        }
        while (running.get()) {
            val outIdx = codec.dequeueOutputBuffer(info, 2_000L)
            if (outIdx >= 0) {
                val outBuf = codec.getOutputBuffer(outIdx)
                val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                if (!isConfig && info.size > 0 && outBuf != null && isTransmitAllowed.get() && !isMuted.get()) {
                    val packet = ByteArray(info.size)
                    outBuf.position(info.offset)
                    outBuf.get(packet)
                    emitRepacked(packet)
                }
                codec.releaseOutputBuffer(outIdx, false)
            } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                break
            }
        }
        return nextPts
    }

    private suspend fun emitRepacked(packet: ByteArray) {
        for (wireFrame in repacker.push(packet)) {
            if (!isTransmitAllowed.get() || isMuted.get()) break
            onEncodedFrameReady(LxstConstants.CODEC_OPUS, wireFrame)
        }
    }

    private fun readExactFrame(recorder: AudioRecord, dst: ByteArray): Boolean {
        var offset = 0
        while (offset < dst.size && running.get()) {
            val n = recorder.read(dst, offset, dst.size - offset)
            if (n <= 0) return false
            offset += n
        }
        return offset == dst.size
    }

    private suspend fun CoroutineScope.runDecoderLoop(queue: Channel<Pair<Int, ByteArray>>, track: AudioTrack?) {
        if (track == null) {
            for (ignored in queue) if (!isActive || !running.get()) break
            return
        }
        var mcDecoder: MediaCodec? = AndroidOpusMediaCodecFactory.createOpusDecoder(SAMPLE_RATE_HZ)
        var swDecoder: ConcentusOpusCodec.StreamDecoder? = if (mcDecoder == null) {
            ConcentusOpusCodec.StreamDecoder(SAMPLE_RATE_HZ, 1)
        } else null
        var decodedChannels = 1
        val info = MediaCodec.BufferInfo()
        var ptsUs = 0L

        try {
            for ((codecId, frameBytes) in queue) {
                if (!isActive || !running.get()) break
                when (codecId) {
                    LxstConstants.CODEC_OPUS -> {
                        val dec = mcDecoder
                        if (dec != null) {
                            val res = decodeWithMediaCodec(dec, info, frameBytes, ptsUs, decodedChannels, track)
                            ptsUs = res.first
                            decodedChannels = res.second
                        } else {
                            val sw = swDecoder ?: ConcentusOpusCodec.StreamDecoder(SAMPLE_RATE_HZ, 1).also { swDecoder = it }
                            val mono = sw.decodePacketToMonoPcm16(frameBytes)
                            if (mono != null && mono.isNotEmpty()) writeToSpeaker(track, mono)
                        }
                    }
                    LxstConstants.CODEC_RAW -> {
                        val mono = LxstPcmAudioConverter.decodeLxstRawToMonoPcm16(frameBytes)
                        if (mono != null && mono.isNotEmpty()) writeToSpeaker(track, mono)
                    }
                }
            }
        } catch (_: Throwable) {
        } finally {
            runCatching { mcDecoder?.stop() }
            runCatching { mcDecoder?.release() }
        }
    }

    private fun decodeWithMediaCodec(
        dec: MediaCodec,
        info: MediaCodec.BufferInfo,
        frameBytes: ByteArray,
        ptsUs: Long,
        currentChannels: Int,
        track: AudioTrack,
    ): Pair<Long, Int> {
        var nextPts = ptsUs
        var ch = currentChannels
        val inIdx = dec.dequeueInputBuffer(10_000L)
        if (inIdx >= 0) {
            val inBuf = dec.getInputBuffer(inIdx)
            if (inBuf != null && frameBytes.size <= inBuf.capacity()) {
                inBuf.clear()
                inBuf.put(frameBytes)
                dec.queueInputBuffer(inIdx, 0, frameBytes.size, nextPts, 0)
                nextPts += FRAME_DURATION_US
            }
        }
        var drain = true
        while (drain && running.get()) {
            val outIdx = dec.dequeueOutputBuffer(info, 2_000L)
            when {
                outIdx >= 0 -> {
                    val outBuf = dec.getOutputBuffer(outIdx)
                    if (info.size > 0 && outBuf != null) {
                        val pcm = ByteArray(info.size)
                        outBuf.position(info.offset)
                        outBuf.get(pcm)
                        val mono = if (ch >= 2) LxstPcmAudioConverter.downmixInterleavedToMonoPcm16(pcm, ch) else pcm
                        if (mono.isNotEmpty()) writeToSpeaker(track, mono)
                    }
                    dec.releaseOutputBuffer(outIdx, false)
                }
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    ch = runCatching { dec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(1).coerceAtLeast(1)
                }
                else -> drain = false
            }
        }
        return nextPts to ch
    }

    private fun writeToSpeaker(track: AudioTrack, mono: ByteArray) {
        echoSuppressor.onFarEndPlayed(mono)
        runCatching { track.write(mono, 0, mono.size) }
    }

    companion object {
        private const val TAG = "RelaisLxstAudio"
        private const val SAMPLE_RATE_HZ = 48_000
        private const val FRAME_SAMPLES = 960
        private const val FRAME_PCM_BYTES = FRAME_SAMPLES * 2
        private const val FRAME_DURATION_US = 20_000L
    }
}
