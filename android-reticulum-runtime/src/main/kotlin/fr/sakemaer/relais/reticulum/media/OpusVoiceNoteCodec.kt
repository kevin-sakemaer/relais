package fr.sakemaer.relais.reticulum.media

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.Build
import fr.sakemaer.relais.reticulum.audio.ConcentusOpusCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Push-to-talk voice note recorder & player using RFC 7845 **Ogg/Opus** (`AM_OPUS_OGG = 0x10`).
 * Uses `MediaCodec` on API 29+ with transparent [ConcentusOpusCodec] fallback on API 26–28.
 */
object OpusVoiceNoteCodec {

    private const val SAMPLE_RATE_HZ = 48_000
    private const val LEGACY_SAMPLE_RATE_HZ = 16_000
    private const val BITRATE_BPS = 24_000
    private const val MAX_VOICE_NOTE_MS = 60_000L

    class RecorderSession {
        private val recording = AtomicBoolean(false)
        private val pcmOut = ByteArrayOutputStream()
        private var worker: Thread? = null
        private var startedAtMs = 0L

        @SuppressLint("MissingPermission")
        fun start(): Boolean {
            if (!recording.compareAndSet(false, true)) return false
            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(3840)
            val ar = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2,
            )
            if (ar.state != AudioRecord.STATE_INITIALIZED) {
                ar.release()
                recording.set(false)
                return false
            }
            startedAtMs = System.currentTimeMillis()
            pcmOut.reset()
            ar.startRecording()
            worker = Thread {
                val buf = ByteArray(1920)
                try {
                    while (recording.get() && (System.currentTimeMillis() - startedAtMs) < MAX_VOICE_NOTE_MS) {
                        val n = ar.read(buf, 0, buf.size)
                        if (n > 0) pcmOut.write(buf, 0, n)
                    }
                } finally {
                    runCatching { ar.stop() }
                    runCatching { ar.release() }
                }
            }.apply { start() }
            return true
        }

        fun cancel() {
            if (recording.compareAndSet(true, false)) {
                runCatching { worker?.join(1000) }
                worker = null
                pcmOut.reset()
            }
        }

        fun elapsedMs(): Long = if (recording.get()) (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L) else 0L

