package fr.sakemaer.relais.features.domain

import fr.sakemaer.relais.features.location.domain.model.ContactLocationPoint
import fr.sakemaer.relais.features.location.domain.model.ContactLocationTrack
import fr.sakemaer.relais.features.location.domain.model.ContactLocationTrackBuilder
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryDisplayState
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryExtras
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryOverview
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryParser
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryReading
import fr.sakemaer.relais.features.location.domain.model.LiveLocationDuration
import fr.sakemaer.relais.features.location.domain.model.LiveLocationInterval
import fr.sakemaer.relais.features.location.domain.model.LiveLocationPermissionPolicy
import fr.sakemaer.relais.features.location.domain.model.LiveLocationSession
import fr.sakemaer.relais.features.location.domain.model.LiveLocationStartAction
import fr.sakemaer.relais.features.location.domain.policy.LiveFixFilterState
import fr.sakemaer.relais.features.location.domain.policy.LiveLocationSchedulePolicy
import fr.sakemaer.relais.features.location.domain.policy.LocationFixQualityPolicy
import fr.sakemaer.relais.features.location.domain.policy.LocationFixSample
import fr.sakemaer.relais.features.location.domain.policy.LocationProviderKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SharedLocationDomainTest {

    @Test
    fun contactLocationTrackParsesDedupesAndFiltersOutliers() {
        val nowMs = 1_750_000_000_000L
        val tsSec = nowMs / 1000L
        assertNull(ContactLocationTrackBuilder.parseMetadataJson("""{"lon":1.44}""", nowMs, nowMs))
        assertNull(ContactLocationTrackBuilder.parseMetadataJson("""{"lat":43.6}""", nowMs, nowMs))
        assertNull(ContactLocationTrackBuilder.parseMetadataJson("""{"lat":95.0,"lon":1.4}""", nowMs, nowMs))
        assertNull(ContactLocationTrackBuilder.parseMetadataJson("""{"lat":43.6,"lon":190.0}""", nowMs, nowMs))
        assertNull(ContactLocationTrackBuilder.parseMetadataJson("""{"lat":0.0,"lon":0.0}""", nowMs, nowMs))

        val parsed = ContactLocationTrackBuilder.parseMetadataJson(
            """{"lat":43.6,"lon":1.44,"alt":150.5,"acc":12.0,"ts":${tsSec + 1000},"live":true,"batt":87,"chg":true}""",
            fallbackTimestampMs = nowMs - 5_000L,
            nowMs = nowMs,
        )
        assertNotNull(parsed)
        assertEquals(nowMs - 5_000L, parsed.timestampMs)
        assertTrue(parsed.isLive)
        assertEquals(87, parsed.batteryPercent)
        assertEquals(true, parsed.batteryCharging)

        val noTsParsed = ContactLocationTrackBuilder.parseMetadataJson(
            """{"lat":43.6,"lon":1.44,"ts":123,"batt":120}""",
            fallbackTimestampMs = nowMs,
            nowMs = nowMs,
        )
        assertNotNull(noTsParsed)
        assertNull(noTsParsed.batteryPercent)
        assertEquals(0.0, noTsParsed.altitudeM)
        assertEquals(0.0, noTsParsed.accuracyM)

        assertTrue(ContactLocationTrackBuilder.buildLast24hTrack(emptyList(), nowMs).isEmpty)

        // All coarse fallback picks best accuracy then newest timestamp
        val coarseOnly = listOf(
            """{"lat":43.600,"lon":1.440,"acc":400.0,"ts":${tsSec - 30}}""" to nowMs,
            """{"lat":43.601,"lon":1.441,"acc":250.0,"ts":${tsSec - 20}}""" to nowMs,
        )
        val coarseTrack = ContactLocationTrackBuilder.buildLast24hTrack(coarseOnly, nowMs)
        assertEquals(1, coarseTrack.pointsChronological.size)
        assertEquals(250.0, coarseTrack.latest?.accuracyM)

        // Dedupe, middle glitch spike removal, and trailing coarse jump rejection
        val mixed = listOf(
            """{"lat":43.600000,"lon":1.440000,"acc":10.0,"ts":${tsSec - 100}}""" to nowMs,
            """{"lat":43.600000,"lon":1.440000,"acc":10.0,"ts":${tsSec - 100}}""" to nowMs, // duplicate
            """{"lat":48.856600,"lon":2.352200,"acc":15.0,"ts":${tsSec - 80}}""" to nowMs, // glitch spike
            """{"lat":43.600200,"lon":1.440200,"acc":10.0,"ts":${tsSec - 60}}""" to nowMs, // back in Toulouse
            """{"lat":48.856600,"lon":2.352200,"acc":60.0,"ts":${tsSec - 40}}""" to nowMs, // trailing spike acc > 40
        )
        val filteredTrack = ContactLocationTrackBuilder.buildLast24hTrack(mixed, nowMs)
        assertEquals(2, filteredTrack.pointsChronological.size)
        assertTrue(filteredTrack.hasHistory)

        // Trailing jump with good accuracy is kept; real distant move where next is closer to pt is kept
        val realMove = listOf(
            """{"lat":43.6000,"lon":1.4400,"acc":0.0,"ts":${tsSec - 120}}""" to nowMs,
            """{"lat":44.8378,"lon":-0.5792,"acc":10.0,"ts":${tsSec - 100}}""" to nowMs,
            """{"lat":44.8380,"lon":-0.5795,"acc":10.0,"ts":${tsSec - 80}}""" to nowMs,
            """{"lat":48.8566,"lon":2.3522,"acc":20.0,"ts":${tsSec - 10}}""" to nowMs,
        )
        val realMoveTrack = ContactLocationTrackBuilder.buildLast24hTrack(realMove, nowMs)
        assertEquals(4, realMoveTrack.pointsChronological.size)

        // Live window + fallback within 24h vs expired > 24h
        val expiredFallback = """{"lat":43.6,"lon":1.44,"ts":${tsSec - 90_000}}""" to (nowMs - 90_000_000L)
        assertTrue(ContactLocationTrackBuilder.buildTrackWithFallback(emptyList(), expiredFallback, nowMs).isEmpty)
        assertTrue(ContactLocationTrackBuilder.buildTrackWithFallback(emptyList(), null, nowMs).isEmpty)
        val freshFallback = """{"lat":43.6,"lon":1.44,"ts":${tsSec - 60},"live":true}""" to nowMs
        val fallbackTrack = ContactLocationTrackBuilder.buildTrackWithFallback(emptyList(), freshFallback, nowMs)
        assertFalse(fallbackTrack.isEmpty)
        assertFalse(fallbackTrack.hasHistory)
        assertTrue(fallbackTrack.isActivelyLiveAt(nowMs))
        assertFalse(fallbackTrack.isActivelyLiveAt(nowMs + 20 * 60_000L))
        assertFalse(ContactLocationTrack(emptyList()).isActivelyLiveAt(nowMs))
        // Default nowMs path
        assertTrue(ContactLocationTrackBuilder.buildTrackWithFallback(emptyList(), null).isEmpty)
    }

    @Test
    fun liveLocationModelsAndPermissionPolicy() {
        val bounded = LiveLocationSession("alice", false, 1000L, 5000L, 1000L, true)
        assertFalse(bounded.isUnlimited)
        assertFalse(bounded.isExpiredAt(4000L))
        assertTrue(bounded.isExpiredAt(5000L))
        assertEquals(1000L, bounded.remainingMsAt(4000L))
        assertEquals(0L, bounded.remainingMsAt(7000L))

        val unlimited = LiveLocationSession("grp", true, 1000L, null, 1000L, true)
        assertTrue(unlimited.isUnlimited)
        assertFalse(unlimited.isExpiredAt(Long.MAX_VALUE))
        assertNull(unlimited.remainingMsAt(2000L))

        assertEquals(LiveLocationInterval.ONE_MIN, LiveLocationInterval.fromSeconds(30))
        assertEquals(LiveLocationInterval.FIVE_MIN, LiveLocationInterval.fromSeconds(300))
        assertEquals(LiveLocationInterval.TEN_MIN, LiveLocationInterval.fromSeconds(600))
        assertEquals(LiveLocationInterval.FIFTEEN_MIN, LiveLocationInterval.fromSeconds(900))
        assertEquals(LiveLocationInterval.THIRTY_MIN, LiveLocationInterval.fromSeconds(1800))
        assertEquals(LiveLocationInterval.ONE_MIN, LiveLocationInterval.fromSeconds(null))
        assertEquals(LiveLocationInterval.ONE_MIN, LiveLocationInterval.fromSeconds(999))
        assertEquals(60_000L, LiveLocationInterval.ONE_MIN.millis)
        assertEquals(45_000L, LiveLocationInterval.ONE_MIN.gpsRequestIntervalMs)
        assertEquals(48_000L, LiveLocationInterval.ONE_MIN.minBroadcastGapMs)
        assertEquals(8_000L, LiveLocationInterval.ONE_MIN.acquisitionTimeoutMs)
        assertEquals(15_000L, LiveLocationInterval.FIVE_MIN.acquisitionTimeoutMs)
        assertEquals(LiveLocationDuration.FIFTEEN_MIN.millis, 15L * 60_000L)
        assertEquals(LiveLocationDuration.ONE_HOUR.millis, 60L * 60_000L)
        assertEquals(LiveLocationDuration.EIGHT_HOURS.millis, 8L * 60L * 60_000L)

        assertEquals(
            LiveLocationStartAction.REQUIRE_BACKGROUND_PERMISSION,
            LiveLocationPermissionPolicy.resolveStartAction(LiveLocationDuration.UNLIMITED, false),
        )
        assertEquals(
            LiveLocationStartAction.START_IMMEDIATELY,
            LiveLocationPermissionPolicy.resolveStartAction(LiveLocationDuration.UNLIMITED, true),
        )
        assertEquals(
            LiveLocationStartAction.START_IMMEDIATELY,
            LiveLocationPermissionPolicy.resolveStartAction(LiveLocationDuration.ONE_HOUR, false),
        )
    }

    @Test
    fun locationFixQualityPolicyCoversProvidersRankingAndJumpConfirmation() {
        assertEquals(LocationProviderKind.GPS, LocationFixQualityPolicy.parseProvider(" gps "))
        assertEquals(LocationProviderKind.FUSED, LocationFixQualityPolicy.parseProvider("FUSED"))
        assertEquals(LocationProviderKind.NETWORK, LocationFixQualityPolicy.parseProvider("network"))
        assertEquals(LocationProviderKind.PASSIVE, LocationFixQualityPolicy.parseProvider("passive"))
        assertEquals(LocationProviderKind.UNKNOWN, LocationFixQualityPolicy.parseProvider(null))
        assertEquals(LocationProviderKind.UNKNOWN, LocationFixQualityPolicy.parseProvider("other"))

        assertFalse(LocationFixQualityPolicy.isValidCoordinate(Double.NaN, 1.0))
        assertFalse(LocationFixQualityPolicy.isValidCoordinate(0.0, 0.0))
        assertTrue(LocationFixQualityPolicy.isValidCoordinate(43.6, 1.44))

        val now = 1_750_000_000_000L
        assertFalse(LocationFixQualityPolicy.isFixAcceptable(LocationFixSample(0.0, 0.0, 10.0, now), now))
        assertFalse(LocationFixQualityPolicy.isFixAcceptable(LocationFixSample(43.6, 1.44, 0.0, now), now))
        assertFalse(LocationFixQualityPolicy.isFixAcceptable(LocationFixSample(43.6, 1.44, 200.0, now), now))
        assertFalse(LocationFixQualityPolicy.isFixAcceptable(LocationFixSample(43.6, 1.44, 10.0, now - 999_999L), now))

        assertNull(LocationFixQualityPolicy.pickBestCandidate(emptyList(), now))
        val best = LocationFixQualityPolicy.pickBestCandidate(
            listOf(
                LocationFixSample(43.6, 1.44, 20.0, now - 1_000L, LocationProviderKind.PASSIVE),
                LocationFixSample(43.6, 1.44, 20.0, now - 1_000L, LocationProviderKind.NETWORK),
                LocationFixSample(43.6, 1.44, 20.0, now - 1_000L, LocationProviderKind.UNKNOWN),
                LocationFixSample(43.6, 1.44, 15.0, now - 2_000L, LocationProviderKind.GPS),
                LocationFixSample(43.6, 1.44, 15.0, now - 1_500L, LocationProviderKind.FUSED),
                LocationFixSample(43.6, 1.44, 15.0, now - 500L, LocationProviderKind.GPS),
                LocationFixSample(43.6, 1.44, 10.0, now - 300_000L, LocationProviderKind.GPS), // older > 2min
            ),
            now,
        )
        assertEquals(now - 500L, best?.timestampMs)

        // Newer candidate beats old best when delta > 2 min; old candidate is skipped vs newer; equal score keeps newer ts
        val olderVsNewer = LocationFixQualityPolicy.pickBestCandidate(
            listOf(
                LocationFixSample(43.6, 1.44, 20.0, now - 200_000L, LocationProviderKind.GPS),
                LocationFixSample(43.6, 1.44, 25.0, now - 10_000L, LocationProviderKind.FUSED),
                LocationFixSample(43.6, 1.44, 25.0, now - 15_000L, LocationProviderKind.FUSED),
                LocationFixSample(43.6, 1.44, 10.0, now - 200_000L, LocationProviderKind.GPS),
            ),
            now,
        )
        assertEquals(now - 10_000L, olderVsNewer?.timestampMs)

        var state = LiveFixFilterState()
        val invalidDec = LocationFixQualityPolicy.evaluateLiveFix(LocationFixSample(43.6, 1.44, 250.0, now), state, now)
        assertFalse(invalidDec.accept)

        val gps1 = LocationFixSample(43.6, 1.44, 10.0, now - 30_000L, LocationProviderKind.GPS)
        val dec1 = LocationFixQualityPolicy.evaluateLiveFix(gps1, state, now)
        assertTrue(dec1.accept)
        state = dec1.nextState

        // Older timestamp rejected
        assertFalse(LocationFixQualityPolicy.evaluateLiveFix(gps1.copy(timestampMs = now - 40_000L), state, now).accept)
        // Coarse network fix rejected while recent accurate GPS is present
        assertFalse(
            LocationFixQualityPolicy.evaluateLiveFix(
                LocationFixSample(43.6, 1.44, 30.0, now - 20_000L, LocationProviderKind.NETWORK),
                state,
                now,
            ).accept,
        )
        // Passive jump pending then confirmed
        val jump1 = LocationFixSample(48.8566, 2.3522, 20.0, now - 10_000L, LocationProviderKind.GPS)
        val decJump1 = LocationFixQualityPolicy.evaluateLiveFix(jump1, state, now)
        assertFalse(decJump1.accept)
        assertEquals(jump1, decJump1.nextState.pendingJump)

        val jump2 = LocationFixSample(48.8567, 2.3523, 20.0, now, LocationProviderKind.FUSED)
        val decJump2 = LocationFixQualityPolicy.evaluateLiveFix(jump2, decJump1.nextState, now)
        assertTrue(decJump2.accept)
        assertNull(decJump2.nextState.pendingJump)
    }

    @Test
    fun telemetryParserBuildsOverviewMergesAllSensorsAndResolvesDisplayState() {
        val nowMs = 1_750_000_000_000L
        val tsSec = nowMs / 1000L

        assertEquals(ContactTelemetryDisplayState.LOADING, ContactTelemetryOverview().resolveDisplayState(false))
        assertEquals(ContactTelemetryDisplayState.EMPTY, ContactTelemetryOverview().resolveDisplayState(true))

        assertNull(ContactTelemetryParser.parseReading("""{"ts":$tsSec}""", nowMs, nowMs))

        val s1 = """{"ts":${tsSec - 120},"live":false,"batt":70,"chg":false,"btemp":28.5,"pres":1013.2,"info":"line1\nline2\r\t\"q\"\\\x"}""" to nowMs
        val s2 = """{"lat":43.6,"lon":1.44,"acc":8.0,"ts":${tsSec + 1000},"live":true,"batt":69,"chg":true,"spd":3.5,"brg":120.0,"temp":21.0,"hum":45.0,"lux":500.0,"rssi":-72.0,"snr":9.5,"lq":92.0,"cpu":18.0,"ram":42.0,"nvm":61.0,"custom":{"fw":"1.2","bad":""}}""" to nowMs
        val noCustomMerged = ContactTelemetryParser.buildOverview(
            listOf("""{"ts":${tsSec - 50},"temp":10.0}""" to nowMs, """{"ts":${tsSec - 10},"hum":50.0}""" to nowMs),
            null,
            nowMs,
        )
        assertEquals(10.0, noCustomMerged.latestReading?.extras?.temperatureC)
        val overview = ContactTelemetryParser.buildOverview(listOf(s1, s2), null, nowMs)
        assertEquals(ContactTelemetryDisplayState.MAP, overview.resolveDisplayState(true))
        assertTrue(overview.hasLocation)
        assertTrue(overview.hasDisplayableReading)
        assertTrue(overview.hasAnyTelemetry)
        assertTrue(overview.hasExtraMapTelemetry)
        assertTrue(overview.isActivelyLiveAt(nowMs))
        assertEquals(69, overview.effectiveBatteryPercent)
        assertEquals(true, overview.effectiveBatteryCharging)
        assertEquals("1.2", overview.latestReading?.extras?.customFields?.get("fw"))
        assertSame(overview, overview.activeWithinWindowAt(nowMs))

        // Expired window drops all entries
        val expired = overview.activeWithinWindowAt(nowMs + 48L * 3600_000L)
        assertEquals(ContactTelemetryDisplayState.EMPTY, expired.resolveDisplayState(true))
        assertFalse(expired.isActivelyLiveAt(nowMs))

        // Sensor-only without location -> SENSORS state + fallback battery from track or reading
        val sensorOnly = ContactTelemetryParser.buildOverview(
            emptyList(),
            """{"ts":${tsSec - 60},"batt":88,"chg":false,"custom":{"node":"vps"}}""" to (nowMs - 60_000L),
            nowMs,
        )
        assertEquals(ContactTelemetryDisplayState.SENSORS, sensorOnly.resolveDisplayState(false))
        assertEquals(88, sensorOnly.effectiveBatteryPercent)
        assertEquals(false, sensorOnly.effectiveBatteryCharging)

        // Track battery fallback when latestReading has no battery
        val trackBattOverview = ContactTelemetryOverview(
            track = ContactLocationTrack(listOf(ContactLocationPoint(43.6, 1.44, timestampMs = nowMs - 1_000L, batteryPercent = 55, batteryCharging = true))),
            latestReading = ContactTelemetryReading(nowMs - 2_000L, false, ContactTelemetryExtras(temperatureC = 19.0)),
        )
        assertEquals(55, trackBattOverview.effectiveBatteryPercent)
        assertEquals(true, trackBattOverview.effectiveBatteryCharging)
        val readingBattOverride = ContactTelemetryOverview(
            track = ContactLocationTrack(listOf(ContactLocationPoint(43.6, 1.44, timestampMs = nowMs - 1_000L, batteryPercent = 55, batteryCharging = true))),
            latestReading = ContactTelemetryReading(nowMs - 2_000L, false, ContactTelemetryExtras(batteryPercent = 40)),
        )
        assertEquals(55, readingBattOverride.effectiveBatteryPercent)
        val noTrackBattFallback = ContactTelemetryOverview(
            track = ContactLocationTrack(listOf(ContactLocationPoint(43.6, 1.44, timestampMs = nowMs - 1_000L))),
            latestReading = ContactTelemetryReading(nowMs - 5_000L, false, ContactTelemetryExtras(batteryPercent = 33, batteryCharging = true)),
        )
        assertEquals(33, noTrackBattFallback.effectiveBatteryPercent)
        assertEquals(true, noTrackBattFallback.effectiveBatteryCharging)
        assertEquals(ContactTelemetryExtras(speedMps = 2.0).hasStandaloneSensor, false)
        assertTrue(ContactTelemetryExtras(bearingDeg = 90.0).hasNonMapTelemetry)
        assertTrue(ContactTelemetryExtras(pressureHpa = 1000.0).hasNonMapTelemetry)
        assertTrue(ContactTelemetryExtras(humidityPct = 50.0).hasNonMapTelemetry)
        assertTrue(ContactTelemetryExtras(lightLux = 100.0).hasNonMapTelemetry)
        assertTrue(ContactTelemetryExtras(rssiDbm = -80.0).hasNonMapTelemetry)
        assertTrue(ContactTelemetryExtras(snrDb = 5.0).hasNonMapTelemetry)
        assertTrue(ContactTelemetryExtras(linkQualityPct = 80.0).hasNonMapTelemetry)
        assertTrue(ContactTelemetryExtras(cpuLoadPct = 10.0).hasNonMapTelemetry)
        assertTrue(ContactTelemetryExtras(ramUsedPct = 30.0).hasNonMapTelemetry)
        assertTrue(ContactTelemetryExtras(nvmUsedPct = 40.0).hasNonMapTelemetry)
        assertTrue(ContactTelemetryExtras(batteryTempC = 32.0).hasStandaloneSensor)
        // Default buildOverview(nowMs)
        assertTrue(ContactTelemetryParser.buildOverview(emptyList(), null).resolveDisplayState(true) == ContactTelemetryDisplayState.EMPTY)
    }

    @Test
    fun liveLocationSchedulePolicyAlignsWallClockSlotsAndCachesSharedFixes() {
        val oneMin = 60_000L
        val fiveMin = 300_000L
        val tenMin = 600_000L
        val base12h = 1_734_091_200_000L // Exact multiple of 30 minutes (0 mod 1_800_000)

        assertEquals(base12h, LiveLocationSchedulePolicy.currentSlotMs(base12h + 42_000L, oneMin))
        assertEquals(base12h + oneMin, LiveLocationSchedulePolicy.nextSlotMs(base12h + 42_000L, oneMin))
        assertEquals(base12h + fiveMin, LiveLocationSchedulePolicy.nextSlotMs(base12h + 42_000L, fiveMin))
        assertEquals(base12h + tenMin, LiveLocationSchedulePolicy.nextSlotMs(base12h + fiveMin + 1_000L, tenMin))
        assertEquals(base12h + 123L, LiveLocationSchedulePolicy.currentSlotMs(base12h + 123L, 0L))
        assertEquals(base12h + 123L, LiveLocationSchedulePolicy.nextSlotMs(base12h + 123L, -1L))

        // Due slot checks: early tolerance, exact boundary, late wakeup, dedupe guard, non-positive interval
        assertNull(LiveLocationSchedulePolicy.resolveDueSlotMs(base12h, 0L, 0L))
        assertEquals(base12h + fiveMin, LiveLocationSchedulePolicy.resolveDueSlotMs(base12h + fiveMin - 1_500L, fiveMin, base12h))
        assertNull(LiveLocationSchedulePolicy.resolveDueSlotMs(base12h + fiveMin - 1_500L, fiveMin, base12h + fiveMin))
        assertEquals(base12h + fiveMin, LiveLocationSchedulePolicy.resolveDueSlotMs(base12h + fiveMin + 25_000L, fiveMin, base12h))
        assertNull(LiveLocationSchedulePolicy.resolveDueSlotMs(base12h + fiveMin + 25_000L, fiveMin, base12h + fiveMin))

        // Delay calculation
        assertEquals(1_000L, LiveLocationSchedulePolicy.delayUntilNextSlotMs(base12h, 0L, 0L))
        assertEquals(0L, LiveLocationSchedulePolicy.delayUntilNextSlotMs(base12h + fiveMin + 5_000L, fiveMin, base12h))
        assertEquals(fiveMin - 5_000L, LiveLocationSchedulePolicy.delayUntilNextSlotMs(base12h + fiveMin + 5_000L, fiveMin, base12h + fiveMin))
        assertEquals(1_000L, LiveLocationSchedulePolicy.delayUntilNextSlotMs(base12h + fiveMin - 200L, fiveMin, base12h + fiveMin))

        // Cache freshness & per-session dedupe
        assertFalse(LiveLocationSchedulePolicy.isSharedFixCacheFresh(0L, base12h))
        assertTrue(LiveLocationSchedulePolicy.isSharedFixCacheFresh(base12h, base12h + 10_000L))
        assertFalse(LiveLocationSchedulePolicy.isSharedFixCacheFresh(base12h, base12h + 25_000L))
        assertFalse(LiveLocationSchedulePolicy.isSharedFixCacheFresh(base12h + 1_000L, base12h))

        assertTrue(LiveLocationSchedulePolicy.isSessionDueForSlot(0L, base12h))
        assertTrue(LiveLocationSchedulePolicy.isSessionDueForSlot(base12h - 20_000L, base12h))
        assertFalse(LiveLocationSchedulePolicy.isSessionDueForSlot(base12h - 5_000L, base12h))
    }
}
