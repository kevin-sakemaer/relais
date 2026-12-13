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
    ): Boolean = !appInForeground && !isConversationMuted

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
