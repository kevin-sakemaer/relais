package fr.sakemaer.relais.reticulum.rns

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import java.util.concurrent.ConcurrentHashMap

/**
 * Passively records the most recent negotiated link MTU and measured handshake RTT
 * for destination hashes after standard LRPROOF verification (zero wire protocol changes).
 */
class PeerLinkMetricsStore(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    data class Metric(
        val negotiatedMtu: Int,
        val rttMs: Long,
        val observedAtMs: Long,
    )

    private val metrics = ConcurrentHashMap<String, Metric>()

    @Volatile
    var onRecorded: ((destHashHex: String, metric: Metric) -> Unit)? = null

    fun record(destHash16: ByteArray, negotiatedMtu: Int, rttMs: Long) {
        if (destHash16.isEmpty()) return
        recordHex(RelaisCryptoPrimitives.toHexLower(destHash16), negotiatedMtu, rttMs)
    }

    fun recordHex(destHashHex: String, negotiatedMtu: Int, rttMs: Long) {
        val key = destHashHex.trim().lowercase()
        if (key.isEmpty()) return
        val metric = Metric(
            negotiatedMtu = negotiatedMtu.coerceAtLeast(RnsConstants.MTU),
            rttMs = rttMs.coerceAtLeast(0L),
            observedAtMs = clockMs(),
        )
        metrics[key] = metric
        onRecorded?.invoke(key, metric)
    }

    fun get(destHashHex: String, maxAgeMs: Long = DEFAULT_MAX_AGE_MS): Metric? {
        val key = destHashHex.trim().lowercase()
        val entry = metrics[key] ?: return null
        if (clockMs() - entry.observedAtMs > maxAgeMs) {
            metrics.remove(key, entry)
            return null
        }
        return entry
    }

    fun clear() {
        metrics.clear()
    }

    companion object {
        const val DEFAULT_MAX_AGE_MS: Long = 30L * 60_000L
    }
}
