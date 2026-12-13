package fr.sakemaer.relais.features.location.data

import fr.sakemaer.relais.features.location.domain.policy.LiveLocationSchedulePolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred

/**
 * Single-flight location acquisition pool with short-lived fix cache so multiple concurrent
 * recipients or immediate requests coalesce onto one GNSS wakeup instead of polling per contact.
 */
class SharedLocationFixPool<T>(
    private val cacheTtlMs: Long = LiveLocationSchedulePolicy.SHARED_FIX_CACHE_TTL_MS,
) {
    private val lock = Any()
    private var cached: Pair<T, Long>? = null
    private var inFlight: CompletableDeferred<T?>? = null

    suspend fun acquire(
        nowProvider: () -> Long = { System.currentTimeMillis() },
        fetcher: suspend () -> T?,
    ): T? {
        val existingDeferred: CompletableDeferred<T?>?
        val createdDeferred: CompletableDeferred<T?>?
        synchronized(lock) {
            val hit = cached
            val now = nowProvider()
            if (hit != null && LiveLocationSchedulePolicy.isSharedFixCacheFresh(hit.second, now, cacheTtlMs)) {
                return hit.first
            }
            val current = inFlight
            if (current != null) {
                existingDeferred = current
                createdDeferred = null
            } else {
                val fresh = CompletableDeferred<T?>()
                inFlight = fresh
                existingDeferred = null
                createdDeferred = fresh
            }
        }
        if (existingDeferred != null) {
            return existingDeferred.await()
        }
        val deferred = createdDeferred!!
        var result: T? = null
        try {
            result = fetcher()
            if (result != null) {
                synchronized(lock) {
                    cached = result to nowProvider()
                }
            }
            deferred.complete(result)
            return result
        } catch (ce: CancellationException) {
            synchronized(lock) {
                if (inFlight === deferred) inFlight = null
            }
            deferred.complete(null)
            throw ce
        } catch (t: Throwable) {
            deferred.complete(null)
            throw t
        } finally {
            synchronized(lock) {
                if (inFlight === deferred) {
                    inFlight = null
                }
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            cached = null
        }
    }
}
