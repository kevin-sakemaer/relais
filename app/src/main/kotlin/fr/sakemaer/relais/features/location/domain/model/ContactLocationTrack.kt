package fr.sakemaer.relais.features.location.domain.model

import fr.sakemaer.relais.features.location.domain.policy.LocationFixQualityPolicy
import kotlin.math.roundToLong

data class ContactLocationPoint(
    val latitude: Double,
    val longitude: Double,
    val altitudeM: Double = 0.0,
    val accuracyM: Double = 0.0,
    val timestampMs: Long,
    val isLive: Boolean = false,
    val batteryPercent: Int? = null,
    val batteryCharging: Boolean? = null,
)

data class ContactLocationTrack(
    val pointsChronological: List<ContactLocationPoint>,
) {
    val latest: ContactLocationPoint? get() = pointsChronological.lastOrNull()
    val hasHistory: Boolean get() = pointsChronological.size > 1
    val isEmpty: Boolean get() = pointsChronological.isEmpty()

    fun isActivelyLiveAt(nowMs: Long, liveWindowMs: Long = ACTIVE_LIVE_WINDOW_MS): Boolean =
        latest?.let { it.isLive && (nowMs - it.timestampMs) in 0L..liveWindowMs } == true

    companion object {
        const val LAST_24_HOURS_MS = 24L * 60L * 60L * 1000L
        const val ACTIVE_LIVE_WINDOW_MS = 15L * 60L * 1000L
    }
}

/**
 * Pure Kotlin parser & 24-hour trajectory builder from stored `LOCATION` message metadata JSON.
 */
object ContactLocationTrackBuilder {

    private val LAT_REGEX = Regex(""""lat"\s*:\s*(-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?)""")
    private val LON_REGEX = Regex(""""lon"\s*:\s*(-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?)""")
    private val ALT_REGEX = Regex(""""alt"\s*:\s*(-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?)""")
    private val ACC_REGEX = Regex(""""acc"\s*:\s*(-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?)""")
    private val TS_REGEX = Regex(""""ts"\s*:\s*(\d+)""")
    private val LIVE_REGEX = Regex(""""live"\s*:\s*(true|false)""", RegexOption.IGNORE_CASE)
    private val BATT_REGEX = Regex(""""batt"\s*:\s*(\d+)""")
    private val CHG_REGEX = Regex(""""chg"\s*:\s*(true|false)""", RegexOption.IGNORE_CASE)

