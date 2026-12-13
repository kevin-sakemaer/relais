package fr.sakemaer.relais.features.privacy.domain.policy

enum class CallNotificationAction {
    NONE,
    SHOW_INCOMING,
    SHOW_ONGOING,
    CANCEL,
}

/**
 * Pure domain visibility policy for incoming message and call notifications.
 */
object NotificationVisibilityPolicy {

    fun shouldShowMessageNotification(
        appInForeground: Boolean,
        isConversationMuted: Boolean = false,
        activeConversationId: String? = null,
        incomingConversationId: String? = null,
    ): Boolean {
        if (isConversationMuted) return false
        if (!appInForeground) return true
        val active = activeConversationId?.trim().orEmpty()
        val incoming = incomingConversationId?.trim().orEmpty()
        if (active.isEmpty() || incoming.isEmpty()) return true
        return !active.equals(incoming, ignoreCase = true)
    }

    fun shouldShowIncomingCallNotification(appInForeground: Boolean): Boolean = !appInForeground

    fun shouldShowOngoingCallNotification(appInForeground: Boolean, callActive: Boolean): Boolean =
        callActive && !appInForeground

    fun callNotificationActionForForegroundChange(
        appInForeground: Boolean,
        isIncomingRinging: Boolean,
        isCallActive: Boolean,
    ): CallNotificationAction = when {
        appInForeground -> CallNotificationAction.CANCEL
        isIncomingRinging -> CallNotificationAction.SHOW_INCOMING
        isCallActive -> CallNotificationAction.SHOW_ONGOING
        else -> CallNotificationAction.CANCEL
    }
}
