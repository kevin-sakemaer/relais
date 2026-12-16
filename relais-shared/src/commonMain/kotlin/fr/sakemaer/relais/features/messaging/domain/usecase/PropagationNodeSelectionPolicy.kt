package fr.sakemaer.relais.features.messaging.domain.usecase

/**
 * Pure auto/manual LXMF propagation node selection and sync failover policy
 * shared across Android and Desktop.
 */
object PropagationNodeSelectionPolicy {

    const val MODE_AUTO = "auto"
    const val MODE_MANUAL = "manual"
    const val FAILURE_THRESHOLD_FOR_FAILOVER = 2
    const val FAILED_NODE_COOLDOWN_MS = 10 * 60_000L

    data class PropagationNodeCandidate(
        val destHashHex: String,
        val hops: Int,
        val lastSeenMs: Long,
    )

    fun normalizeMode(raw: String?): String =
        if (raw?.trim().equals(MODE_MANUAL, ignoreCase = true)) MODE_MANUAL else MODE_AUTO

    fun normalizeNodeHex(raw: String?): String? {
        val clean = raw?.trim()?.lowercase() ?: return null
        if (clean.length != 32) return null
        return if (clean.all { it in '0'..'9' || it in 'a'..'f' }) clean else null
    }

    fun resolveActiveNodeHex(
        mode: String,
        manualNodeHex: String?,
        currentAutoHex: String?,
        candidates: List<PropagationNodeCandidate>,
        failedCooldownUntilMs: Map<String, Long>,
        nowMs: Long,
    ): String? {
        if (normalizeMode(mode) == MODE_MANUAL) {
            return normalizeNodeHex(manualNodeHex)
        }
        val deduped = LinkedHashMap<String, PropagationNodeCandidate>()
        for (raw in candidates) {
            val hex = normalizeNodeHex(raw.destHashHex) ?: continue
            val normalized = raw.copy(destHashHex = hex)
            val prev = deduped[hex]
            if (prev == null ||
                normalized.hops < prev.hops ||
                (normalized.hops == prev.hops && normalized.lastSeenMs > prev.lastSeenMs)
            ) {
                deduped[hex] = normalized
            }
        }
        val sorted = deduped.values.sortedWith(
            compareBy<PropagationNodeCandidate> { it.hops }.thenByDescending { it.lastSeenMs },
        )
        val current = normalizeNodeHex(currentAutoHex)
        if (sorted.isEmpty()) return current

        val (healthy, coolingRaw) = sorted.partition {
            (failedCooldownUntilMs[it.destHashHex] ?: 0L) <= nowMs
        }
        if (healthy.isNotEmpty()) {
            val currentEntry = healthy.firstOrNull { it.destHashHex == current }
            return if (currentEntry != null && currentEntry.hops <= healthy.first().hops) {
                currentEntry.destHashHex
            } else {
                healthy.first().destHashHex
            }
        }
        return coolingRaw.sortedWith(
            compareBy<PropagationNodeCandidate> { failedCooldownUntilMs[it.destHashHex] ?: 0L }
                .thenBy { it.hops }
                .thenByDescending { it.lastSeenMs },
        ).first().destHashHex
    }

    fun shouldFailoverAfterFailure(mode: String, consecutiveFailures: Int): Boolean =
        normalizeMode(mode) == MODE_AUTO && consecutiveFailures >= FAILURE_THRESHOLD_FOR_FAILOVER

    fun shouldUseBackupNodes(mode: String): Boolean =
        normalizeMode(mode) == MODE_AUTO

    fun nextCooldownUntilMs(nowMs: Long): Long = nowMs + FAILED_NODE_COOLDOWN_MS
}
