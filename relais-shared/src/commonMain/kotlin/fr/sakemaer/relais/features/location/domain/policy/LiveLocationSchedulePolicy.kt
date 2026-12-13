package fr.sakemaer.relais.features.location.domain.policy

/**
 * Pure clock-aligned slot scheduler and shared-fix cache policy so multiple active
 * live-location shares share a single GNSS wakeup on round wall-clock boundaries
 * (e.g. :00/:01/:02... for 1m, :00/:05/:10... for 5m, :00/:10/:20... for 10m).
 */
object LiveLocationSchedulePolicy {

    const val SHARED_FIX_CACHE_TTL_MS = 20_000L
    const val SLOT_TOLERANCE_MS = 2_000L
    const val MIN_SLOT_DEDUPE_GAP_MS = 15_000L

    fun currentSlotMs(nowMs: Long, intervalMs: Long): Long {
        if (intervalMs <= 0L) return nowMs
        return (nowMs / intervalMs) * intervalMs
    }

    fun nextSlotMs(nowMs: Long, intervalMs: Long): Long {
        if (intervalMs <= 0L) return nowMs
        return ((nowMs / intervalMs) + 1L) * intervalMs
    }

    fun resolveDueSlotMs(nowMs: Long, intervalMs: Long, lastExecutedSlotMs: Long): Long? {
        if (intervalMs <= 0L) return null
        val current = currentSlotMs(nowMs, intervalMs)
        val next = nextSlotMs(nowMs, intervalMs)
        if ((next - nowMs) in 0L..SLOT_TOLERANCE_MS && next > lastExecutedSlotMs) {
            return next
        }
        if (current > lastExecutedSlotMs) {
            return current
        }
        return null
    }

    fun delayUntilNextSlotMs(nowMs: Long, intervalMs: Long, lastExecutedSlotMs: Long): Long {
        if (intervalMs <= 0L) return 1_000L
        if (resolveDueSlotMs(nowMs, intervalMs, lastExecutedSlotMs) != null) return 0L
        return (nextSlotMs(nowMs, intervalMs) - nowMs).coerceAtLeast(1_000L)
    }

    fun isSharedFixCacheFresh(cachedAtMs: Long, nowMs: Long, ttlMs: Long = SHARED_FIX_CACHE_TTL_MS): Boolean =
        cachedAtMs > 0L && (nowMs - cachedAtMs) in 0L..ttlMs

    fun isSessionDueForSlot(sessionLastSentMs: Long, slotMs: Long): Boolean =
        sessionLastSentMs <= 0L || (slotMs - sessionLastSentMs) >= MIN_SLOT_DEDUPE_GAP_MS
}
