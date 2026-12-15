package fr.sakemaer.relais.features.privacy.domain.policy

enum class CallNotificationAction {
    NONE,
    SHOW_INCOMING,
    SHOW_ONGOING,
    CANCEL,
}

/**
 * Pure domain visibility policy for incoming message and call notifications across Android & Desktop.
 */
object NotificationVisibilityPolicy {

    const val DEFAULT_DESKTOP_MAX_AGE_MS = 15L * 60_000L

    fun shouldShowMessageNotification(
        appInForeground: Boolean,
        isConversationMuted: Boolean = false,
        activeConversationId: String? = null,
        incomingConversationId: String? = null,
        messageTimestampMs: Long = 0L,
        nowMs: Long = 0L,
        maxAgeMs: Long = Long.MAX_VALUE,
    ): Boolean {
        if (isConversationMuted) return false
        if (maxAgeMs < Long.MAX_VALUE && messageTimestampMs > 0L && nowMs > 0L && (nowMs - messageTimestampMs) > maxAgeMs) {
            return false
        }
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
