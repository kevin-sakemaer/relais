package fr.sakemaer.relais.features.domain

import fr.sakemaer.relais.features.messaging.domain.usecase.PropagationNodeSelectionPolicy
import fr.sakemaer.relais.features.messaging.domain.usecase.PropagationNodeSelectionPolicy.PropagationNodeCandidate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PropagationNodeSelectionPolicyTest {

    @Test
    fun normalizesModesAndHexIdentifiers() {
        assertEquals(PropagationNodeSelectionPolicy.MODE_AUTO, PropagationNodeSelectionPolicy.normalizeMode(null))
        assertEquals(PropagationNodeSelectionPolicy.MODE_AUTO, PropagationNodeSelectionPolicy.normalizeMode("auto"))
        assertEquals(PropagationNodeSelectionPolicy.MODE_MANUAL, PropagationNodeSelectionPolicy.normalizeMode("  MANUAL  "))

        val valid = "0123456789abcdef0123456789abcdef"
        assertEquals(valid, PropagationNodeSelectionPolicy.normalizeNodeHex("  ${valid.uppercase()}  "))
        assertNull(PropagationNodeSelectionPolicy.normalizeNodeHex(null))
        assertNull(PropagationNodeSelectionPolicy.normalizeNodeHex("short"))
        assertNull(PropagationNodeSelectionPolicy.normalizeNodeHex("/" + "a".repeat(31)))
        assertNull(PropagationNodeSelectionPolicy.normalizeNodeHex(":" + "a".repeat(31)))
        assertNull(PropagationNodeSelectionPolicy.normalizeNodeHex("g" + "a".repeat(31)))
    }

    @Test
    fun resolveActiveNodeHexHandlesManualAutoDedupeAntiFlapAndCooldownFailover() {
        val pn1 = "11".repeat(16)
        val pn2 = "22".repeat(16)
        val pn3 = "33".repeat(16)

        // Manual mode pins only valid manual hashes and ignores auto candidates
        assertEquals(
            pn2,
            PropagationNodeSelectionPolicy.resolveActiveNodeHex(
                mode = "manual",
                manualNodeHex = " ${pn2.uppercase()} ",
                currentAutoHex = pn1,
                candidates = listOf(PropagationNodeCandidate(pn1, 1, 9_000L)),
                failedCooldownUntilMs = emptyMap(),
                nowMs = 10_000L,
            ),
        )
        assertNull(
            PropagationNodeSelectionPolicy.resolveActiveNodeHex(
                mode = PropagationNodeSelectionPolicy.MODE_MANUAL,
                manualNodeHex = "invalid",
                currentAutoHex = pn1,
                candidates = listOf(PropagationNodeCandidate(pn1, 1, 9_000L)),
                failedCooldownUntilMs = emptyMap(),
                nowMs = 10_000L,
            ),
        )

        // Auto mode with no valid candidates keeps valid currentAutoHex or returns null
        assertEquals(
            pn1,
            PropagationNodeSelectionPolicy.resolveActiveNodeHex(
                mode = PropagationNodeSelectionPolicy.MODE_AUTO,
                manualNodeHex = null,
                currentAutoHex = pn1,
                candidates = listOf(PropagationNodeCandidate("bad", 1, 500L)),
                failedCooldownUntilMs = emptyMap(),
                nowMs = 10_000L,
            ),
        )
        assertNull(
            PropagationNodeSelectionPolicy.resolveActiveNodeHex(
                mode = PropagationNodeSelectionPolicy.MODE_AUTO,
                manualNodeHex = null,
                currentAutoHex = null,
                candidates = emptyList(),
                failedCooldownUntilMs = emptyMap(),
                nowMs = 10_000L,
            ),
        )

        // Deduplicates mixed hop / timestamp announces and prevents flapping between equal-hop healthy relays
        val dedupeCandidates = listOf(
            PropagationNodeCandidate(pn1.uppercase(), hops = 4, lastSeenMs = 1_000L),
            PropagationNodeCandidate(pn1, hops = 2, lastSeenMs = 2_000L),
            PropagationNodeCandidate(pn1, hops = 2, lastSeenMs = 3_000L),
            PropagationNodeCandidate(pn1, hops = 2, lastSeenMs = 1_500L),
            PropagationNodeCandidate(pn1, hops = 5, lastSeenMs = 9_999L),
            PropagationNodeCandidate(pn2, hops = 2, lastSeenMs = 4_000L),
            PropagationNodeCandidate(pn3, hops = 1, lastSeenMs = 5_000L),
        )
        assertEquals(
            pn1,
            PropagationNodeSelectionPolicy.resolveActiveNodeHex(
                mode = "auto",
                manualNodeHex = pn3,
                currentAutoHex = pn1,
                candidates = dedupeCandidates.filterNot { it.destHashHex == pn3 },
                failedCooldownUntilMs = emptyMap(),
                nowMs = 10_000L,
            ),
        )

        // Upgrades to a strictly closer announce (pn3 at 1 hop beats pn1 at 2 hops)
        assertEquals(
            pn3,
            PropagationNodeSelectionPolicy.resolveActiveNodeHex(
                mode = "auto",
                manualNodeHex = null,
                currentAutoHex = pn1,
                candidates = dedupeCandidates,
                failedCooldownUntilMs = emptyMap(),
                nowMs = 10_000L,
            ),
        )

        // Skips dead relay currently in cooldown and picks next healthy candidate
        assertEquals(
            pn2,
            PropagationNodeSelectionPolicy.resolveActiveNodeHex(
                mode = "auto",
                manualNodeHex = null,
                currentAutoHex = pn3,
                candidates = dedupeCandidates,
                failedCooldownUntilMs = mapOf(pn3 to 60_000L),
                nowMs = 10_000L,
            ),
        )

        // Expired cooldown makes pn3 eligible again
        assertEquals(
            pn3,
            PropagationNodeSelectionPolicy.resolveActiveNodeHex(
                mode = "auto",
                manualNodeHex = null,
                currentAutoHex = pn2,
                candidates = dedupeCandidates,
                failedCooldownUntilMs = mapOf(pn3 to 10_000L),
                nowMs = 10_000L,
            ),
        )

        // When every candidate is in cooldown, falls back to earliest-expiring cooldown
        assertEquals(
            pn2,
            PropagationNodeSelectionPolicy.resolveActiveNodeHex(
                mode = "auto",
                manualNodeHex = null,
                currentAutoHex = pn3,
                candidates = listOf(
                    PropagationNodeCandidate(pn3, hops = 1, lastSeenMs = 5_000L),
                    PropagationNodeCandidate(pn2, hops = 2, lastSeenMs = 4_000L),
                ),
                failedCooldownUntilMs = mapOf(pn3 to 90_000L, pn2 to 20_000L),
                nowMs = 10_000L,
            ),
        )
    }

    @Test
    fun failoverThresholdAndCooldownCalculationsWork() {
        assertFalse(PropagationNodeSelectionPolicy.shouldFailoverAfterFailure("manual", 5))
        assertFalse(PropagationNodeSelectionPolicy.shouldFailoverAfterFailure("auto", 1))
        assertTrue(PropagationNodeSelectionPolicy.shouldFailoverAfterFailure("auto", 2))
        assertEquals(1_000L + PropagationNodeSelectionPolicy.FAILED_NODE_COOLDOWN_MS, PropagationNodeSelectionPolicy.nextCooldownUntilMs(1_000L))
    }
}
