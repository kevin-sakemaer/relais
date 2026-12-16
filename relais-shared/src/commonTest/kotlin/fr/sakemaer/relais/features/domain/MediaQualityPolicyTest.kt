package fr.sakemaer.relais.features.domain

import fr.sakemaer.relais.features.media.domain.MediaFallbackReason
import fr.sakemaer.relais.features.media.domain.MediaQualityMode
import fr.sakemaer.relais.features.media.domain.MediaQualityPolicy
import fr.sakemaer.relais.features.media.domain.MediaQualityTier
import fr.sakemaer.relais.features.media.domain.MediaResolutionReason
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteClassifier
import fr.sakemaer.relais.features.messaging.domain.model.PeerTransportKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MediaQualityPolicyTest {

    @Test
    fun modeFromCodeNormalizesAndFallsBackToAuto() {
        assertEquals(MediaQualityMode.AUTO, MediaQualityMode.fromCode(null))
        assertEquals(MediaQualityMode.AUTO, MediaQualityMode.fromCode("   "))
        assertEquals(MediaQualityMode.AUTO, MediaQualityMode.fromCode("unknown"))
        assertEquals(MediaQualityMode.HIGH_ORIGINAL, MediaQualityMode.fromCode(" HIGH "))
        assertEquals(MediaQualityMode.COMPACT_720P, MediaQualityMode.fromCode("compact"))
        assertEquals(MediaQualityMode.LOW_LORA, MediaQualityMode.fromCode("LOW_LORA"))
        assertEquals(MediaQualityMode.DEFAULT, MediaQualityMode.AUTO)
    }

    @Test
    fun bidirectionalLoraGuardrailsAndSlowHeuristicWorkAccurately() {
        assertTrue(MediaQualityPolicy.isLoraInterfaceType("RNODE_USB"))
        assertTrue(MediaQualityPolicy.isLoraInterfaceType("RNODE_BT", "rnode_bt"))
        assertTrue(MediaQualityPolicy.isLoraInterfaceType(null, "lora_1"))
        assertFalse(MediaQualityPolicy.isLoraInterfaceType("TCP_CLIENT", "tcp0"))

        assertTrue(MediaQualityPolicy.canEnableLoraInterface(MediaQualityMode.AUTO))
        assertTrue(MediaQualityPolicy.canEnableLoraInterface(MediaQualityMode.COMPACT_720P))
        assertTrue(MediaQualityPolicy.canEnableLoraInterface(MediaQualityMode.LOW_LORA))
        assertFalse(MediaQualityPolicy.canEnableLoraInterface(MediaQualityMode.HIGH_ORIGINAL))

        assertTrue(MediaQualityPolicy.requiresDisablingLoraForMode(MediaQualityMode.HIGH_ORIGINAL, true))
        assertFalse(MediaQualityPolicy.requiresDisablingLoraForMode(MediaQualityMode.HIGH_ORIGINAL, false))
        assertFalse(MediaQualityPolicy.requiresDisablingLoraForMode(MediaQualityMode.AUTO, true))

        assertFalse(MediaQualityPolicy.isSlowLinkMetric(PeerTransportKind.LOCAL, 231, 5_000L))
        assertFalse(MediaQualityPolicy.isSlowLinkMetric(PeerTransportKind.INTERNET, null, 5_000L))
        assertFalse(MediaQualityPolicy.isSlowLinkMetric(PeerTransportKind.INTERNET, 231, null))
        assertFalse(MediaQualityPolicy.isSlowLinkMetric(PeerTransportKind.INTERNET, 501, 2_000L))
        assertFalse(MediaQualityPolicy.isSlowLinkMetric(PeerTransportKind.INTERNET, 500, 1_499L))
        assertTrue(MediaQualityPolicy.isSlowLinkMetric(PeerTransportKind.INTERNET, 500, 1_500L))
        assertTrue(MediaQualityPolicy.isSlowLinkMetric(null, 231, 3_200L))
    }

    @Test
    fun resolveProfileCoversAdaptiveAuto4kAndAllFallbackTiers() {
        val lan1 = PeerRouteClassifier.fromRoute("AUTO_LAN", "auto_lan", 1)
        val lan2 = PeerRouteClassifier.fromRoute("AUTO_LAN", "auto_lan", 2)
        val lan3 = PeerRouteClassifier.fromRoute("AUTO_LAN", "auto_lan", 3)
        val tcp2 = PeerRouteClassifier.fromRoute("TCP_CLIENT", "tcp_paris", 2)
        val tcp3 = PeerRouteClassifier.fromRoute("TCP_CLIENT", "tcp_paris", 3)
        val ble1 = PeerRouteClassifier.fromRoute("BLE_MESH", "ble_mesh", 1)
        val loraRoute = PeerRouteClassifier.fromRoute("RNODE_USB", "rnode_0", 1)

        // LAN 1-2 hops (including no metrics or low MTU edge cases) -> 4K when MTU > 500 & RTT <= 500
        val autoLanFast = MediaQualityPolicy.resolveProfile(
            mode = MediaQualityMode.AUTO, peerRoute = lan1,
            onlineInterfaceTypes = listOf("AUTO_LAN", ""), lastLinkMtu = null, lastLinkRttMs = null,
        )
        assertEquals(MediaQualityTier.ULTRA_4K, autoLanFast.tier)
        assertEquals(MediaQualityMode.HIGH_ORIGINAL, autoLanFast.effectiveMode)
        assertEquals(MediaResolutionReason.AUTO_LAN_FAST, autoLanFast.resolutionReason)
        assertEquals(4096, autoLanFast.imageMaxDimPx)
        assertEquals(2160, autoLanFast.videoMaxHeight)
        assertEquals(100L * 1024L * 1024L, autoLanFast.maxFileBytes)

        val autoLan2Measured = MediaQualityPolicy.resolveProfile(
            mode = MediaQualityMode.AUTO, peerRoute = lan2,
            onlineInterfaceTypes = listOf("AUTO_LAN"), lastLinkMtu = 1196, lastLinkRttMs = 18L,
        )
        assertEquals(MediaQualityTier.ULTRA_4K, autoLan2Measured.tier)

        val autoLanLowMtu = MediaQualityPolicy.resolveProfile(
            mode = MediaQualityMode.AUTO, peerRoute = lan1,
            onlineInterfaceTypes = listOf("AUTO_LAN"), lastLinkMtu = 500, lastLinkRttMs = 50L,
        )
        assertEquals(MediaQualityTier.HD_1080P, autoLanLowMtu.tier)

        val autoLanMediumRtt = MediaQualityPolicy.resolveProfile(
            mode = MediaQualityMode.AUTO, peerRoute = lan1,
            onlineInterfaceTypes = listOf("AUTO_LAN"), lastLinkMtu = 1196, lastLinkRttMs = 600L,
        )
        assertEquals(MediaQualityTier.HD_1080P, autoLanMediumRtt.tier)

        // TCP 1-2 hops with large MTU & RTT <= 500 ms -> 4K; cold TCP -> 1080p
        val autoTcpFast = MediaQualityPolicy.resolveProfile(
            mode = MediaQualityMode.AUTO, peerRoute = tcp2,
            onlineInterfaceTypes = listOf("TCP_CLIENT"), lastLinkMtu = 16_384, lastLinkRttMs = 500L,
        )
        assertEquals(MediaQualityTier.ULTRA_4K, autoTcpFast.tier)
        assertEquals(MediaResolutionReason.AUTO_TCP_FAST_LINK, autoTcpFast.resolutionReason)

        val autoTcpCold = MediaQualityPolicy.resolveProfile(
            mode = MediaQualityMode.AUTO, peerRoute = tcp2,
            onlineInterfaceTypes = listOf("TCP_CLIENT"), lastLinkMtu = null, lastLinkRttMs = null,
        )
        assertEquals(MediaQualityTier.HD_1080P, autoTcpCold.tier)
        assertEquals(MediaResolutionReason.AUTO_TCP_COLD_DEFAULT, autoTcpCold.resolutionReason)
        assertEquals(48L * 1024L * 1024L, autoTcpCold.videoFastPathMaxBytes)

        val autoTcpSlowMtu = MediaQualityPolicy.resolveProfile(
            mode = MediaQualityMode.AUTO, peerRoute = tcp2,
            onlineInterfaceTypes = listOf("TCP_CLIENT"), lastLinkMtu = 500, lastLinkRttMs = 200L,
        )
        assertEquals(MediaQualityTier.HD_1080P, autoTcpSlowMtu.tier)

        val autoTcpMediumRtt = MediaQualityPolicy.resolveProfile(
            mode = MediaQualityMode.AUTO, peerRoute = tcp2,
            onlineInterfaceTypes = listOf("TCP_CLIENT"), lastLinkMtu = 16_384, lastLinkRttMs = 650L,
        )
        assertEquals(MediaQualityTier.HD_1080P, autoTcpMediumRtt.tier)

        val autoTcpMultiHop = MediaQualityPolicy.resolveProfile(
            mode = MediaQualityMode.AUTO, peerRoute = tcp3,
            onlineInterfaceTypes = listOf("TCP_CLIENT"), lastLinkMtu = 16_384, lastLinkRttMs = 80L,
        )
        assertEquals(MediaQualityTier.HD_1080P, autoTcpMultiHop.tier)
        assertEquals(MediaResolutionReason.AUTO_TCP_MULTI_HOP, autoTcpMultiHop.resolutionReason)

        val autoLan3 = MediaQualityPolicy.resolveProfile(MediaQualityMode.AUTO, lan3, listOf("AUTO_LAN"))
        assertEquals(MediaQualityTier.HD_1080P, autoLan3.tier)

        val autoBle = MediaQualityPolicy.resolveProfile(
            mode = MediaQualityMode.AUTO, peerRoute = ble1,
            onlineInterfaceTypes = listOf("BLE_MESH"), lastLinkMtu = 500, lastLinkRttMs = 90L,
        )
        assertEquals(MediaQualityTier.HD_1080P, autoBle.tier)
        assertEquals(MediaResolutionReason.AUTO_BLE_DEFAULT, autoBle.resolutionReason)

        val autoHighLatency = MediaQualityPolicy.resolveProfile(
            mode = MediaQualityMode.AUTO, peerRoute = tcp2,
            onlineInterfaceTypes = listOf("TCP_CLIENT"), lastLinkMtu = 16_384, lastLinkRttMs = 801L,
        )
        assertEquals(MediaQualityTier.COMPACT_720P, autoHighLatency.tier)
        assertEquals(MediaResolutionReason.AUTO_HIGH_LATENCY_720P, autoHighLatency.resolutionReason)

        // Self-note always 4K even on LoRa-only
        val autoSelfNote = MediaQualityPolicy.resolveProfile(
            mode = MediaQualityMode.AUTO, peerRoute = loraRoute,
            onlineInterfaceTypes = listOf("RNODE_USB"), isSelfNote = true,
        )
        assertEquals(MediaQualityTier.ULTRA_4K, autoSelfNote.tier)
        assertEquals(MediaResolutionReason.SELF_NOTE_LOCAL, autoSelfNote.resolutionReason)

        // LoRa routes/heuristics -> LOW_LORA Option B
        val autoDirectLora = MediaQualityPolicy.resolveProfile(
            mode = MediaQualityMode.AUTO, peerRoute = loraRoute,
            onlineInterfaceTypes = listOf("TCP_CLIENT", "RNODE_USB"),
        )
        assertEquals(MediaQualityTier.LOW_LORA, autoDirectLora.tier)
        assertEquals(MediaFallbackReason.DIRECT_LORA_ROUTE, autoDirectLora.fallbackReason)
        assertTrue(autoDirectLora.isLoraConstrained)
        assertEquals(640, autoDirectLora.imageMaxDimPx)
        assertEquals(45, autoDirectLora.imageJpegQuality)
        assertEquals(64L * 1024L, autoDirectLora.maxFileBytes)

        val autoLoraOnly = MediaQualityPolicy.resolveProfile(MediaQualityMode.AUTO, null, listOf("RNODE_BT"))
        assertEquals(MediaFallbackReason.LORA_ONLY_ONLINE, autoLoraOnly.fallbackReason)

        val autoSlowHeuristic = MediaQualityPolicy.resolveProfile(
            MediaQualityMode.AUTO, tcp2, listOf("TCP_CLIENT"), lastLinkMtu = 320, lastLinkRttMs = 2_200L,
        )
        assertEquals(MediaFallbackReason.SLOW_LINK_HEURISTIC, autoSlowHeuristic.fallbackReason)

        // Manual modes
        val high = MediaQualityPolicy.resolveProfile(MediaQualityMode.HIGH_ORIGINAL, loraRoute, listOf("RNODE_USB"))
        assertEquals(MediaQualityTier.ULTRA_4K, high.tier)
        assertEquals(MediaResolutionReason.MANUAL_HIGH, high.resolutionReason)

        val compact = MediaQualityPolicy.resolveProfile(MediaQualityMode.COMPACT_720P, tcp2, emptyList())
        assertEquals(MediaQualityTier.COMPACT_720P, compact.tier)
        assertEquals(MediaResolutionReason.MANUAL_COMPACT, compact.resolutionReason)

        val manualLora = MediaQualityPolicy.resolveProfile(MediaQualityMode.LOW_LORA, lan1, listOf("AUTO_LAN"))
        assertEquals(MediaQualityTier.LOW_LORA, manualLora.tier)
        assertEquals(MediaFallbackReason.MANUAL_LORA_MODE, manualLora.fallbackReason)

        // Group & LoRa deferral helpers + target height
        val highestGroup = MediaQualityPolicy.resolveHighestGroupProfile(
            MediaQualityMode.AUTO, listOf(autoDirectLora, autoTcpCold, autoLanFast), listOf("AUTO_LAN"),
        )
        assertEquals(MediaQualityTier.ULTRA_4K, highestGroup.tier)
        assertEquals(
            MediaQualityTier.HD_1080P,
            MediaQualityPolicy.resolveHighestGroupProfile(MediaQualityMode.AUTO, emptyList(), listOf("TCP_CLIENT")).tier,
        )

        assertTrue(MediaQualityPolicy.shouldDeferTargetOnLora("VIDEO", 1024L, manualLora))
        assertTrue(MediaQualityPolicy.shouldDeferTargetOnLora("FILE", 70_000L, manualLora))
        assertFalse(MediaQualityPolicy.shouldDeferTargetOnLora("FILE", 16_000L, manualLora))
        assertFalse(MediaQualityPolicy.shouldDeferTargetOnLora("IMAGE", 120_000L, manualLora))
        assertFalse(MediaQualityPolicy.shouldDeferTargetOnLora("VIDEO", 5_000_000L, autoLanFast))

        assertEquals(0, MediaQualityPolicy.resolveVideoTargetHeight(manualLora, 1080, 10_000L))
        assertEquals(2160, MediaQualityPolicy.resolveVideoTargetHeight(high, 0, 10_000L))
        assertEquals(720, MediaQualityPolicy.resolveVideoTargetHeight(high, 720, 10_000L))
        assertEquals(720, MediaQualityPolicy.resolveVideoTargetHeight(compact, 1080, 120_000L))
        assertEquals(480, MediaQualityPolicy.resolveVideoTargetHeight(compact, 1080, 120_001L))
    }
}
