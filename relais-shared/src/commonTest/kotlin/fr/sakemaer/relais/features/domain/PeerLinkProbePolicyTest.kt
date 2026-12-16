package fr.sakemaer.relais.features.domain

import fr.sakemaer.relais.features.media.domain.MediaQualityMode
import fr.sakemaer.relais.features.media.domain.PeerLinkProbePolicy
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo
import fr.sakemaer.relais.features.messaging.domain.model.PeerTransportKind
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PeerLinkProbePolicyTest {

    private fun tcpRoute(hops: Int = 1) = PeerRouteInfo(PeerTransportKind.INTERNET, hops)
    private fun lanRoute(hops: Int = 1) = PeerRouteInfo(PeerTransportKind.LOCAL, hops)
    private fun bleRoute() = PeerRouteInfo(PeerTransportKind.BLE, 1)
    private fun loraRoute() = PeerRouteInfo(PeerTransportKind.LORA, 1)

    @Test
    fun enforcesEligibilityGuardrailsAndCooldown() {
        val now = 100_000L
        assertFalse(PeerLinkProbePolicy.shouldProbePeerLink(true, false, MediaQualityMode.AUTO, tcpRoute(), false, true, now, 0L))
        assertFalse(PeerLinkProbePolicy.shouldProbePeerLink(false, true, MediaQualityMode.AUTO, tcpRoute(), false, true, now, 0L))
        assertFalse(PeerLinkProbePolicy.shouldProbePeerLink(false, false, MediaQualityMode.HIGH_ORIGINAL, tcpRoute(), false, true, now, 0L))
        assertFalse(PeerLinkProbePolicy.shouldProbePeerLink(false, false, MediaQualityMode.COMPACT_720P, tcpRoute(), false, true, now, 0L))
        assertFalse(PeerLinkProbePolicy.shouldProbePeerLink(false, false, MediaQualityMode.LOW_LORA, tcpRoute(), false, true, now, 0L))
        assertFalse(PeerLinkProbePolicy.shouldProbePeerLink(false, false, MediaQualityMode.AUTO, tcpRoute(), true, true, now, 0L))
        assertFalse(PeerLinkProbePolicy.shouldProbePeerLink(false, false, MediaQualityMode.AUTO, tcpRoute(), false, false, now, 0L))
        assertFalse(PeerLinkProbePolicy.shouldProbePeerLink(false, false, MediaQualityMode.AUTO, loraRoute(), false, true, now, 0L))
        assertFalse(PeerLinkProbePolicy.shouldProbePeerLink(false, false, MediaQualityMode.AUTO, bleRoute(), false, true, now, 0L))
        assertFalse(PeerLinkProbePolicy.shouldProbePeerLink(false, false, MediaQualityMode.AUTO, lanRoute(1), false, true, now, 0L))
        assertFalse(PeerLinkProbePolicy.shouldProbePeerLink(false, false, MediaQualityMode.AUTO, lanRoute(2), false, true, now, 0L))
        assertFalse(PeerLinkProbePolicy.shouldProbePeerLink(false, false, MediaQualityMode.AUTO, tcpRoute(), false, true, now, now - 10_000L))

        assertTrue(PeerLinkProbePolicy.shouldProbePeerLink(false, false, MediaQualityMode.AUTO, tcpRoute(1), false, true, now, 0L))
        assertTrue(PeerLinkProbePolicy.shouldProbePeerLink(false, false, MediaQualityMode.AUTO, tcpRoute(3), false, true, now, 0L))
        assertTrue(PeerLinkProbePolicy.shouldProbePeerLink(false, false, MediaQualityMode.AUTO, lanRoute(3), false, true, now, 0L))
        assertTrue(PeerLinkProbePolicy.shouldProbePeerLink(false, false, MediaQualityMode.AUTO, null, false, true, now, 0L))
        assertTrue(PeerLinkProbePolicy.shouldProbePeerLink(false, false, MediaQualityMode.AUTO, tcpRoute(1), false, true, now, now - 60_000L))
    }
}
