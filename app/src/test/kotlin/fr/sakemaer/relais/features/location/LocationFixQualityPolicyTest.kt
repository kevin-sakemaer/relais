package fr.sakemaer.relais.features.location

import fr.sakemaer.relais.features.location.domain.model.ContactLocationTrackBuilder
import fr.sakemaer.relais.features.location.domain.policy.LiveFixFilterState
import fr.sakemaer.relais.features.location.domain.policy.LocationFixQualityPolicy
import fr.sakemaer.relais.features.location.domain.policy.LocationFixSample
import fr.sakemaer.relais.features.location.domain.policy.LocationProviderKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LocationFixQualityPolicyTest {

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile &&
                File(dir, "app/build.gradle.kts").isFile
            ) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Unable to locate repo root")
    }

    @Test
    fun parseProviderAndValidCoordinatesAndPenaltiesWork() {
        assertEquals(LocationProviderKind.GPS, LocationFixQualityPolicy.parseProvider("GPS"))
        assertEquals(LocationProviderKind.FUSED, LocationFixQualityPolicy.parseProvider(" fused "))
        assertEquals(LocationProviderKind.NETWORK, LocationFixQualityPolicy.parseProvider("network"))
        assertEquals(LocationProviderKind.PASSIVE, LocationFixQualityPolicy.parseProvider("passive"))
        assertEquals(LocationProviderKind.UNKNOWN, LocationFixQualityPolicy.parseProvider(null))
        assertEquals(LocationProviderKind.UNKNOWN, LocationFixQualityPolicy.parseProvider("other"))

        assertTrue(LocationFixQualityPolicy.isValidCoordinate(45.6047, 5.4442))
        assertFalse(LocationFixQualityPolicy.isValidCoordinate(Double.NaN, 5.4))
        assertFalse(LocationFixQualityPolicy.isValidCoordinate(45.6, Double.POSITIVE_INFINITY))
        assertFalse(LocationFixQualityPolicy.isValidCoordinate(91.0, 5.4))
        assertFalse(LocationFixQualityPolicy.isValidCoordinate(45.6, -181.0))
        assertFalse(LocationFixQualityPolicy.isValidCoordinate(0.0, 0.0))

        assertTrue(LocationFixQualityPolicy.providerPenaltyM(LocationProviderKind.GPS) < LocationFixQualityPolicy.providerPenaltyM(LocationProviderKind.FUSED))
        assertTrue(LocationFixQualityPolicy.providerPenaltyM(LocationProviderKind.FUSED) < LocationFixQualityPolicy.providerPenaltyM(LocationProviderKind.UNKNOWN))
        assertTrue(LocationFixQualityPolicy.providerPenaltyM(LocationProviderKind.UNKNOWN) < LocationFixQualityPolicy.providerPenaltyM(LocationProviderKind.NETWORK))
        assertTrue(LocationFixQualityPolicy.providerPenaltyM(LocationProviderKind.NETWORK) < LocationFixQualityPolicy.providerPenaltyM(LocationProviderKind.PASSIVE))
    }

    @Test
    fun isFixAcceptableAndPickBestCandidateRankGpsFreshnessAndAccuracy() {
        val now = 1_760_000_000_000L
        val invalidCoords = LocationFixSample(0.0, 0.0, 10.0, now, LocationProviderKind.GPS)
        val zeroAcc = LocationFixSample(45.6, 5.44, 0.0, now, LocationProviderKind.GPS)
        val nanAcc = LocationFixSample(45.6, 5.44, Double.NaN, now, LocationProviderKind.GPS)
        val coarse = LocationFixSample(45.6, 5.44, 2_000.0, now, LocationProviderKind.NETWORK)
        val stale = LocationFixSample(45.6, 5.44, 10.0, now - 600_000L, LocationProviderKind.GPS)
        val future = LocationFixSample(45.6, 5.44, 10.0, now + 120_000L, LocationProviderKind.GPS)

        assertFalse(LocationFixQualityPolicy.isFixAcceptable(invalidCoords, now))
        assertFalse(LocationFixQualityPolicy.isFixAcceptable(zeroAcc, now))
        assertFalse(LocationFixQualityPolicy.isFixAcceptable(nanAcc, now))
        assertFalse(LocationFixQualityPolicy.isFixAcceptable(coarse, now))
        assertFalse(LocationFixQualityPolicy.isFixAcceptable(stale, now))
        assertFalse(LocationFixQualityPolicy.isFixAcceptable(future, now))
        assertNull(LocationFixQualityPolicy.pickBestCandidate(listOf(coarse, stale, zeroAcc), now))

        // Crisp GPS 15s older beats coarse slightly newer Network
        val crispGps = LocationFixSample(45.6047, 5.4442, 8.0, now - 15_000L, LocationProviderKind.GPS)
        val coarseNet = LocationFixSample(45.6100, 5.4500, 95.0, now - 1_000L, LocationProviderKind.NETWORK)
        assertEquals(crispGps, LocationFixQualityPolicy.pickBestCandidate(listOf(coarseNet, crispGps), now))
        assertEquals(crispGps, LocationFixQualityPolicy.pickBestCandidate(listOf(crispGps, coarseNet), now))

        // Much newer fix (> 2 min fresher) wins over expired/old GPS
        val oldGps = LocationFixSample(45.6047, 5.4442, 8.0, now - 240_000L, LocationProviderKind.GPS)
        val freshFused = LocationFixSample(45.6050, 5.4445, 25.0, now - 5_000L, LocationProviderKind.FUSED)
        assertEquals(freshFused, LocationFixQualityPolicy.pickBestCandidate(listOf(oldGps, freshFused), now))
        assertEquals(freshFused, LocationFixQualityPolicy.pickBestCandidate(listOf(freshFused, oldGps), now))

        // Tie on score picks newer timestamp
        val tieOlder = LocationFixSample(45.6047, 5.4442, 20.0, now - 20_000L, LocationProviderKind.GPS)
        val tieNewer = LocationFixSample(45.6048, 5.4443, 20.0, now - 5_000L, LocationProviderKind.GPS)
        assertEquals(tieNewer, LocationFixQualityPolicy.pickBestCandidate(listOf(tieOlder, tieNewer), now))
        assertEquals(tieNewer, LocationFixQualityPolicy.pickBestCandidate(listOf(tieNewer, tieOlder), now))
    }

    @Test
    fun evaluateLiveFixBlocksBadNetworkOverridesAndRequires2FixConfirmationOnTeleportSpikes() {
        val t0 = 1_760_000_000_000L
        var state = LiveFixFilterState()

        // 1. Initial coarse fix rejected
        val coarseInit = LocationFixSample(45.60, 5.44, 500.0, t0, LocationProviderKind.NETWORK)
        assertFalse(LocationFixQualityPolicy.evaluateLiveFix(coarseInit, state, t0).accept)

        // 2. Initial GPS fix accepted
        val gps1 = LocationFixSample(45.6047, 5.4442, 12.0, t0, LocationProviderKind.GPS)
        val d1 = LocationFixQualityPolicy.evaluateLiveFix(gps1, state, t0)
        assertTrue(d1.accept)
        state = d1.nextState

        // 3. Out-of-order older fix rejected
        val older = LocationFixSample(45.6047, 5.4442, 8.0, t0 - 5_000L, LocationProviderKind.GPS)
        assertFalse(LocationFixQualityPolicy.evaluateLiveFix(older, state, t0 + 1_000L).accept)

        // 4. Worse NETWORK / PASSIVE fix while recent crisp GPS exists -> rejected
        val badNet = LocationFixSample(45.6080, 5.4490, 45.0, t0 + 10_000L, LocationProviderKind.NETWORK)
        val badPassive = LocationFixSample(45.6080, 5.4490, 45.0, t0 + 10_000L, LocationProviderKind.PASSIVE)
        assertFalse(LocationFixQualityPolicy.evaluateLiveFix(badNet, state, t0 + 10_000L).accept)
        assertFalse(LocationFixQualityPolicy.evaluateLiveFix(badPassive, state, t0 + 10_000L).accept)

        // 5. Wild 10km single-point teleportation spike -> held as pendingJump, NOT broadcast
        val wildSpike = LocationFixSample(45.7000, 5.5500, 8.0, t0 + 20_000L, LocationProviderKind.GPS)
        val dSpike = LocationFixQualityPolicy.evaluateLiveFix(wildSpike, state, t0 + 20_000L)
        assertFalse(dSpike.accept)
        assertNotNull(dSpike.nextState.pendingJump)
        state = dSpike.nextState

        // 6. Next fix returns near home -> accepted, pendingJump cleared
        val backHome = LocationFixSample(45.6048, 5.4443, 10.0, t0 + 30_000L, LocationProviderKind.GPS)
        val dHome = LocationFixQualityPolicy.evaluateLiveFix(backHome, state, t0 + 30_000L)
        assertTrue(dHome.accept)
        assertNull(dHome.nextState.pendingJump)
        state = dHome.nextState

        // 7. Genuine relocation (e.g. 5km teleport after exit tunnel) gets confirmed on 2nd consistent fix
        val realJump1 = LocationFixSample(45.6500, 5.5000, 12.0, t0 + 40_000L, LocationProviderKind.GPS)
        val realJump2 = LocationFixSample(45.6503, 5.5002, 10.0, t0 + 50_000L, LocationProviderKind.FUSED)
        val dJ1 = LocationFixQualityPolicy.evaluateLiveFix(realJump1, state, t0 + 40_000L)
        assertFalse(dJ1.accept)
        val dJ2 = LocationFixQualityPolicy.evaluateLiveFix(realJump2, dJ1.nextState, t0 + 50_000L)
        assertTrue(dJ2.accept)
        assertEquals(realJump2, dJ2.nextState.lastAccepted)
        assertNull(dJ2.nextState.pendingJump)

        // 8. Even a network fix is accepted when accuracy improves or GPS preference expires
        val later = t0 + 300_000L
        val netAfterExpiry = LocationFixSample(45.6504, 5.5003, 30.0, later, LocationProviderKind.NETWORK)
        assertTrue(LocationFixQualityPolicy.evaluateLiveFix(netAfterExpiry, dJ2.nextState, later).accept)
    }

    @Test
    fun trackBuilderRemovesCoarsePointsAndTeleportationGlitchSpikes() {
        val nowMs = 1_760_000_000_000L
        val s1 = nowMs / 1000L - 300L
        val s2 = nowMs / 1000L - 240L
        val s3 = nowMs / 1000L - 180L
        val s4 = nowMs / 1000L - 120L
        val s5 = nowMs / 1000L - 60L

        val withOutliers = listOf(
            """{"lat":45.6047,"lon":5.4442,"acc":12.0,"ts":$s1,"live":true}""" to s1 * 1000L,
            // Coarse accuracy > 150m -> filtered
            """{"lat":45.9000,"lon":5.9000,"acc":850.0,"ts":$s2,"live":true}""" to s2 * 1000L,
            // Mid-track teleport spike (15km away in 60s then back home at s4) -> filtered
            """{"lat":45.7500,"lon":5.6500,"acc":35.0,"ts":$s3,"live":true}""" to s3 * 1000L,
            // Normal continuation near home (low-res legacy acc=0 also preserved)
            """{"lat":45.6049,"lon":5.4444,"acc":0.0,"ts":$s4,"live":true}""" to s4 * 1000L,
            // Coarse trailing spike (acc > 40m and impossible speed) -> filtered
            """{"lat":45.7800,"lon":5.7000,"acc":65.0,"ts":$s5,"live":true}""" to s5 * 1000L,
        )

        val cleaned = ContactLocationTrackBuilder.buildLast24hTrack(withOutliers, nowMs)
        assertEquals(2, cleaned.pointsChronological.size)
        assertEquals(45.6047, cleaned.pointsChronological[0].latitude, 1e-4)
        assertEquals(45.6049, cleaned.pointsChronological[1].latitude, 1e-4)

        // All-coarse fallback still preserves the single best-accuracy fix rather than empty map
        val allCoarse = listOf(
            """{"lat":45.60,"lon":5.44,"acc":1800.0,"ts":$s1}""" to s1 * 1000L,
            """{"lat":45.61,"lon":5.45,"acc":400.0,"ts":$s2}""" to s2 * 1000L,
        )
        val fallbackTrack = ContactLocationTrackBuilder.buildLast24hTrack(allCoarse, nowMs)
        assertEquals(1, fallbackTrack.pointsChronological.size)
        assertEquals(400.0, fallbackTrack.pointsChronological.single().accuracyM, 1e-3)

        // Genuine sustained relocation (A -> B1 -> B2) is preserved
        val sustained = listOf(
            """{"lat":45.6047,"lon":5.4442,"acc":10.0,"ts":$s1,"live":true}""" to s1 * 1000L,
            """{"lat":45.7500,"lon":5.6500,"acc":15.0,"ts":$s2,"live":true}""" to s2 * 1000L,
            """{"lat":45.7504,"lon":5.6503,"acc":12.0,"ts":$s3,"live":true}""" to s3 * 1000L,
        )
        val keptRelocation = ContactLocationTrackBuilder.buildLast24hTrack(sustained, nowMs)
        assertEquals(3, keptRelocation.pointsChronological.size)
    }

    @Test
    fun androidProviderAndLiveCoordinatorWireFixQualityPolicy() {
        val root = findRepoRoot()
        val providerSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/location/data/AndroidLocationProvider.kt").readText()
        val coordSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/location/data/LiveLocationCoordinator.kt").readText()

        assertTrue(providerSrc.contains("LocationFixQualityPolicy.pickBestCandidate"))
        assertTrue(providerSrc.contains("LocationFixQualityPolicy.isFixAcceptable"))
        assertTrue(providerSrc.contains("FAST_ACCEPT_ACCURACY_M"))
        assertTrue(coordSrc.contains("LocationFixQualityPolicy.evaluateLiveFix"))
        assertTrue(coordSrc.contains("resetFilterState()"))
    }
}
