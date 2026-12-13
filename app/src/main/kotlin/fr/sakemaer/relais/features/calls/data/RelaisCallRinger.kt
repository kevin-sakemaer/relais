package fr.sakemaer.relais.features.calls.data

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings

class RelaisCallRinger(context: Context) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()

    private var activeMediaPlayer: MediaPlayer? = null
    private var activeToneGen: ToneGenerator? = null
    private var activeFocusRequest: AudioFocusRequest? = null
    private var activeWakeLock: PowerManager.WakeLock? = null
    private var isVibrating = false
    private var isToneLooping = false

    private val autoStopRunnable = Runnable { stopRinging() }

    private val fallbackToneRunnable = object : Runnable {
        override fun run() {
            val tg = synchronized(lock) { if (!isToneLooping) return; activeToneGen } ?: return
            runCatching { tg.startTone(ToneGenerator.TONE_SUP_RINGTONE, 1_000) }
            mainHandler.postDelayed(this, 3_000L)
        }
    }

    fun startRinging() {
        synchronized(lock) {
            stopRingingLocked()
            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            val filter = runCatching { nm?.currentInterruptionFilter }.getOrDefault(NotificationManager.INTERRUPTION_FILTER_ALL)
            if (filter == NotificationManager.INTERRUPTION_FILTER_NONE || filter == NotificationManager.INTERRUPTION_FILTER_ALARMS) {
                return
            }
            val am = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val ringerMode = runCatching { am?.ringerMode }.getOrNull() ?: AudioManager.RINGER_MODE_NORMAL
            if (ringerMode == AudioManager.RINGER_MODE_SILENT) return

            acquireWakeLockLocked()
            mainHandler.removeCallbacks(autoStopRunnable)
            mainHandler.postDelayed(autoStopRunnable, 60_000L)

            startVibrationLocked()
            if (ringerMode == AudioManager.RINGER_MODE_NORMAL && am != null) {
                val vol = runCatching { am.getStreamVolume(AudioManager.STREAM_RING) }.getOrDefault(1)
                if (vol > 0) startRingtoneAudioLocked(am)
            }
        }
    }

    fun stopRinging() {
        synchronized(lock) { stopRingingLocked() }
    }

    private fun stopRingingLocked() {
        mainHandler.removeCallbacks(autoStopRunnable)
        mainHandler.removeCallbacks(fallbackToneRunnable)
        isToneLooping = false
        activeMediaPlayer?.let { mp ->
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.release() }
        }
        activeMediaPlayer = null
        activeToneGen?.let { tg ->
            runCatching { tg.stopTone() }
            runCatching { tg.release() }
        }
        activeToneGen = null
        if (isVibrating) {
            isVibrating = false
            runCatching { resolveVibrator()?.cancel() }
        }
        activeFocusRequest?.let { req ->
            val am = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            runCatching { am?.abandonAudioFocusRequest(req) }
        }
        activeFocusRequest = null
        activeWakeLock?.let { wl -> runCatching { if (wl.isHeld) wl.release() } }
        activeWakeLock = null
    }

    private fun startRingtoneAudioLocked(am: AudioManager) {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attrs)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener { }
            .build()
        runCatching { am.requestAudioFocus(req) }
        activeFocusRequest = req

        val uri = runCatching { RingtoneManager.getActualDefaultRingtoneUri(appContext, RingtoneManager.TYPE_RINGTONE) }.getOrNull()
            ?: Settings.System.DEFAULT_RINGTONE_URI
        if (uri != null) {
            val mp = MediaPlayer()
            val ok = runCatching {
                mp.setAudioAttributes(attrs)
                mp.isLooping = true
                mp.setDataSource(appContext, uri)
                mp.setOnErrorListener { _, _, _ -> stopRinging(); true }
                mp.prepare()
                mp.start()
                activeMediaPlayer = mp
                true
            }.getOrElse {
                runCatching { mp.release() }
                false
            }
            if (ok) return
        }

        val tg = runCatching { ToneGenerator(AudioManager.STREAM_RING, 85) }.getOrNull()
        if (tg != null) {
            activeToneGen = tg
            isToneLooping = true
            mainHandler.post(fallbackToneRunnable)
        }
    }

    private fun startVibrationLocked() {
        val vibrator = resolveVibrator() ?: return
        if (!runCatching { vibrator.hasVibrator() }.getOrDefault(false)) return
        val effect = VibrationEffect.createWaveform(longArrayOf(0L, 800L, 1_200L), 0)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_RINGTONE))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(effect)
            }
            isVibrating = true
        }
    }

    private fun resolveVibrator(): Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            appContext.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }

    private fun acquireWakeLockLocked() {
        val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        runCatching {
            activeWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Relais:IncomingCallRinger").apply {
                setReferenceCounted(false)
                acquire(60_000L)
            }
        }
    }
}
