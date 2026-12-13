package fr.sakemaer.relais.service

import android.app.Activity
import android.app.Application
import android.os.Bundle
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Synchronous in-process foreground tracker across all Relais activities (main UI & call UI).
 * Avoids IPC lag and spurious background dips when switching between [RelaisMainActivity] and
 * [fr.sakemaer.relais.features.calls.presentation.RelaisCallActivity] or rotating.
 */
class RelaisAppForegroundTracker {

    private val lock = Any()
    private val startedActivityIds = HashSet<Int>()
    private val startedCallActivityIds = HashSet<Int>()
    private var pendingConfigChange = false
    private val listeners = CopyOnWriteArrayList<(Boolean) -> Unit>()

    @Volatile
    var isAppInForeground: Boolean = false
        private set

    @Volatile
    var isCallActivityInForeground: Boolean = false
        private set

    @Volatile
    var activeConversationId: String? = null
        private set

    val visibleConversationId: String?
        get() = if (isAppInForeground && !isCallActivityInForeground) activeConversationId else null

    fun setActiveConversation(conversationId: String?) {
        activeConversationId = conversationId?.trim()?.lowercase()?.ifBlank { null }
    }

    fun addListener(listener: (Boolean) -> Unit) {
        listeners.add(listener)
    }

    fun onActivityStarted(activityId: Int, isCallActivity: Boolean) {
        val transitioned = synchronized(lock) {
            val prevFg = isAppInForeground
            startedActivityIds.add(activityId)
            if (isCallActivity) startedCallActivityIds.add(activityId)
            pendingConfigChange = false
            isCallActivityInForeground = startedCallActivityIds.isNotEmpty()
            isAppInForeground = true
            !prevFg
        }
        if (transitioned) {
            notifyListeners(true)
        }
    }

    fun onActivityStopped(activityId: Int, isChangingConfigurations: Boolean) {
        val notifyValue: Boolean? = synchronized(lock) {
            val prevFg = isAppInForeground
            startedActivityIds.remove(activityId)
            startedCallActivityIds.remove(activityId)
            isCallActivityInForeground = startedCallActivityIds.isNotEmpty()
            if (isChangingConfigurations) {
                pendingConfigChange = true
                null
            } else {
                pendingConfigChange = false
                val nowFg = startedActivityIds.isNotEmpty()
                isAppInForeground = nowFg
                if (nowFg != prevFg) nowFg else null
            }
        }
        if (notifyValue != null) {
            notifyListeners(notifyValue)
        }
    }

    fun onActivityDestroyed(activityId: Int, isChangingConfigurations: Boolean) {
        if (!isChangingConfigurations) {
            onActivityStopped(activityId, isChangingConfigurations = false)
        }
    }

    fun createLifecycleCallbacks(
        isCallActivity: (Activity) -> Boolean,
    ): Application.ActivityLifecycleCallbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

        override fun onActivityStarted(activity: Activity) {
            onActivityStarted(System.identityHashCode(activity), isCallActivity(activity))
        }

        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit

        override fun onActivityStopped(activity: Activity) {
            onActivityStopped(System.identityHashCode(activity), activity.isChangingConfigurations)
        }

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

        override fun onActivityDestroyed(activity: Activity) {
            onActivityDestroyed(System.identityHashCode(activity), activity.isChangingConfigurations)
        }
    }

    private fun notifyListeners(inForeground: Boolean) {
        for (listener in listeners) {
            listener(inForeground)
        }
    }
}
