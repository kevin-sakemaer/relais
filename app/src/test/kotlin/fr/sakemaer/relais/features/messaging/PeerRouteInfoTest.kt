package fr.sakemaer.relais.features.messaging

import fr.sakemaer.relais.features.messaging.domain.PeerRouteLookupPolicy
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteClassifier
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo
import fr.sakemaer.relais.features.messaging.domain.model.PeerTransportKind
import fr.sakemaer.relais.features.messaging.domain.model.SelfNoteConversation
import fr.sakemaer.relais.service.RelaisRuntimeState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PeerRouteInfoTest {

    @After
    fun cleanup() {
        RelaisRuntimeState.clearAllPeerRoutes()
    }

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "app/build.gradle.kts").isFile) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Unable to locate repo root")
    }

    @Test
    fun classifierCoversEveryTransportKindAndFromRouteNormalizesHops() {
        assertEquals(5, PeerTransportKind.entries.size)

        assertEquals(PeerTransportKind.LOCAL, PeerRouteClassifier.classify("AUTO_LAN", "custom_id"))
        assertEquals(PeerTransportKind.LOCAL, PeerRouteClassifier.classify(null, "auto_lan"))
        assertEquals(PeerTransportKind.LOCAL, PeerRouteClassifier.classify("", "lan_0"))

        assertEquals(PeerTransportKind.INTERNET, PeerRouteClassifier.classify("TCP_CLIENT", "custom_id"))
        assertEquals(PeerTransportKind.INTERNET, PeerRouteClassifier.classify(null, "tcp_dublin"))

        assertEquals(PeerTransportKind.BLE, PeerRouteClassifier.classify("BLE_MESH", "custom_id"))
        assertEquals(PeerTransportKind.BLE, PeerRouteClassifier.classify(null, "ble_mesh"))

        assertEquals(PeerTransportKind.LORA, PeerRouteClassifier.classify("RNODE_USB", "custom_id"))
        assertEquals(PeerTransportKind.LORA, PeerRouteClassifier.classify("RNODE_BT", "custom_id"))
        assertEquals(PeerTransportKind.LORA, PeerRouteClassifier.classify(null, "rnode_1"))
        assertEquals(PeerTransportKind.LORA, PeerRouteClassifier.classify(null, "lora_eu"))

        assertEquals(PeerTransportKind.OTHER, PeerRouteClassifier.classify("IN_MEMORY", "mem0"))
        assertEquals(PeerTransportKind.OTHER, PeerRouteClassifier.classify(null, null))

        val clamped = PeerRouteClassifier.fromRoute("auto_lan", "auto_lan", hops = 0)
        assertEquals(PeerRouteInfo(PeerTransportKind.LOCAL, 1), clamped)
        assertEquals(PeerTransportKind.LOCAL, clamped.transportKind)
        assertEquals(1, clamped.hops)

        val multiHop = PeerRouteClassifier.fromRoute("TCP_CLIENT", "tcp_paris", hops = 3)
        assertEquals(PeerRouteInfo(PeerTransportKind.INTERNET, 3), multiHop)
        assertEquals(PeerTransportKind.INTERNET, multiHop.transportKind)
        assertEquals(3, multiHop.hops)
    }

    @Test
    fun runtimeStateSeedsRoutesAndGivesPrecedenceToLiveUpdates() {
        RelaisRuntimeState.clearAllPeerRoutes()
        RelaisRuntimeState.seedPeerRoutes(emptyMap())
        assertTrue(RelaisRuntimeState.peerRoutes.value.isEmpty())

        val peerHex = "AABBCCDDEEFF00112233445566778899"
        val lowerHex = peerHex.lowercase()
        val liveRoute = RelaisRuntimeState.PeerRouteSnapshot("AUTO_LAN", "auto_lan", 1)
        RelaisRuntimeState.setPeerRoute("  $peerHex ", liveRoute)
        assertEquals(liveRoute, RelaisRuntimeState.peerRoutes.value[lowerHex])

        // Re-setting identical route is a no-op
        RelaisRuntimeState.setPeerRoute(lowerHex, liveRoute)
        assertEquals(liveRoute, RelaisRuntimeState.peerRoutes.value[lowerHex])

        // Seeding must NOT overwrite live route, and ignores blank keys
        val staleSeed = RelaisRuntimeState.PeerRouteSnapshot("TCP_CLIENT", "tcp_hub", 2)
        val otherHex = "11223344556677889900aabbccddeeff"
        RelaisRuntimeState.seedPeerRoutes(
            mapOf(
                lowerHex to staleSeed,
                "   " to staleSeed,
                " $otherHex " to staleSeed,
            ),
        )
        assertEquals(liveRoute, RelaisRuntimeState.peerRoutes.value[lowerHex])
        assertEquals(staleSeed, RelaisRuntimeState.peerRoutes.value[otherHex])

        // Clearing blank / unknown key is safe, clearing existing removes it
        RelaisRuntimeState.setPeerRoute("   ", liveRoute)
        RelaisRuntimeState.clearPeerRoute("00000000000000000000000000000000")
        RelaisRuntimeState.clearPeerRoute(peerHex)
        assertNull(RelaisRuntimeState.peerRoutes.value[lowerHex])

        RelaisRuntimeState.clearAllPeerRoutes()
        assertTrue(RelaisRuntimeState.peerRoutes.value.isEmpty())
    }

    @Test
    fun conversationTopAppBarServiceAndStringsWiringInvariantsHold() {
        val root = findRepoRoot()
        val screenSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/ConversationScreen.kt").readText()
        val engineSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/service/RelaisNodeEngineCoordinator.kt").readText()
        val selectorSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/service/RelaisPropagationNodeSelector.kt").readText()
        val networkDaoSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/data/db/NetworkAndCallsDao.kt").readText()
        val enStrings = File(root, "app/src/main/res/values/strings.xml").readText()
        val frStrings = File(root, "app/src/main/res/values-fr/strings.xml").readText()

        assertTrue(screenSrc.contains("peerRoute: PeerRouteInfo?"))
        assertTrue(screenSrc.contains("!isGroup && !isSelfNote && peerRoute != null"))
        assertTrue(screenSrc.contains("R.string.conv_route_single_hop"))
        assertTrue(screenSrc.contains("R.string.conv_route_multi_hops"))
        assertTrue(engineSrc.contains("propagationSelector.attachPeerRouteTracking(t)"))
        assertTrue(engineSrc.contains("RelaisRuntimeState.clearAllPeerRoutes()"))
        assertTrue(selectorSrc.contains("transport.pathTable.onPathUpdated ="))
        assertTrue(selectorSrc.contains("networkDao.updateAnnounceRoute("))
        assertTrue(networkDaoSrc.contains("fun updateAnnounceRoute("))
        assertFalse(screenSrc.contains("RelaisRuntimeState"))

        for (key in listOf(
            "route_transport_local",
            "route_transport_internet",
            "route_transport_ble",
            "route_transport_lora",
            "route_transport_other",
            "conv_route_single_hop",
            "conv_route_multi_hops",
        )) {
            assertTrue("EN missing $key", enStrings.contains("name=\"$key\""))
            assertTrue("FR missing $key", frStrings.contains("name=\"$key\""))
        }
    }

    @Test
    fun peerRouteLookupPolicyValidatesTargetsAndAppliesCooldownAndNewInterfaceBypass() {
        val validPeer = "aabbccddeeff00112233445566778899"
        assertTrue(PeerRouteLookupPolicy.isValidPeerDestHash(validPeer))
        assertTrue(PeerRouteLookupPolicy.isValidPeerDestHash("  ${validPeer.uppercase()}  "))
        assertFalse(PeerRouteLookupPolicy.isValidPeerDestHash("aabb"))
        assertFalse(PeerRouteLookupPolicy.isValidPeerDestHash("zzzzccddeeff00112233445566778899"))
        assertFalse(PeerRouteLookupPolicy.isValidPeerDestHash(SelfNoteConversation.CONVERSATION_ID))

        val lan = setOf("auto_lan")
        val lanAndTcp = setOf("auto_lan", "tcp_custom")

        // Rejected guards
        assertFalse(
            PeerRouteLookupPolicy.shouldRequestPathOnOpen(
                isGroup = true,
                destHash = validPeer,
                isBlocked = false,
                hasLivePath = false,
                onlineInterfaceIds = lan,
                nowMs = 10_000L,
                lastAttemptMs = 0L,
                lastAttemptInterfaceIds = emptySet(),
            ),
        )
        assertFalse(
            PeerRouteLookupPolicy.shouldRequestPathOnOpen(
                isGroup = false,
                destHash = SelfNoteConversation.CONVERSATION_ID,
                isBlocked = false,
                hasLivePath = false,
                onlineInterfaceIds = lan,
                nowMs = 10_000L,
                lastAttemptMs = 0L,
                lastAttemptInterfaceIds = emptySet(),
            ),
        )
        assertFalse(
            PeerRouteLookupPolicy.shouldRequestPathOnOpen(
                isGroup = false,
                destHash = validPeer,
                isBlocked = true,
                hasLivePath = false,
                onlineInterfaceIds = lan,
                nowMs = 10_000L,
                lastAttemptMs = 0L,
                lastAttemptInterfaceIds = emptySet(),
            ),
        )
        assertFalse(
            PeerRouteLookupPolicy.shouldRequestPathOnOpen(
                isGroup = false,
                destHash = validPeer,
                isBlocked = false,
                hasLivePath = true,
                onlineInterfaceIds = lan,
                nowMs = 10_000L,
                lastAttemptMs = 0L,
                lastAttemptInterfaceIds = emptySet(),
            ),
        )
        assertFalse(
            PeerRouteLookupPolicy.shouldRequestPathOnOpen(
                isGroup = false,
                destHash = validPeer,
                isBlocked = false,
                hasLivePath = false,
                onlineInterfaceIds = emptySet(),
                nowMs = 10_000L,
                lastAttemptMs = 0L,
                lastAttemptInterfaceIds = emptySet(),
            ),
        )

        // First attempt allowed
        assertTrue(
            PeerRouteLookupPolicy.shouldRequestPathOnOpen(
                isGroup = false,
                destHash = validPeer,
                isBlocked = false,
                hasLivePath = false,
                onlineInterfaceIds = lan,
                nowMs = 10_000L,
                lastAttemptMs = 0L,
                lastAttemptInterfaceIds = emptySet(),
            ),
        )

        // Repeated within cooldown on same interfaces -> suppressed
        assertFalse(
            PeerRouteLookupPolicy.shouldRequestPathOnOpen(
                isGroup = false,
                destHash = validPeer,
                isBlocked = false,
                hasLivePath = false,
                onlineInterfaceIds = lan,
                nowMs = 20_000L,
                lastAttemptMs = 10_000L,
                lastAttemptInterfaceIds = lan,
            ),
        )

        // Newly online interface within cooldown -> allowed once
        assertTrue(
            PeerRouteLookupPolicy.shouldRequestPathOnOpen(
                isGroup = false,
                destHash = validPeer,
                isBlocked = false,
                hasLivePath = false,
                onlineInterfaceIds = lanAndTcp,
                nowMs = 20_000L,
                lastAttemptMs = 10_000L,
                lastAttemptInterfaceIds = lan,
            ),
        )

        // After cooldown elapsed -> allowed again
        assertTrue(
            PeerRouteLookupPolicy.shouldRequestPathOnOpen(
                isGroup = false,
                destHash = validPeer,
                isBlocked = false,
                hasLivePath = false,
                onlineInterfaceIds = lanAndTcp,
                nowMs = 10_000L + PeerRouteLookupPolicy.REQUEST_COOLDOWN_MS,
                lastAttemptMs = 10_000L,
                lastAttemptInterfaceIds = lanAndTcp,
            ),
        )
    }

    @Test
    fun conversationOpenTriggersPeerRouteLookupWiringInvariants() {
        val root = findRepoRoot()
        val vmSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/ConversationViewModel.kt").readText()
        val repoSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/data/repository/RelaisMessagingQueryRepository.kt").readText()
        val gatewaySrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/service/RelaisOutboundGateway.kt").readText()

        assertTrue(vmSrc.contains("messagingRepo.requestPeerRouteIfMissing"))
        assertTrue(vmSrc.contains("profileRepo.observeInterfaceStatuses()"))
        assertTrue(repoSrc.contains("outboundGateway.requestPeerRouteIfMissing(destHash)"))
        assertTrue(gatewaySrc.contains("PeerRouteLookupPolicy.shouldRequestPathOnOpen"))
        assertTrue(gatewaySrc.contains("t.pathTable.getPath(destBytes)"))
        assertTrue(gatewaySrc.contains("RelaisRuntimeState.setPeerRoute("))
        assertTrue(gatewaySrc.contains("t.requestPath(destBytes)"))
    }
}
