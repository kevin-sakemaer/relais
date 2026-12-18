package fr.sakemaer.relais.reticulum.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.util.Log

/**
 * Encapsulates Android VoIP session audio focus, communication routing cleanup,
 * and platform hardware echo/noise capture effects.
 */
internal object AndroidCallAudioEffects {

    data class CaptureEffects(
        val aec: AcousticEchoCanceler?,
        val ns: NoiseSuppressor?,
    ) {
        fun release() {
            runCatching { aec?.release() }
            runCatching { ns?.release() }
        }
    }

    fun acquireVoipSession(context: Context): AudioFocusRequest? = runCatching {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return null
        am.mode = AudioManager.MODE_IN_COMMUNICATION
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .build()
        am.requestAudioFocus(req)
        req
    }.getOrNull()

    fun releaseVoipSession(context: Context, focusRequest: AudioFocusRequest?) {
        runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            if (focusRequest != null) {
                runCatching { am.abandonAudioFocusRequest(focusRequest) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching { am.clearCommunicationDevice() }
            } else {
                @Suppress("DEPRECATION")
                am.isBluetoothScoOn = false
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = false
            }
            am.mode = AudioManager.MODE_NORMAL
        }
    }

    fun attachCaptureEffects(audioSessionId: Int, tag: String): CaptureEffects {
        val aecAvail = AcousticEchoCanceler.isAvailable()
        val aec = if (aecAvail) {
            runCatching { AcousticEchoCanceler.create(audioSessionId)?.apply { enabled = true } }.getOrNull()
        } else null
        val nsAvail = NoiseSuppressor.isAvailable()
        val ns = if (nsAvail) {
            runCatching { NoiseSuppressor.create(audioSessionId)?.apply { enabled = true } }.getOrNull()
        } else null
        Log.i(
            tag,
            "Capture FX session=$audioSessionId aecAvail=$aecAvail aecEnabled=${aec?.enabled} " +
                "nsAvail=$nsAvail nsEnabled=${ns?.enabled}",
        )
        return CaptureEffects(aec = aec, ns = ns)
    }
}
