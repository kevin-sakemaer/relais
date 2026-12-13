package fr.sakemaer.relais.features.location.data

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import fr.sakemaer.relais.service.RelaisNodeService

/**
 * Schedules `AlarmManager.setAndAllowWhileIdle` safety wakeups targeting [RelaisNodeService]
 * so long clock-aligned intervals keep ticking across Android Doze without holding a continuous GNSS lock.
 */
class LiveLocationAlarmScheduler(context: Context) {

    private val appContext = context.applicationContext
    private val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
    private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager

    fun scheduleSlotAlarm(triggerAtWallMs: Long) {
        val am = alarmManager ?: return
        val delayMs = (triggerAtWallMs - System.currentTimeMillis()).coerceAtLeast(1_000L)
        runCatching {
            am.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + delayMs,
                slotPendingIntent(),
            )
        }
    }

    fun cancel() {
        runCatching { alarmManager?.cancel(slotPendingIntent()) }
    }

    suspend fun <T> withWakeLock(timeoutMs: Long, block: suspend () -> T): T {
        val wl = runCatching {
            powerManager?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)?.apply {
                setReferenceCounted(false)
                acquire(timeoutMs.coerceIn(5_000L, 45_000L))
            }
        }.getOrNull()
        return try {
            block()
        } finally {
            runCatching { if (wl?.isHeld == true) wl.release() }
        }
    }

    private fun slotPendingIntent(): PendingIntent = PendingIntent.getForegroundService(
        appContext,
        RC_LIVE_LOC_SLOT,
        Intent(appContext, RelaisNodeService::class.java).apply {
            action = RelaisNodeService.ACTION_LIVE_LOCATION_SLOT_TICK
        },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        private const val RC_LIVE_LOC_SLOT = 4105
        private const val WAKE_LOCK_TAG = "relais:live_loc_slot"
    }
}
