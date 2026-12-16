package fr.sakemaer.relais.reticulum.rns

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Standard Reticulum link probe coordinator that opens an ephemeral RnsLink to negotiate MTU and RTT
 * before media transfers without adding any non-standard wire bytes.
 */
class RnsLinkProbeCoordinator {

    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<PeerLinkMetricsStore.Metric?>>()
    private val lastAttempts = ConcurrentHashMap<String, Long>()

    fun lastAttemptMs(destHashHex: String): Long = lastAttempts[destHashHex.trim().lowercase()] ?: 0L

    suspend fun probePeerLink(
        transport: RnsTransport,
        destHash16: ByteArray,
        peerIdentityHint: RnsIdentity? = null,
        localIdentityForIdentify: RnsIdentity? = null,
        timeoutMs: Long = 4_000L,
    ): PeerLinkMetricsStore.Metric? {
        if (destHash16.size != RnsConstants.TRUNCATED_HASH_BYTES) return null
        val destHex = RelaisCryptoPrimitives.toHexLower(destHash16)
        transport.linkMetrics.get(destHex)?.let { return it }

        val existing = inFlight[destHex]
        if (existing != null) {
            return withTimeoutOrNull(timeoutMs) { existing.await() }
        }

        val deferred = CompletableDeferred<PeerLinkMetricsStore.Metric?>()
        val raced = inFlight.putIfAbsent(destHex, deferred)
        if (raced != null) {
            return withTimeoutOrNull(timeoutMs) { raced.await() }
        }

        lastAttempts[destHex] = System.currentTimeMillis()
        var result: PeerLinkMetricsStore.Metric? = null
        try {
            val deadlineMs = System.currentTimeMillis() + timeoutMs
            if (!transport.pathTable.hasPath(destHash16)) {
                runCatching { transport.requestPath(destHash16) }
                val pathWaitCapMs = System.currentTimeMillis() + minOf(timeoutMs / 2L, 1_500L)
                while (!transport.pathTable.hasPath(destHash16) && System.currentTimeMillis() < pathWaitCapMs) {
                    delay(100L)
                }
            }
            val peerId = transport.pathTable.recallIdentity(destHash16) ?: peerIdentityHint ?: return null
            val remainingMs = (deadlineMs - System.currentTimeMillis()).coerceAtLeast(500L)
            val link = RnsLink.createOutbound(transport, destHash16, peerId)
            val established = runCatching { link.establish(timeoutMs = remainingMs) }.getOrDefault(false)
            if (established) {
                result = transport.linkMetrics.get(destHex)
                if (localIdentityForIdentify != null && localIdentityForIdentify.hasPrivateKey) {
                    delay(40L)
                    runCatching { link.identify(localIdentityForIdentify) }
                    delay(80L)
                }
            }
            runCatching { link.close() }
            return result
        } finally {
            inFlight.remove(destHex, deferred)
            deferred.complete(result)
        }
    }
}