        fun stopAndEncode(): Pair<Int, ByteArray>? {
            if (!recording.compareAndSet(true, false)) return null
            runCatching { worker?.join(1500) }
            worker = null
            val pcm = pcmOut.toByteArray()
            if (pcm.size < 3840) return null
            val packets = encodePcmToOpusPackets(pcm)
                ?: ConcentusOpusCodec.encodeAllPcm16(pcm, SAMPLE_RATE_HZ, 1, BITRATE_BPS).takeIf { it.isNotEmpty() }
            if (!packets.isNullOrEmpty()) {
                val ogg = OggOpusContainer.mux(packets, inputSampleRateHz = SAMPLE_RATE_HZ, channels = 1)
                return LxmfAttachmentsCodec.AUDIO_MODE_OPUS to ogg
            }
            return LxmfAttachmentsCodec.AUDIO_MODE_PCM_FALLBACK to pcm
        }
    }

    private fun encodePcmToOpusPackets(pcmBytes: ByteArray): List<ByteArray>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching {
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, SAMPLE_RATE_HZ, 1).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, BITRATE_BPS)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 8192)
                setInteger(MediaFormat.KEY_COMPLEXITY, 5)
            }
            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
            codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val packets = ArrayList<ByteArray>()
            val info = MediaCodec.BufferInfo()
            var offset = 0
            var eosSent = false
            val deadline = System.currentTimeMillis() + 5_000L
            try {
                while (System.currentTimeMillis() < deadline) {
                    if (!eosSent) {
                        val inIdx = codec.dequeueInputBuffer(10_000L)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx)!!
                            inBuf.clear()
                            if (offset >= pcmBytes.size) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                eosSent = true
                            } else {
                                val chunk = minOf(1920, inBuf.remaining(), pcmBytes.size - offset)
                                inBuf.put(pcmBytes, offset, chunk)
                                val ptsUs = (offset.toLong() * 1_000_000L) / (SAMPLE_RATE_HZ * 2L)
                                codec.queueInputBuffer(inIdx, 0, chunk, ptsUs, 0)
                                offset += chunk
                            }
                        }
                    }
                    val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                    if (outIdx >= 0) {
                        val outBuf = codec.getOutputBuffer(outIdx)!!
                        if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0) {
                            val pkt = ByteArray(info.size)
                            outBuf.position(info.offset)
                            outBuf.get(pkt)
                            packets.add(pkt)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                    } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER && eosSent) {
                        break
                    }
                }
            } finally {
                runCatching { codec.stop() }
                runCatching { codec.release() }
            }
            packets
        }.getOrNull()
    }

    fun decodeToPcm16(mode: Int, bytes: ByteArray): Pair<Int, ByteArray>? = when {
        OggOpusContainer.isOggContainer(bytes) -> {
            val info = OggOpusContainer.demuxWithInfo(bytes) ?: return null
            val decoded = ConcentusOpusCodec.decodeAllPacketsToMonoPcm16(info.packets, SAMPLE_RATE_HZ, info.channels)
                ?: decodeOpusPacketsToPcm(info.packets, SAMPLE_RATE_HZ, info.channels)
                ?: return null
            val skipBytes = info.preSkip * 2
            val trimmed = if (skipBytes > 0 && decoded.size > skipBytes) {
                decoded.copyOfRange(skipBytes, decoded.size)
            } else {
                decoded
            }
            SAMPLE_RATE_HZ to trimmed
        }
        LxmfAttachmentsCodec.isCodec2Mode(mode) -> null
        mode == LxmfAttachmentsCodec.AUDIO_MODE_OPUS -> {
            val packets = parseLengthPrefixedPackets(bytes)
            val decoded = ConcentusOpusCodec.decodeAllPacketsToMonoPcm16(packets, LEGACY_SAMPLE_RATE_HZ, 1)
                ?: decodeOpusPacketsToPcm(packets, LEGACY_SAMPLE_RATE_HZ, 1)
                ?: return null
            LEGACY_SAMPLE_RATE_HZ to decoded
        }
        mode == LxmfAttachmentsCodec.AUDIO_MODE_PCM_FALLBACK -> LEGACY_SAMPLE_RATE_HZ to bytes
        else -> null
    }

    fun estimateDurationMs(mode: Int, bytes: ByteArray): Long {
        OggOpusContainer.demuxWithInfo(bytes)?.let { info ->
            val rawSamples48k = info.packets.sumOf { OggOpusContainer.opusPacketDurationSamples48k(it) }
            val effectiveSamples = (rawSamples48k - info.preSkip).coerceAtLeast(0L)
            if (effectiveSamples > 0L) return (effectiveSamples * 1000L) / SAMPLE_RATE_HZ
        }
        val (sr, pcm) = decodeToPcm16(mode, bytes) ?: return 0L
        return (pcm.size.toLong() * 1000L) / (sr * 2L)
    }

    fun playEncodedAsync(mode: Int, bytes: ByteArray) {
        Thread {
            val (sampleRate, pcm) = decodeToPcm16(mode, bytes) ?: return@Thread
            if (pcm.size < 2) return@Thread
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(pcm.size.coerceAtLeast(3840))
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            runCatching {
                track.write(pcm, 0, pcm.size)
                track.play()
                val durMs = (pcm.size.toLong() * 1000L) / (sampleRate * 2L)
                Thread.sleep(durMs + 200L)
                track.stop()
            }
            runCatching { track.release() }
        }.start()
    }

    private fun parseLengthPrefixedPackets(framed: ByteArray): List<ByteArray> {
        val packets = ArrayList<ByteArray>()
        var pos = 0
        while (pos + 2 <= framed.size) {
            val len = ((framed[pos].toInt() and 0xFF) shl 8) or (framed[pos + 1].toInt() and 0xFF)
            pos += 2
            if (len <= 0 || pos + len > framed.size) break
            packets.add(framed.copyOfRange(pos, pos + len))
            pos += len
        }
        return packets
    }

    private fun decodeOpusPacketsToPcm(
        packets: List<ByteArray>,
        sampleRateHz: Int,
        channels: Int = 1,
    ): ByteArray? {
        if (packets.isEmpty() || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val ch = channels.coerceIn(1, 2)
        return runCatching {
            val csd0 = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("OpusHead".toByteArray(Charsets.US_ASCII))
                put(1); put(ch.toByte()); putShort(0); putInt(sampleRateHz); putShort(0); put(0)
                flip()
            }
            val csd1 = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply { putLong(0L); flip() }
            val csd2 = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply { putLong(0L); flip() }
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, sampleRateHz, ch).apply {
                setByteBuffer("csd-0", csd0)
                setByteBuffer("csd-1", csd1)
                setByteBuffer("csd-2", csd2)
            }
            val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
            codec.configure(fmt, null, null, 0)
            codec.start()
            val out = ByteArrayOutputStream()
            val info = MediaCodec.BufferInfo()
            var pktIdx = 0
            var eosSent = false
            var eosTryAgain = 0
            var ptsUs = 0L
            val deadline = System.currentTimeMillis() + 5_000L
            try {
                while (System.currentTimeMillis() < deadline) {
                    if (!eosSent) {
                        val inIdx = codec.dequeueInputBuffer(10_000L)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx)!!
                            inBuf.clear()
                            if (pktIdx >= packets.size) {
                                codec.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                eosSent = true
                            } else {
                                val pkt = packets[pktIdx++]
                                inBuf.put(pkt)
                                codec.queueInputBuffer(inIdx, 0, pkt.size, ptsUs, 0)
                                ptsUs += 20_000L
                            }
                        }
                    }
                    val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                    if (outIdx >= 0) {
                        eosTryAgain = 0
                        val outBuf = codec.getOutputBuffer(outIdx)!!
                        if (info.size > 0) {
                            val pcmChunk = ByteArray(info.size)
                            outBuf.position(info.offset)
                            outBuf.get(pcmChunk)
                            out.write(pcmChunk)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                    } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER && eosSent) {
                        eosTryAgain++
                        if (eosTryAgain >= 25) break
                    }
                }
            } finally {
                runCatching { codec.stop() }
                runCatching { codec.release() }
            }
            out.toByteArray().takeIf { it.isNotEmpty() }
        }.getOrNull()
    }
}
