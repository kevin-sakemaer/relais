package fr.sakemaer.relais.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.ServiceCompat
import fr.sakemaer.relais.R
import fr.sakemaer.relais.RelaisMainActivity
import fr.sakemaer.relais.features.calls.presentation.RelaisCallActivity

class RelaisNotificationPresenter(private val appContext: Context) {

    fun createChannels() {
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_SERVICE,
                appContext.getString(R.string.service_notif_channel),
                NotificationManager.IMPORTANCE_MIN,
            ).apply {
                setShowBadge(false)
            },
        )
        val msgAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_MESSAGES,
                appContext.getString(R.string.service_notif_messages_channel),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                setSound(Settings.System.DEFAULT_NOTIFICATION_URI, msgAttrs)
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_CALLS,
                appContext.getString(R.string.service_notif_calls_channel),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setSound(null, null)
                enableVibration(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_LOCATION,
                appContext.getString(R.string.location_notif_title),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                setShowBadge(false)
            },
        )
    }

    private fun buildServiceNotification(subtitle: String): Notification {
        val openPi = PendingIntent.getActivity(
            appContext,
            100,
            Intent(appContext, RelaisMainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(appContext, CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_stat_relais)
            .setContentTitle(appContext.getString(R.string.app_name))
            .setContentText(subtitle)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(openPi)
            .build()
    }

    fun updateForegroundSubtitle(subtitle: String) {
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { nm.notify(NOTIF_ID_SERVICE, buildServiceNotification(subtitle)) }
    }

    fun startOrUpdateForeground(
        service: Service,
        subtitle: String,
        includeConnectedDevice: Boolean,
        includeLocation: Boolean,
        includeMicrophone: Boolean,
        includeCamera: Boolean = false,
    ) {
        val notif = buildServiceNotification(subtitle)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING
            } else {
                0
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                if (includeConnectedDevice) {
                    fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                }
                val hasLocPerm =
                    appContext.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                        appContext.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                if (includeLocation && hasLocPerm) {
                    fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                }
                val hasMicPerm =
                    appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                if (includeMicrophone && hasMicPerm) {
                    fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                }
                val hasCamPerm =
                    appContext.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                if (includeCamera && hasCamPerm) {
                    fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                }
            }
            val started = runCatching {
                ServiceCompat.startForeground(service, NOTIF_ID_SERVICE, notif, fgsType)
            }.isSuccess
            if (!started && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                runCatching {
                    ServiceCompat.startForeground(
                        service,
                        NOTIF_ID_SERVICE,
                        notif,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING,
                    )
                }
            }
        } else {
            service.startForeground(NOTIF_ID_SERVICE, notif)
        }
    }

    fun postMessageNotification(title: String, conversationId: String, preview: String) {
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val cleanId = conversationId.trim().lowercase()
        val notifId = cleanId.hashCode()
        val openIntent = Intent(appContext, RelaisMainActivity::class.java).apply {
            putExtra(RelaisNodeService.EXTRA_CONVERSATION_ID, cleanId)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pi = PendingIntent.getActivity(
            appContext,
            notifId,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notif = NotificationCompat.Builder(appContext, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_stat_relais)
            .setContentTitle(title)
            .setContentText(preview.take(140))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        runCatching { nm.notify(notifId, notif) }
    }

    fun cancelMessageNotification(conversationId: String) {
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.cancel(conversationId.trim().lowercase().hashCode())
    }

    fun postIncomingCallNotification(callerLabel: String, isUnknownCaller: Boolean) {
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        createChannels()
        val label = callerLabel.trim().ifBlank { appContext.getString(R.string.calls_unknown_warning) }
        val person = Person.Builder().setName(label).setImportant(true).build()
        val fullScreenIntent = Intent(appContext, RelaisCallActivity::class.java).apply {
            putExtra(RelaisCallActivity.EXTRA_CALLER_LABEL, label)
            putExtra(RelaisCallActivity.EXTRA_UNKNOWN_CALLER, isUnknownCaller)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        }
        val fullScreenPi = PendingIntent.getActivity(
            appContext,
            RC_CALL_FULLSCREEN,
            fullScreenIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val answerIntent = Intent(appContext, RelaisCallActivity::class.java).apply {
            putExtra(RelaisCallActivity.EXTRA_CALLER_LABEL, label)
            putExtra(RelaisCallActivity.EXTRA_UNKNOWN_CALLER, isUnknownCaller)
            putExtra(RelaisCallActivity.EXTRA_AUTO_ANSWER, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val answerPi = PendingIntent.getActivity(
            appContext,
            RC_CALL_ANSWER,
            answerIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val declineIntent = Intent(appContext, RelaisNodeService::class.java).apply {
            action = RelaisNodeService.ACTION_HANGUP_CALL
        }
        val declinePi = PendingIntent.getService(
            appContext,
            RC_CALL_DECLINE,
            declineIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notif = NotificationCompat.Builder(appContext, CHANNEL_CALLS)
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            .setStyle(NotificationCompat.CallStyle.forIncomingCall(person, declinePi, answerPi))
            .addPerson(person)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setFullScreenIntent(fullScreenPi, true)
            .setContentIntent(fullScreenPi)
            .build()
        runCatching { nm.notify(NOTIF_ID_CALL, notif) }
    }

    fun postOngoingCallNotification(
        callerLabel: String,
        startedAtMs: Long,
        isVideo: Boolean = false,
        isRinging: Boolean = false,
    ) {
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        createChannels()
        val label = callerLabel.trim().ifBlank { appContext.getString(R.string.app_name) }
        val openPi = PendingIntent.getActivity(
            appContext,
            RC_CALL_FULLSCREEN,
            Intent(appContext, RelaisCallActivity::class.java).apply {
                putExtra(RelaisCallActivity.EXTRA_CALLER_LABEL, label)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val hangupPi = PendingIntent.getService(
            appContext,
            RC_CALL_DECLINE,
            Intent(appContext, RelaisNodeService::class.java).apply {
                action = RelaisNodeService.ACTION_HANGUP_CALL
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val statusRes = when {
            isRinging -> R.string.calls_outgoing
            isVideo -> R.string.calls_video_ongoing
            else -> R.string.calls_ongoing
        }
        val notif = NotificationCompat.Builder(appContext, CHANNEL_CALLS)
            .setSmallIcon(R.drawable.ic_stat_relais)
            .setContentTitle(label)
            .setContentText(appContext.getString(statusRes))
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setWhen(startedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis())
            .setUsesChronometer(!isRinging)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openPi)
            .addAction(0, appContext.getString(R.string.calls_hangup), hangupPi)
            .build()
        nm.cancel(NOTIF_ID_CALL)
        runCatching { nm.notify(NOTIF_ID_CALL, notif) }
    }

    fun cancelCallNotification() {
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.cancel(NOTIF_ID_CALL)
    }

    fun postLiveLocationNotification(activeCount: Int) {
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (activeCount <= 0) {
            nm.cancel(NOTIF_ID_LIVE_LOC)
            return
        }
        val stopPi = PendingIntent.getService(
            appContext,
            RC_LOC_STOP,
            Intent(appContext, RelaisNodeService::class.java).apply {
                action = RelaisNodeService.ACTION_STOP_ALL_LIVE_LOCATION
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val openPi = PendingIntent.getActivity(
            appContext,
            100,
            Intent(appContext, RelaisMainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notif = NotificationCompat.Builder(appContext, CHANNEL_LOCATION)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(appContext.getString(R.string.location_notif_title))
            .setContentText(appContext.getString(R.string.location_notif_body, activeCount))
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openPi)
            .addAction(0, appContext.getString(R.string.action_stop), stopPi)
            .build()
        runCatching { nm.notify(NOTIF_ID_LIVE_LOC, notif) }
    }

    fun postLiveLocationPausedNotification() {
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val openPi = PendingIntent.getActivity(
            appContext,
            100,
            Intent(appContext, RelaisMainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notif = NotificationCompat.Builder(appContext, CHANNEL_LOCATION)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(appContext.getString(R.string.location_paused_bg_title))
            .setContentText(appContext.getString(R.string.location_paused_bg_body))
            .setAutoCancel(true)
            .setContentIntent(openPi)
            .build()
        runCatching { nm.notify(NOTIF_ID_LIVE_LOC, notif) }
    }

    companion object {
        const val CHANNEL_SERVICE = "relais_service"
        const val CHANNEL_MESSAGES = "relais_messages"
        const val CHANNEL_CALLS = "relais_calls"
        const val CHANNEL_LOCATION = "relais_location"

        private const val NOTIF_ID_SERVICE = 1001
        private const val NOTIF_ID_CALL = 1002
        private const val NOTIF_ID_LIVE_LOC = 1003

        private const val RC_CALL_FULLSCREEN = 2001
        private const val RC_CALL_ANSWER = 2002
        private const val RC_CALL_DECLINE = 2003
        private const val RC_LOC_STOP = 2004
    }
}
