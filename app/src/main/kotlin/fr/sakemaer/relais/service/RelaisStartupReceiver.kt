package fr.sakemaer.relais.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import fr.sakemaer.relais.data.db.IdentityAndSettingsDao
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.util.concurrent.TimeUnit

/**
 * Restarts [RelaisNodeService] automatically on device boot, user unlock, app update,
 * or task-removal self-heal alarm when onboarding has been completed.
 */
class RelaisStartupReceiver : BroadcastReceiver(), KoinComponent {

    private val identityDao: IdentityAndSettingsDao by inject()

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in HANDLED_ACTIONS) return
        if (!identityDao.isOnboardingDone()) return

        scheduleWatchdog(context)
        val started = runCatching {
            RelaisNodeService.ensureRunning(context)
            true
        }.getOrDefault(false)
        if (!started) {
            runCatching {
                WorkManager.getInstance(context.applicationContext)
                    .enqueue(OneTimeWorkRequestBuilder<RelaisServiceWatchdogWorker>().build())
            }
        }
    }

    companion object {
        const val ACTION_SELF_HEAL = "fr.sakemaer.relais.ACTION_SELF_HEAL"
        private const val WATCHDOG_WORK_NAME = "relais_node_watchdog"

        private val HANDLED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_USER_UNLOCKED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON",
            ACTION_SELF_HEAL,
        )

        fun scheduleWatchdog(context: Context) {
            val req = PeriodicWorkRequestBuilder<RelaisServiceWatchdogWorker>(15, TimeUnit.MINUTES)
                .build()
            runCatching {
                WorkManager.getInstance(context.applicationContext)
                    .enqueueUniquePeriodicWork(WATCHDOG_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, req)
            }
        }
    }
}
