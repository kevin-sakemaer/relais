package fr.sakemaer.relais.features.media.domain

import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo
import fr.sakemaer.relais.features.messaging.domain.model.PeerTransportKind

object PeerLinkProbePolicy {
    const val DEFAULT_PROBE_COOLDOWN_MS: Long = 60_000L

    fun shouldProbePeerLink(
        isSelfNote: Boolean,
        isBlocked: Boolean,
        mediaQualityMode: MediaQualityMode,
        peerRoute: PeerRouteInfo?,
        hasFreshLinkMetric: Boolean,
        hasOnlineNonLoraInterface: Boolean,
        nowMs: Long,
        lastProbeAttemptMs: Long,
        cooldownMs: Long = DEFAULT_PROBE_COOLDOWN_MS,
    ): Boolean {
        if (isSelfNote || isBlocked) return false
        if (mediaQualityMode != MediaQualityMode.AUTO) return false
        if (hasFreshLinkMetric) return false
        if (!hasOnlineNonLoraInterface) return false
        if (peerRoute != null) {
            if (peerRoute.transportKind == PeerTransportKind.LORA || peerRoute.transportKind == PeerTransportKind.BLE) return false
            if (peerRoute.transportKind == PeerTransportKind.LOCAL && peerRoute.hops <= 2) return false
        }
        if (lastProbeAttemptMs > 0L && nowMs - lastProbeAttemptMs < cooldownMs) return false
        return true
    }
}
