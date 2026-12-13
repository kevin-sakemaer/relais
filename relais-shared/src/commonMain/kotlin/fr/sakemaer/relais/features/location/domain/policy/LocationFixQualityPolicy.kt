package fr.sakemaer.relais.features.location.domain.policy

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

enum class LocationProviderKind { GPS, FUSED, NETWORK, PASSIVE, UNKNOWN }

data class LocationFixSample(
    val latitude: Double,
    val longitude: Double,
    val accuracyM: Double,
    val timestampMs: Long,
    val provider: LocationProviderKind = LocationProviderKind.UNKNOWN,
)

data class LiveFixFilterState(
    val lastAccepted: LocationFixSample? = null,
    val lastGpsAccepted: LocationFixSample? = null,
    val pendingJump: LocationFixSample? = null,
)

data class LiveFixDecision(
    val accept: Boolean,
    val nextState: LiveFixFilterState,
)

/**
 * Pure Kotlin location quality, provider-ranking, and teleportation-spike rejection policy.
 */
object LocationFixQualityPolicy {

    const val MAX_LIVE_ACCURACY_M = 100.0
    const val MAX_PIN_ACCURACY_M = 150.0
    const val FAST_ACCEPT_ACCURACY_M = 35.0
    const val MAX_LIVE_FIX_AGE_MS = 2L * 60_000L
    const val MAX_PIN_FIX_AGE_MS = 5L * 60_000L
    const val GPS_PREFERENCE_WINDOW_MS = 2L * 60_000L
    const val GPS_PREFERRED_ACCURACY_M = 50.0
    const val MAX_TRACK_ACCURACY_M = 150.0
    const val MIN_SPIKE_DISTANCE_M = 250.0
    const val MAX_PLAUSIBLE_SPEED_MPS = 95.0
    const val MAX_NETWORK_JUMP_SPEED_MPS = 45.0
    const val JUMP_CONFIRM_RADIUS_M = 150.0
    const val MAX_JUMP_CHECK_WINDOW_SEC = 600.0
    private const val EARTH_RADIUS_M = 6_371_000.0

    fun parseProvider(raw: String?): LocationProviderKind = when (raw?.trim()?.lowercase()) {
        "gps" -> LocationProviderKind.GPS
        "fused" -> LocationProviderKind.FUSED
        "network" -> LocationProviderKind.NETWORK
        "passive" -> LocationProviderKind.PASSIVE
        else -> LocationProviderKind.UNKNOWN
    }

    fun isValidCoordinate(lat: Double, lon: Double): Boolean =
        lat.isFinite() && lon.isFinite() &&
            lat in -90.0..90.0 && lon in -180.0..180.0 &&
            !(lat == 0.0 && lon == 0.0)

    fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)
        val sinLat = sin(dLat / 2.0)
        val sinLon = sin(dLon / 2.0)
        val a = sinLat * sinLat + cos(rLat1) * cos(rLat2) * sinLon * sinLon
        val c = 2.0 * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
        return EARTH_RADIUS_M * c
    }

    fun isFixAcceptable(
        fix: LocationFixSample,
        nowMs: Long,
        maxAccuracyM: Double = MAX_LIVE_ACCURACY_M,
        maxAgeMs: Long = MAX_LIVE_FIX_AGE_MS,
    ): Boolean {
        if (!isValidCoordinate(fix.latitude, fix.longitude)) return false
        if (!fix.accuracyM.isFinite() || fix.accuracyM <= 0.0 || fix.accuracyM > maxAccuracyM) return false
        return (nowMs - fix.timestampMs) in -60_000L..maxAgeMs
    }

    fun providerPenaltyM(provider: LocationProviderKind): Double = when (provider) {
        LocationProviderKind.GPS -> 0.0
        LocationProviderKind.FUSED -> 5.0
        LocationProviderKind.UNKNOWN -> 15.0
        LocationProviderKind.NETWORK -> 20.0
        LocationProviderKind.PASSIVE -> 25.0
    }

    fun pickBestCandidate(
        candidates: List<LocationFixSample>,
        nowMs: Long,
        maxAccuracyM: Double = MAX_PIN_ACCURACY_M,
        maxAgeMs: Long = MAX_PIN_FIX_AGE_MS,
    ): LocationFixSample? {
        val valid = candidates.filter { isFixAcceptable(it, nowMs, maxAccuracyM, maxAgeMs) }
        if (valid.isEmpty()) return null
        return valid.reduce { best, cur ->
            val timeDelta = cur.timestampMs - best.timestampMs
            when {
                timeDelta > GPS_PREFERENCE_WINDOW_MS -> cur
                timeDelta < -GPS_PREFERENCE_WINDOW_MS -> best
                else -> {
                    val bestScore = best.accuracyM + providerPenaltyM(best.provider)
                    val curScore = cur.accuracyM + providerPenaltyM(cur.provider)
                    when {
                        curScore < bestScore -> cur
                        curScore > bestScore -> best
                        cur.timestampMs > best.timestampMs -> cur
                        else -> best
                    }
                }
            }
        }
    }

    fun evaluateLiveFix(
        candidate: LocationFixSample,
        state: LiveFixFilterState,
        nowMs: Long,
    ): LiveFixDecision {
        if (!isFixAcceptable(candidate, nowMs, MAX_LIVE_ACCURACY_M, MAX_LIVE_FIX_AGE_MS)) {
            return LiveFixDecision(accept = false, nextState = state)
        }
        val prev = state.lastAccepted
        if (prev != null && candidate.timestampMs < prev.timestampMs) {
            return LiveFixDecision(accept = false, nextState = state)
        }
        val gpsPrev = state.lastGpsAccepted
        val isCoarseProvider = candidate.provider == LocationProviderKind.NETWORK ||
            candidate.provider == LocationProviderKind.PASSIVE
        if (isCoarseProvider &&
            gpsPrev != null &&
            (nowMs - gpsPrev.timestampMs) <= GPS_PREFERENCE_WINDOW_MS &&
            gpsPrev.accuracyM <= GPS_PREFERRED_ACCURACY_M &&
            candidate.accuracyM >= gpsPrev.accuracyM
        ) {
            return LiveFixDecision(accept = false, nextState = state)
        }
        if (prev != null) {
            val distM = haversineMeters(prev.latitude, prev.longitude, candidate.latitude, candidate.longitude)
            val dtSec = ((candidate.timestampMs - prev.timestampMs).coerceAtLeast(1_000L)) / 1000.0
            val effectiveDistM = (distM - candidate.accuracyM - prev.accuracyM).coerceAtLeast(0.0)
            val maxSpeed = if (isCoarseProvider) MAX_NETWORK_JUMP_SPEED_MPS else MAX_PLAUSIBLE_SPEED_MPS
            if (distM >= MIN_SPIKE_DISTANCE_M && dtSec <= MAX_JUMP_CHECK_WINDOW_SEC && (effectiveDistM / dtSec) > maxSpeed) {
                val pending = state.pendingJump
                val jumpConfirmed = pending != null &&
                    (candidate.timestampMs - pending.timestampMs) in 1_000L..MAX_LIVE_FIX_AGE_MS &&
                    haversineMeters(pending.latitude, pending.longitude, candidate.latitude, candidate.longitude) <=
                    JUMP_CONFIRM_RADIUS_M + pending.accuracyM + candidate.accuracyM
                if (!jumpConfirmed) {
                    return LiveFixDecision(accept = false, nextState = state.copy(pendingJump = candidate))
                }
            }
        }
        val nextGps = if (candidate.provider == LocationProviderKind.GPS) candidate else state.lastGpsAccepted
        return LiveFixDecision(
            accept = true,
            nextState = LiveFixFilterState(
                lastAccepted = candidate,
                lastGpsAccepted = nextGps,
                pendingJump = null,
            ),
        )
    }
}
