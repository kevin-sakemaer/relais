package fr.sakemaer.relais.reticulum.audio

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Configures and starts Android [MediaCodec] Opus encoder/decoder instances (API 29+).
 * Callers automatically fall back to [ConcentusOpusCodec] on API 26–28 or when unavailable.
 */
object AndroidOpusMediaCodecFactory {

    private const val TAG = "RelaisLxstAudio"

    fun createOpusEncoder(
        bitrateBps: Int,
        channels: Int,
        sampleRateHz: Int = 48_000,
    ): MediaCodec? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching {
            val ch = channels.coerceIn(1, 2)
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, sampleRateHz, ch).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 8192)
                setInteger(MediaFormat.KEY_COMPLEXITY, 5)
            }
            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS).apply {
                configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
        }.onFailure { err ->
            Log.w(TAG, "createOpusEncoder(bitrate=$bitrateBps, ch=$channels) unavailable: ${err.message}")
        }.getOrNull()
    }

    fun createOpusDecoder(sampleRateHz: Int = 48_000): MediaCodec? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching {
            val csd0 = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("OpusHead".toByteArray(Charsets.US_ASCII))
                put(1) // version
                put(1) // channels
                putShort(0) // pre-skip
                putInt(sampleRateHz)
                putShort(0) // output gain
                put(0) // channel mapping family
                flip()
            }
            val csd1 = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply {
                putLong(0L)
                flip()
            }
            val csd2 = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply {
                putLong(0L)
                flip()
            }
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, sampleRateHz, 1).apply {
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 4096)
                setByteBuffer("csd-0", csd0)
                setByteBuffer("csd-1", csd1)
                setByteBuffer("csd-2", csd2)
            }
            MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS).apply {
                configure(fmt, null, null, 0)
                start()
            }
        }.getOrNull()
    }
}
