package fr.sakemaer.relais.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.os.IBinder
import android.os.SystemClock
import androidx.core.content.ContextCompat
import fr.sakemaer.relais.R
import fr.sakemaer.relais.data.db.IdentityAndSettingsDao
import fr.sakemaer.relais.data.db.RelaisDatabase
import fr.sakemaer.relais.data.db.RelaisVault
import fr.sakemaer.relais.features.media.data.RelaisVideoPreviewExtractor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/**
 * Persistent always-on Reticulum node service (`remoteMessaging`, `stopWithTask=false`, `START_STICKY`).
 * Receives messages & calls even when app UI is closed or device just rebooted, and resumes
 * active/unlimited live-location sessions across kills and reboots.
 */
class RelaisNodeService : Service() {

    private val engineCoordinator: RelaisNodeEngineCoordinator by inject()
    private val notificationPresenter: RelaisNotificationPresenter by inject()
    private val identityDao: IdentityAndSettingsDao by inject()
    private val db: RelaisDatabase by inject()
    private val vault: RelaisVault by inject()

    @Volatile
    private var lastActiveNetworkHandle: Long? = null
    private var networkCallbackRegistered = false
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val handle = network.networkHandle
            val prev = lastActiveNetworkHandle
            val switched = prev != null && prev != handle
            lastActiveNetworkHandle = handle
            engineCoordinator.onConnectivityChanged(networkSwitched = switched)
        }
        override fun onLost(network: Network) {
            if (lastActiveNetworkHandle == network.networkHandle) {
                lastActiveNetworkHandle = null
                engineCoordinator.onConnectivityLost()
            } else {
                engineCoordinator.publishSnapshot()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        notificationPresenter.createChannels()
        notificationPresenter.startOrUpdateForeground(
            service = this,
            subtitle = getString(R.string.service_notif_offline),
            includeConnectedDevice = false,
            includeLocation = false,
            includeMicrophone = false,
        )
        registerNetworkCallback()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_HANGUP_CALL -> engineCoordinator.callCoordinator.hangupCall(engineCoordinator.serviceScope)
            ACTION_STOP_ALL_LIVE_LOCATION -> {
                engineCoordinator.liveLocationCoordinator.stopAll()
                engineCoordinator.refreshForegroundNotification()
            }
            ACTION_RELOAD_INTERFACES -> engineCoordinator.serviceScope.launch {
                engineCoordinator.reloadInterfaces()
            }
            ACTION_SYNC_NOW -> engineCoordinator.serviceScope.launch {
                engineCoordinator.syncPropagationNow()
            }
            ACTION_REFRESH_LIVE_LOCATION -> {
                engineCoordinator.liveLocationCoordinator.refreshTrackingState()
                engineCoordinator.refreshForegroundNotification()
            }
            ACTION_LIVE_LOCATION_SLOT_TICK -> engineCoordinator.liveLocationCoordinator.onSlotAlarmWakeup()
            ACTION_RESTART_NODE -> engineCoordinator.serviceScope.launch {
                engineCoordinator.restartForIdentityChange(this@RelaisNodeService)
            }
            else -> Unit
        }
        if (identityDao.isOnboardingDone()) {
            engineCoordinator.serviceScope.launch {
                runCatching { vault.attachments.migrateLegacyAttachments() }
                engineCoordinator.ensureStarted(this@RelaisNodeService)
                engineCoordinator.serviceScope.launch(Dispatchers.IO) {
                    runCatching { fr.sakemaer.relais.data.db.RelaisVaultTextMigrator.migrateLegacyRows(db) }
                    runCatching { RelaisVideoPreviewExtractor.backfillMissingVideoPreviews(applicationContext, db) }
                }
            }
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (!identityDao.isOnboardingDone()) return
        // Self-heal alarm for aggressive OEM task killers on swipe-kill
        val am = getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = PendingIntent.getBroadcast(
            applicationContext,
            RC_SELF_HEAL,
            Intent(applicationContext, RelaisStartupReceiver::class.java).apply {
                action = RelaisStartupReceiver.ACTION_SELF_HEAL
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        runCatching {
            am.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + 3_000L,
                pi,
            )
        }
    }

    override fun onDestroy() {
        unregisterNetworkCallback()
        engineCoordinator.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun registerNetworkCallback() {
        if (networkCallbackRegistered) return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching {
            cm.registerDefaultNetworkCallback(networkCallback)
            networkCallbackRegistered = true
        }
    }

    private fun unregisterNetworkCallback() {
        if (!networkCallbackRegistered) return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching { cm.unregisterNetworkCallback(networkCallback) }
        networkCallbackRegistered = false
    }

    companion object {
        const val ACTION_START = "fr.sakemaer.relais.ACTION_START"
        const val ACTION_HANGUP_CALL = "fr.sakemaer.relais.ACTION_HANGUP_CALL"
        const val ACTION_STOP_ALL_LIVE_LOCATION = "fr.sakemaer.relais.ACTION_STOP_ALL_LIVE_LOC"
        const val ACTION_RELOAD_INTERFACES = "fr.sakemaer.relais.ACTION_RELOAD_INTERFACES"
        const val ACTION_SYNC_NOW = "fr.sakemaer.relais.ACTION_SYNC_NOW"
        const val ACTION_REFRESH_LIVE_LOCATION = "fr.sakemaer.relais.ACTION_REFRESH_LIVE_LOC"
        const val ACTION_LIVE_LOCATION_SLOT_TICK = "fr.sakemaer.relais.ACTION_LIVE_LOC_SLOT_TICK"
        const val ACTION_RESTART_NODE = "fr.sakemaer.relais.ACTION_RESTART_NODE"

        const val EXTRA_CONVERSATION_ID = "conversation_id"
        private const val RC_SELF_HEAL = 4100

        fun ensureRunning(context: Context) {
            val intent = Intent(context.applicationContext, RelaisNodeService::class.java).apply {
                action = ACTION_START
            }
            runCatching { ContextCompat.startForegroundService(context.applicationContext, intent) }
        }

        fun sendAction(context: Context, action: String, fill: Intent.() -> Unit = {}) {
            val intent = Intent(context.applicationContext, RelaisNodeService::class.java).apply {
                this.action = action
                fill()
            }
            runCatching { ContextCompat.startForegroundService(context.applicationContext, intent) }
        }
    }
}
