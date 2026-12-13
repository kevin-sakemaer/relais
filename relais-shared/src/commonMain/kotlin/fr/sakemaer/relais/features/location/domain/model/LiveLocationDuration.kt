package fr.sakemaer.relais.features.location.domain.model

enum class LiveLocationDuration(val millis: Long?) {
    FIFTEEN_MIN(15L * 60_000L),
    ONE_HOUR(60L * 60_000L),
    EIGHT_HOURS(8L * 60L * 60_000L),
    UNLIMITED(null),
}

data class LiveLocationSession(
    val conversationId: String,
    val isGroup: Boolean,
    val startedAtMs: Long,
    val expiresAtMs: Long?,
    val lastSentMs: Long,
    val active: Boolean,
) {
    val isUnlimited: Boolean get() = expiresAtMs == null

    fun isExpiredAt(nowMs: Long): Boolean {
        val exp = expiresAtMs ?: return false
        return nowMs >= exp
    }

    fun remainingMsAt(nowMs: Long): Long? {
        val exp = expiresAtMs ?: return null
        return (exp - nowMs).coerceAtLeast(0L)
    }
}

enum class LiveLocationInterval(val seconds: Int) {
    ONE_MIN(60),
    FIVE_MIN(300),
    TEN_MIN(600),
    FIFTEEN_MIN(900),
    THIRTY_MIN(1800);

    val millis: Long get() = seconds * 1000L
    val gpsRequestIntervalMs: Long get() = (millis * 3L / 4L).coerceAtLeast(15_000L)
    val minBroadcastGapMs: Long get() = (millis * 4L / 5L).coerceAtLeast(20_000L)
    val acquisitionTimeoutMs: Long get() = if (seconds <= 60) 8_000L else 15_000L

    companion object {
        val DEFAULT = ONE_MIN

        fun fromSeconds(seconds: Int?): LiveLocationInterval =
            entries.firstOrNull { it.seconds == seconds } ?: DEFAULT
    }
}

enum class LiveLocationStartAction {
    START_IMMEDIATELY,
    REQUIRE_BACKGROUND_PERMISSION,
}

object LiveLocationPermissionPolicy {
    fun resolveStartAction(
        duration: LiveLocationDuration,
        hasBackgroundPermission: Boolean,
    ): LiveLocationStartAction = if (duration == LiveLocationDuration.UNLIMITED && !hasBackgroundPermission) {
        LiveLocationStartAction.REQUIRE_BACKGROUND_PERMISSION
    } else {
        LiveLocationStartAction.START_IMMEDIATELY
    }
}
