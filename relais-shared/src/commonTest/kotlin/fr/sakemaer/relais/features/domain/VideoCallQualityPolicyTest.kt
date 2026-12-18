package fr.sakemaer.relais.features.domain

import fr.sakemaer.relais.features.calls.domain.VideoBlockReason
import fr.sakemaer.relais.features.calls.domain.VideoCallQualityPolicy
import fr.sakemaer.relais.features.calls.domain.VideoQualityMode
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo
import fr.sakemaer.relais.features.messaging.domain.model.PeerTransportKind
import fr.sakemaer.relais.reticulum.lxst.video.VideoCallProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VideoCallQualityPolicyTest {

    @Test
    fun blocksVideoOnLoraBleAndSlowLinks() {
        val loraRoute = VideoCallQualityPolicy.resolveInitialPlan(
            mode = VideoQualityMode.AUTO,
            peerRoute = PeerRouteInfo(PeerTransportKind.LORA, hops = 1),
            onlineInterfaceTypes = listOf("TCP_CLIENT", "RNODE_USB"),
            linkMtu = 500,
            linkRttMs = 200L,
        )
        assertFalse(loraRoute.videoAllowed)
        assertEquals(VideoBlockReason.LORA_OR_BLE_LINK, loraRoute.blockReason)

        val bleOnly = VideoCallQualityPolicy.resolveInitialPlan(
            mode = VideoQualityMode.LAN_720P,
            peerRoute = null,
            onlineInterfaceTypes = listOf("BLE_MESH"),
            linkMtu = 500,
            linkRttMs = 100L,
        )
        assertFalse(bleOnly.videoAllowed)
        assertEquals(VideoBlockReason.LORA_OR_BLE_LINK, bleOnly.blockReason)

        val bleRoute = VideoCallQualityPolicy.resolveInitialPlan(
            mode = VideoQualityMode.AUTO,
            peerRoute = PeerRouteInfo(PeerTransportKind.BLE, hops = 1),
            onlineInterfaceTypes = listOf("TCP_CLIENT", "BLE_MESH"),
            linkMtu = 500,
            linkRttMs = 100L,
        )
        assertFalse(bleRoute.videoAllowed)
        assertEquals(VideoBlockReason.LORA_OR_BLE_LINK, bleRoute.blockReason)

        val slowTcp = VideoCallQualityPolicy.resolveInitialPlan(
            mode = VideoQualityMode.AUTO,
            peerRoute = PeerRouteInfo(PeerTransportKind.INTERNET, hops = 3),
            onlineInterfaceTypes = listOf("TCP_CLIENT"),
            linkMtu = 500,
            linkRttMs = 1_800L,
        )
        assertFalse(slowTcp.videoAllowed)
        assertEquals(VideoBlockReason.SLOW_LINK_METRIC, slowTcp.blockReason)
    }

    @Test
    fun resolves720pOnLanAndTwoHopInternetAndManualProfiles() {
        assertEquals(VideoQualityMode.DEFAULT, VideoCallModeAliasCheck.fromCode("unknown"))
        assertEquals(VideoQualityMode.SHARP_480P, VideoQualityMode.fromCode("480P"))

        val lan = VideoCallQualityPolicy.resolveInitialPlan(
            mode = VideoQualityMode.AUTO,
            peerRoute = PeerRouteInfo(PeerTransportKind.LOCAL, hops = 1),
            onlineInterfaceTypes = listOf("AUTO_LAN"),
            linkMtu = 1_196,
            linkRttMs = 12L,
        )
        assertTrue(lan.videoAllowed)
        assertEquals(VideoCallProfile.LAN_720P, lan.profile)

        val lanTwoHopsNullRtt = VideoCallQualityPolicy.resolveInitialPlan(
            mode = VideoQualityMode.AUTO,
            peerRoute = PeerRouteInfo(PeerTransportKind.LOCAL, hops = 2),
            onlineInterfaceTypes = listOf("AUTO_LAN"),
            linkMtu = null,
            linkRttMs = null,
        )
        assertEquals(VideoCallProfile.LAN_720P, lanTwoHopsNullRtt.profile)

        val internetTwoHop720p = VideoCallQualityPolicy.resolveInitialPlan(
            mode = VideoQualityMode.AUTO,
            peerRoute = PeerRouteInfo(PeerTransportKind.INTERNET, hops = 2),
            onlineInterfaceTypes = listOf("TCP_CLIENT"),
            linkMtu = 16_384,
            linkRttMs = 75L,
        )
        assertEquals(VideoCallProfile.LAN_720P, internetTwoHop720p.profile)

        val internetColdNullMetrics720p = VideoCallQualityPolicy.resolveInitialPlan(
            mode = VideoQualityMode.AUTO,
            peerRoute = PeerRouteInfo(PeerTransportKind.INTERNET, hops = 2),
            onlineInterfaceTypes = listOf("TCP_CLIENT"),
            linkMtu = null,
            linkRttMs = null,
        )
        assertEquals(VideoCallProfile.LAN_720P, internetColdNullMetrics720p.profile)

        val unknownRouteTcpOnline = VideoCallQualityPolicy.resolveInitialPlan(
            mode = VideoQualityMode.AUTO,
            peerRoute = null,
            onlineInterfaceTypes = listOf("TCP_CLIENT"),
            linkMtu = null,
            linkRttMs = null,
        )
        assertEquals(VideoCallProfile.LAN_720P, unknownRouteTcpOnline.profile)

        val unknownRouteLanOnline = VideoCallQualityPolicy.resolveInitialPlan(
            mode = VideoQualityMode.AUTO,
            peerRoute = null,
            onlineInterfaceTypes = listOf("AUTO_LAN"),
            linkMtu = 1_196,
            linkRttMs = 15L,
        )
        assertEquals(VideoCallProfile.LAN_720P, unknownRouteLanOnline.profile)

        val multiHopModerateRtt = VideoCallQualityPolicy.resolveInitialPlan(
            mode = VideoQualityMode.AUTO,
            peerRoute = PeerRouteInfo(PeerTransportKind.INTERNET, hops = 3),
            onlineInterfaceTypes = listOf("TCP_CLIENT"),
            linkMtu = 16_384,
            linkRttMs = 280L,
        )
        assertEquals(VideoCallProfile.SHARP_480P, multiHopModerateRtt.profile)

        val smallMtuMediumRtt = VideoCallQualityPolicy.resolveInitialPlan(
            mode = VideoQualityMode.AUTO,
            peerRoute = PeerRouteInfo(PeerTransportKind.LOCAL, hops = 3),
            onlineInterfaceTypes = listOf("AUTO_LAN", ""),
            linkMtu = 900,
            linkRttMs = 260L,
        )
        assertEquals(VideoCallProfile.BALANCED_360P, smallMtuMediumRtt.profile)

        val mediumHighRtt = VideoCallQualityPolicy.resolveInitialPlan(
            mode = VideoQualityMode.AUTO,
            peerRoute = null,
            onlineInterfaceTypes = emptyList(),
            linkMtu = 1_196,
            linkRttMs = 450L,
        )
        assertEquals(VideoCallProfile.BALANCED_360P, mediumHighRtt.profile)

        val highRtt = VideoCallQualityPolicy.resolveInitialPlan(
            mode = VideoQualityMode.AUTO,
            peerRoute = null,
            onlineInterfaceTypes = emptyList(),
            linkMtu = null,
            linkRttMs = 650L,
        )
        assertEquals(VideoCallProfile.ECO_240P, highRtt.profile)

        assertEquals(
            VideoCallProfile.ECO_240P,
            VideoCallQualityPolicy.resolveInitialPlan(VideoQualityMode.ECO_240P, null, listOf("TCP_CLIENT"), null, null).profile,
        )
        assertEquals(
            VideoCallProfile.BALANCED_360P,
            VideoCallQualityPolicy.resolveInitialPlan(VideoQualityMode.BALANCED_360P, null, listOf("TCP_CLIENT"), null, null).profile,
        )
        assertEquals(
            VideoCallProfile.SHARP_480P,
            VideoCallQualityPolicy.resolveInitialPlan(VideoQualityMode.SHARP_480P, null, listOf("TCP_CLIENT"), null, null).profile,
        )
        assertEquals(
            VideoCallProfile.LAN_720P,
            VideoCallQualityPolicy.resolveInitialPlan(VideoQualityMode.LAN_720P, null, listOf("TCP_CLIENT"), null, null).profile,
        )
    }

    @Test
    fun adaptiveStepRequiresSustainedCongestionAndUpgradesCleanly() {
        val manual = VideoCallQualityPolicy.stepAdaptivePlan(
            mode = VideoQualityMode.SHARP_480P,
            currentProfile = VideoCallProfile.SHARP_480P,
            lossPermille = 120,
            rttMs = 650L,
            txCongested = true,
            consecutiveStableWindows = 10,
            consecutiveCongestedWindows = 5,
        )
        assertEquals(VideoCallProfile.SHARP_480P, manual.profile)
        assertFalse(manual.audioFallbackActive)

        // Single momentary spike does not downgrade from 720p immediately
        val singleSpike = VideoCallQualityPolicy.stepAdaptivePlan(VideoQualityMode.AUTO, VideoCallProfile.LAN_720P, 90, 100L, false, 0, 0)
        assertEquals(VideoCallProfile.LAN_720P, singleSpike.profile)
        assertEquals(1, singleSpike.nextCongestedWindows)

        // Second consecutive congested window steps down one tier and resets counter
        val d1 = VideoCallQualityPolicy.stepAdaptivePlan(VideoQualityMode.AUTO, VideoCallProfile.LAN_720P, 90, 100L, false, 0, 1)
        assertEquals(VideoCallProfile.SHARP_480P, d1.profile)
        assertEquals(0, d1.nextCongestedWindows)
        val d2 = VideoCallQualityPolicy.stepAdaptivePlan(VideoQualityMode.AUTO, VideoCallProfile.SHARP_480P, 0, 620L, false, 0, 1)
        assertEquals(VideoCallProfile.BALANCED_360P, d2.profile)
        val d3 = VideoCallQualityPolicy.stepAdaptivePlan(VideoQualityMode.AUTO, VideoCallProfile.BALANCED_360P, 0, 100L, true, 0, 1)
        assertEquals(VideoCallProfile.ECO_240P, d3.profile)

        val d4NoFallback = VideoCallQualityPolicy.stepAdaptivePlan(VideoQualityMode.AUTO, VideoCallProfile.ECO_240P, 90, 100L, false, 0, 2)
        assertFalse(d4NoFallback.audioFallbackActive)
        val d5Fallback = VideoCallQualityPolicy.stepAdaptivePlan(VideoQualityMode.AUTO, VideoCallProfile.ECO_240P, 90, 100L, false, 0, 3)
        assertTrue(d5Fallback.audioFallbackActive)

        val mid = VideoCallQualityPolicy.stepAdaptivePlan(VideoQualityMode.AUTO, VideoCallProfile.ECO_240P, 30, 300L, false, 3, 0)
        assertEquals(VideoCallProfile.ECO_240P, mid.profile)
        assertEquals(0, mid.nextStableWindows)

        val waitUpgrade = VideoCallQualityPolicy.stepAdaptivePlan(VideoQualityMode.AUTO, VideoCallProfile.ECO_240P, 0, 40L, false, 2, 0)
        assertEquals(3, waitUpgrade.nextStableWindows)
        assertEquals(VideoCallProfile.ECO_240P, waitUpgrade.profile)

        val up1 = VideoCallQualityPolicy.stepAdaptivePlan(VideoQualityMode.AUTO, VideoCallProfile.ECO_240P, 0, 40L, false, 4, 0)
        assertEquals(VideoCallProfile.BALANCED_360P, up1.profile)
        val up2 = VideoCallQualityPolicy.stepAdaptivePlan(VideoQualityMode.AUTO, VideoCallProfile.BALANCED_360P, 0, 40L, false, 4, 0)
        assertEquals(VideoCallProfile.SHARP_480P, up2.profile)
        val up3 = VideoCallQualityPolicy.stepAdaptivePlan(VideoQualityMode.AUTO, VideoCallProfile.SHARP_480P, 0, 40L, false, 4, 0)
        assertEquals(VideoCallProfile.LAN_720P, up3.profile)
        val up4 = VideoCallQualityPolicy.stepAdaptivePlan(VideoQualityMode.AUTO, VideoCallProfile.LAN_720P, 0, 40L, false, 4, 0)
        assertEquals(VideoCallProfile.LAN_720P, up4.profile)
    }

    private companion object {
        val VideoCallModeAliasCheck = VideoQualityMode
    }
}