    fun parseMetadataJson(
        metadataJson: String,
        fallbackTimestampMs: Long,
        nowMs: Long,
    ): ContactLocationPoint? {
        val lat = LAT_REGEX.find(metadataJson)?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: return null
        val lon = LON_REGEX.find(metadataJson)?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0 || (lat == 0.0 && lon == 0.0)) {
            return null
        }
        val alt = ALT_REGEX.find(metadataJson)?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: 0.0
        val acc = ACC_REGEX.find(metadataJson)?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: 0.0
        val tsSec = TS_REGEX.find(metadataJson)?.groupValues?.getOrNull(1)?.toLongOrNull()
        val parsedTsMs = when {
            tsSec != null && tsSec in 1_000_000_000L..10_000_000_000L -> tsSec * 1000L
            else -> fallbackTimestampMs
        }
        val effectiveTsMs = if (parsedTsMs > nowMs + 300_000L) fallbackTimestampMs else parsedTsMs
        val isLive = LIVE_REGEX.find(metadataJson)?.groupValues?.getOrNull(1)?.equals("true", ignoreCase = true) == true
        val batt = BATT_REGEX.find(metadataJson)?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it in 0..100 }
        val chg = CHG_REGEX.find(metadataJson)?.groupValues?.getOrNull(1)?.equals("true", ignoreCase = true)
        return ContactLocationPoint(
            latitude = lat,
            longitude = lon,
            altitudeM = alt,
            accuracyM = acc,
            timestampMs = effectiveTsMs,
            isLive = isLive,
            batteryPercent = batt,
            batteryCharging = chg,
        )
    }

    fun buildLast24hTrack(
        rawSamples: List<Pair<String, Long>>,
        nowMs: Long,
        windowMs: Long = ContactLocationTrack.LAST_24_HOURS_MS,
    ): ContactLocationTrack {
        val cutoff = nowMs - windowMs
        val parsed = rawSamples.mapNotNull { (json, fallbackTs) ->
            parseMetadataJson(json, fallbackTs, nowMs)?.takeIf { it.timestampMs >= cutoff }
        }.sortedBy { it.timestampMs }

        if (parsed.isEmpty()) return ContactLocationTrack(emptyList())

        val deduped = ArrayList<ContactLocationPoint>(parsed.size)
        for (pt in parsed) {
            val prev = deduped.lastOrNull()
            if (prev != null &&
                prev.timestampMs == pt.timestampMs &&
                (prev.latitude * 1e6).roundToLong() == (pt.latitude * 1e6).roundToLong() &&
                (prev.longitude * 1e6).roundToLong() == (pt.longitude * 1e6).roundToLong()
            ) {
                continue
            }
            deduped.add(pt)
        }
        return ContactLocationTrack(filterTrackOutliers(deduped))
    }

    private fun filterTrackOutliers(points: List<ContactLocationPoint>): List<ContactLocationPoint> {
        val accurate = points.filter { it.accuracyM <= 0.0 || it.accuracyM <= LocationFixQualityPolicy.MAX_TRACK_ACCURACY_M }
        val filtered = if (accurate.isNotEmpty()) {
            accurate
        } else {
            val best = points.minWithOrNull(compareBy<ContactLocationPoint> { it.accuracyM }.thenByDescending { it.timestampMs })!!
            return listOf(best)
        }

        val kept = ArrayList<ContactLocationPoint>(filtered.size)
        for (idx in filtered.indices) {
            val pt = filtered[idx]
            val prev = kept.lastOrNull()
            if (prev != null) {
                val distM = LocationFixQualityPolicy.haversineMeters(
                    prev.latitude,
                    prev.longitude,
                    pt.latitude,
                    pt.longitude,
                )
                val dtSec = ((pt.timestampMs - prev.timestampMs).coerceAtLeast(1_000L)) / 1000.0
                val effectiveDistM = (distM - pt.accuracyM - prev.accuracyM).coerceAtLeast(0.0)
                val isSpike = distM >= LocationFixQualityPolicy.MIN_SPIKE_DISTANCE_M &&
                    dtSec <= LocationFixQualityPolicy.MAX_JUMP_CHECK_WINDOW_SEC &&
                    (effectiveDistM / dtSec) > LocationFixQualityPolicy.MAX_PLAUSIBLE_SPEED_MPS
                if (isSpike) {
                    val next = filtered.getOrNull(idx + 1)
                    val isGlitchSpike = if (next != null) {
                        val prevToNextM = LocationFixQualityPolicy.haversineMeters(
                            prev.latitude,
                            prev.longitude,
                            next.latitude,
                            next.longitude,
                        )
                        val ptToNextM = LocationFixQualityPolicy.haversineMeters(
                            pt.latitude,
                            pt.longitude,
                            next.latitude,
                            next.longitude,
                        )
                        prevToNextM < ptToNextM
                    } else {
                        pt.accuracyM > 40.0
                    }
                    if (isGlitchSpike) continue
                }
            }
            kept.add(pt)
        }
        return kept
    }

    fun buildTrackWithFallback(
        last24hSamples: List<Pair<String, Long>>,
        latestFallback: Pair<String, Long>?,
        nowMs: Long = System.currentTimeMillis(),
    ): ContactLocationTrack {
        val recent = buildLast24hTrack(last24hSamples, nowMs)
        if (!recent.isEmpty || latestFallback == null) return recent
        val cutoff = nowMs - ContactLocationTrack.LAST_24_HOURS_MS
        val point = parseMetadataJson(latestFallback.first, latestFallback.second, nowMs)
            ?.takeIf { it.timestampMs >= cutoff }
            ?: return recent
        return ContactLocationTrack(listOf(point))
    }
}
