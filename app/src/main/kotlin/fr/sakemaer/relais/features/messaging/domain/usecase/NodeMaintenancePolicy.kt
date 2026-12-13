package fr.sakemaer.relais.features.messaging.domain.usecase

/**
 * Pure retry backoff, periodic sync/re-announce, and backup propagation node selection policy.
 */
object NodeMaintenancePolicy {

    const val FOREGROUND_PROPAGATION_SYNC_MS = 30_000L
    const val BACKGROUND_PROPAGATION_SYNC_MS = 120_000L
    const val PERIODIC_REANNOUNCE_MS = 65 * 60_000L
    const val RECONNECT_REFRESH_DEBOUNCE_MS = 3_000L
    const val OUTBOUND_RETRY_BASE_MS = 10_000L
    const val OUTBOUND_RETRY_MAX_MS = 120_000L

    fun outboundRetryBackoffMs(attempts: Int): Long =
        (OUTBOUND_RETRY_BASE_MS shl attempts.coerceIn(0, 4)).coerceAtMost(OUTBOUND_RETRY_MAX_MS)

    fun shouldSyncPropagation(nowMs: Long, lastAttemptMs: Long, isForegroundUi: Boolean): Boolean {
        val intervalMs = if (isForegroundUi) FOREGROUND_PROPAGATION_SYNC_MS else BACKGROUND_PROPAGATION_SYNC_MS
        return lastAttemptMs <= 0L || (nowMs - lastAttemptMs) >= intervalMs
    }

    fun shouldPeriodicReannounce(nowMs: Long, lastAnnounceMs: Long): Boolean =
        lastAnnounceMs <= 0L || (nowMs - lastAnnounceMs) >= PERIODIC_REANNOUNCE_MS

    fun shouldTriggerReconnectRefresh(nowMs: Long, lastRefreshMs: Long): Boolean =
        lastRefreshMs <= 0L || (nowMs - lastRefreshMs) >= RECONNECT_REFRESH_DEBOUNCE_MS

    fun selectBackupPropagationHexes(
        primaryHex: String?,
        candidates: List<Pair<String, Int>>,
        maxBackups: Int = 2,
    ): List<String> {
        val cleanPrimary = primaryHex?.trim()?.lowercase().orEmpty()
        val limit = maxBackups.coerceAtLeast(0)
        return candidates
            .asSequence()
            .map { (hex, hops) -> hex.trim().lowercase() to hops }
            .filter { (hex, _) -> hex.length == 32 && hex != cleanPrimary }
            .sortedBy { it.second }
            .map { it.first }
            .distinct()
            .take(limit)
            .toList()
    }
}
