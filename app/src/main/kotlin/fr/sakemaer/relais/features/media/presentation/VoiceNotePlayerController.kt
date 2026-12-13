package fr.sakemaer.relais.features.media.presentation

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.media.OpusVoiceNoteCodec
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.media.domain.repository.AttachmentContentReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.coroutines.resume

class VoiceNotePlayerController(
    private val context: Context,
    private val attachmentReader: AttachmentContentReader,
    private val scope: CoroutineScope,
) {
    var playingMessageHash by mutableStateOf<String?>(null)
        private set

    private var playJob: Job? = null
    private var activeTrack: AudioTrack? = null
    private var activeMediaPlayer: MediaPlayer? = null

    fun togglePlay(
        messageHash: String,
        attachmentPath: String,
        attachmentMime: String = "audio/ogg",
        attachmentName: String = "voice.ogg",
    ) {
        if (playingMessageHash == messageHash) {
            stop()
            return
        }
        stop()
        playingMessageHash = messageHash
        playJob = scope.launch(Dispatchers.IO) {
            try {
                if (attachmentMime == "audio/codec2") {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(
                            context,
                            context.getString(R.string.voice_codec2_unsupported),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                    return@launch
                }
                val bytes = attachmentReader.readBytes(attachmentPath) ?: return@launch
                val mode = if (attachmentMime == "audio/pcm") {
                    LxmfAttachmentsCodec.AUDIO_MODE_PCM_FALLBACK
                } else {
                    LxmfAttachmentsCodec.AUDIO_MODE_OPUS
                }
                val decoded = OpusVoiceNoteCodec.decodeToPcm16(mode, bytes)
                if (decoded != null) {
                    val (sampleRate, pcm) = decoded
                    if (pcm.size < 2 || !isActive) return@launch
                    playStreamPcm(sampleRate, pcm) { isActive }
                } else {
                    playWithMediaPlayer(attachmentPath, attachmentName)
                }
            } finally {
                releaseAudioResources()
                if (playingMessageHash == messageHash) playingMessageHash = null
            }
        }
    }

    private fun playStreamPcm(sampleRate: Int, pcm: ByteArray, keepPlaying: () -> Boolean) {
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(8192)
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
            .setBufferSizeInBytes(minBuf)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        activeTrack = track
        track.play()
        var offset = 0
        while (offset < pcm.size && keepPlaying()) {
            val chunkLen = minOf(8192, pcm.size - offset)
            val written = track.write(pcm, offset, chunkLen)
            if (written <= 0) break
            offset += written
        }
        runCatching { track.stop() }
    }

    private suspend fun playWithMediaPlayer(attachmentPath: String, attachmentName: String) {
        val ext = attachmentName.substringAfterLast('.', "ogg")
            .replace(Regex("[^a-zA-Z0-9]"), "")
            .ifBlank { "ogg" }
        val tmpFile = File(context.cacheDir, "audio_${UUID.randomUUID()}.$ext")
        try {
            if (!attachmentReader.exportToTempFile(attachmentPath, tmpFile.absolutePath)) return
            suspendCancellableCoroutine { cont ->
                val mp = MediaPlayer()
                activeMediaPlayer = mp
                mp.setOnCompletionListener {
                    if (cont.isActive) cont.resume(Unit)
                }
                mp.setOnErrorListener { _, _, _ ->
                    if (cont.isActive) cont.resume(Unit)
                    true
                }
                cont.invokeOnCancellation {
                    runCatching { mp.stop() }
                    runCatching { mp.release() }
                }
                runCatching {
                    mp.setDataSource(tmpFile.absolutePath)
                    mp.prepare()
                    mp.start()
                }.onFailure {
                    if (cont.isActive) cont.resume(Unit)
                }
            }
        } finally {
            tmpFile.delete()
        }
    }

    private fun releaseAudioResources() {
        runCatching { activeTrack?.stop() }
        runCatching { activeTrack?.release() }
        activeTrack = null
        runCatching { activeMediaPlayer?.stop() }
        runCatching { activeMediaPlayer?.release() }
        activeMediaPlayer = null
    }

    fun stop() {
        playJob?.cancel()
        playJob = null
        releaseAudioResources()
        playingMessageHash = null
    }
}
