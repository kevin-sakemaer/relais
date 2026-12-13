package fr.sakemaer.relais.features.location

import fr.sakemaer.relais.features.location.data.SharedLocationFixPool
import fr.sakemaer.relais.features.location.domain.model.ContactLocationPoint
import fr.sakemaer.relais.features.location.domain.model.ContactLocationTrack
import fr.sakemaer.relais.features.location.domain.model.ContactLocationTrackBuilder
import fr.sakemaer.relais.features.location.domain.model.LiveLocationInterval
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class ContactLocationHistoryAndIntervalTest {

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
    fun contactProfileMapHistoryAndSettingsIntervalAreWired() {
        val repoRoot = findRepoRoot()
        val mainSrc = File(repoRoot, "app/src/main/kotlin/fr/sakemaer/relais")

        val profileSrc = File(mainSrc, "features/contacts/presentation/ContactProfileScreen.kt").readText()
        val overlaySrc = File(mainSrc, "ui/RelaisOverlayHost.kt").readText()
        val convHostSrc = File(mainSrc, "ui/RelaisConversationHost.kt").readText()
        val settingsSrc = File(mainSrc, "features/settings/presentation/SettingsScreen.kt").readText()
        val coordSrc = File(mainSrc, "features/location/data/LiveLocationCoordinator.kt").readText()
        val pickerSrc = File(mainSrc, "features/location/presentation/LocationPickerSheet.kt").readText()

        assertTrue(
            "ContactProfileScreen must accept hasTelemetry and onViewTelemetry",
            profileSrc.contains("hasTelemetry") && profileSrc.contains("onViewTelemetry"),
        )
        val profileOverlaySrc = File(mainSrc, "ui/ContactProfileLocationOverlay.kt").readText()
        val profileRepoSrc = File(mainSrc, "data/repository/RelaisProfileAndSettingsQueryRepository.kt").readText()
        assertTrue(
            "RelaisOverlayHost must wire ContactProfileLocationOverlay, ContactProfileLocationOverlay must wire ContactProfileViewModel + ContactLocationMapDialog, and RelaisProfileAndSettingsQueryRepository must wire ContactLocationTrackBuilder",
            overlaySrc.contains("ContactProfileLocationOverlay") &&
                profileOverlaySrc.contains("ContactProfileViewModel") &&
                profileOverlaySrc.contains("ContactLocationMapDialog") &&
                profileRepoSrc.contains("ContactLocationTrackBuilder"),
        )
        assertTrue(
            "RelaisOverlayHost must pass liveLocationInterval and onChangeLiveLocationInterval to SettingsScreen",
            overlaySrc.contains("liveLocationInterval") && overlaySrc.contains("onChangeLiveLocationInterval"),
        )
        assertTrue(
            "RelaisConversationHost must support openLocationPickerOnLaunch",
            convHostSrc.contains("openLocationPickerOnLaunch"),
        )
        assertTrue(
            "SettingsScreen must expose settings_live_location_interval and onChangeLiveLocationInterval",
            settingsSrc.contains("settings_live_location_interval") && settingsSrc.contains("onChangeLiveLocationInterval"),
        )
        assertTrue(
            "LiveLocationCoordinator must use shared clock-aligned pool and Doze alarm scheduler instead of continuous registerUpdates",
            coordSrc.contains("identityDao.getLiveLocationInterval()") &&
                coordSrc.contains("LiveLocationSchedulePolicy") &&
                coordSrc.contains("SharedLocationFixPool") &&
                coordSrc.contains("LiveLocationAlarmScheduler") &&
                !coordSrc.contains("registerUpdates("),
        )
        val serviceSrc = File(mainSrc, "service/RelaisNodeService.kt").readText()
        assertTrue(
            "RelaisNodeService must forward ACTION_LIVE_LOCATION_SLOT_TICK to coordinator",
            serviceSrc.contains("ACTION_LIVE_LOCATION_SLOT_TICK") && serviceSrc.contains("onSlotAlarmWakeup()"),
        )
        assertFalse(
            "LiveLocationCoordinator must not hardcode 45_000L / 60_000L / 40_000L intervals",
            coordSrc.contains("delay(60_000L)") || coordSrc.contains("40_000L"),
        )
        assertTrue(
            "LocationPickerSheet must expand fully, scroll, and offer LiveLocationDuration.UNLIMITED",
            pickerSrc.contains("skipPartiallyExpanded = true") &&
                pickerSrc.contains("verticalScroll(") &&
                pickerSrc.contains("LiveLocationDuration.UNLIMITED"),
        )
    }

    @Test
    fun liveLocationIntervalLookupAndDerivedTimingsAreValid() {
        assertEquals(LiveLocationInterval.ONE_MIN, LiveLocationInterval.DEFAULT)
        assertEquals(LiveLocationInterval.ONE_MIN, LiveLocationInterval.fromSeconds(30))
        assertEquals(LiveLocationInterval.ONE_MIN, LiveLocationInterval.fromSeconds(null))
        assertEquals(LiveLocationInterval.ONE_MIN, LiveLocationInterval.fromSeconds(999))

        val expectedSeconds = listOf(60, 300, 600, 900, 1800)
        assertEquals(expectedSeconds, LiveLocationInterval.entries.map { it.seconds })

        for (entry in LiveLocationInterval.entries) {
            assertEquals(entry, LiveLocationInterval.fromSeconds(entry.seconds))
            assertEquals(entry.seconds * 1000L, entry.millis)
            assertTrue(entry.gpsRequestIntervalMs >= 15_000L)
            assertTrue(entry.minBroadcastGapMs >= 20_000L)
            assertTrue(entry.gpsRequestIntervalMs <= entry.millis)
            assertTrue(entry.minBroadcastGapMs <= entry.millis)
            assertTrue(entry.acquisitionTimeoutMs in 8_000L..15_000L)
        }
    }

    @Test
    fun trackBuilderFiltersLast24hSortsDedupesAndRejectsInvalidCoords() {
        val nowMs = 1_733_500_000_000L
        val h25AgoSec = (nowMs - 25L * 60 * 60 * 1000L) / 1000L
        val h2AgoSec = (nowMs - 2L * 60 * 60 * 1000L) / 1000L
        val min5AgoSec = (nowMs - 5L * 60 * 1000L) / 1000L
        val futureSec = (nowMs + 3_600_000L) / 1000L

        val rawSamples = listOf(
            // Too old (> 24h) -> ignored
            """{"lat":48.80,"lon":2.30,"ts":$h25AgoSec,"live":true}""" to (h25AgoSec * 1000L),
            // Zero island / invalid -> ignored
            """{"lat":0.0,"lon":0.0,"ts":$min5AgoSec,"live":false}""" to (min5AgoSec * 1000L),
            """{"lat":95.0,"lon":2.0,"ts":$min5AgoSec}""" to (min5AgoSec * 1000L),
            """not-json""" to (min5AgoSec * 1000L),
            // Out of chronological order + duplicate
            """{"lat":48.856600,"lon":2.352200,"acc":12.0,"ts":$min5AgoSec,"live":true}""" to (min5AgoSec * 1000L),
            """{"lat":48.8566001,"lon":2.3522001,"acc":12.0,"ts":$min5AgoSec,"live":true}""" to (min5AgoSec * 1000L),
            // Earlier point within 24h
            """{"lat":48.840000,"lon":2.320000,"acc":18.0,"ts":$h2AgoSec,"live":false}""" to (h2AgoSec * 1000L),
            // Future clock skew clamped to fallbackTimestampMs
            """{"lat":48.860000,"lon":2.360000,"ts":$futureSec,"live":true}""" to (nowMs - 60_000L),
        )

        val track = ContactLocationTrackBuilder.buildLast24hTrack(rawSamples, nowMs)
        assertFalse(track.isEmpty)
        assertTrue(track.hasHistory)
        assertEquals(3, track.pointsChronological.size)

        // Chronologically sorted
        assertEquals(48.84, track.pointsChronological[0].latitude, 1e-6)
        assertEquals(48.8566, track.pointsChronological[1].latitude, 1e-6)
        assertEquals(48.86, track.pointsChronological[2].latitude, 1e-6)
        assertEquals(nowMs - 60_000L, track.pointsChronological[2].timestampMs)
        assertNotNull(track.latest)
        assertTrue(track.isActivelyLiveAt(nowMs))

        // Static or stale points are NOT actively live
        val staleTrack = ContactLocationTrack(
            listOf(
                ContactLocationPoint(
                    latitude = 48.85,
                    longitude = 2.35,
                    timestampMs = nowMs - 20L * 60_000L,
                    isLive = true,
                ),
            ),
        )
        assertFalse(staleTrack.isActivelyLiveAt(nowMs))

        val staticTrack = ContactLocationTrack(
            listOf(
                ContactLocationPoint(
                    latitude = 48.85,
                    longitude = 2.35,
                    timestampMs = nowMs - 60_000L,
                    isLive = false,
                ),
            ),
        )
        assertFalse(staticTrack.isActivelyLiveAt(nowMs))
    }

    @Test
    fun sharedLocationFixPoolCoalescesConcurrentCallersAndCachesFreshFix() = runBlocking {
        val clock = AtomicLong(1_000_000L)
        val pool = SharedLocationFixPool<String>(cacheTtlMs = 20_000L)
        val fetchCount = AtomicInteger(0)

        // 10 concurrent callers coalesce onto 1 single GNSS fix
        val concurrentResults = (1..10).map {
            async {
                pool.acquire(nowProvider = { clock.get() }) {
                    val idx = fetchCount.incrementAndGet()
                    delay(80L)
                    "fix-$idx"
                }
            }
        }.awaitAll()
        assertEquals(1, fetchCount.get())
        assertTrue(concurrentResults.all { it == "fix-1" })

        // Subsequent request within 20s TTL reuses cached fix with 0 new GNSS wakes
        clock.addAndGet(10_000L)
        val cachedHit = pool.acquire(nowProvider = { clock.get() }) {
            fetchCount.incrementAndGet()
            "fix-unexpected"
        }
        assertEquals("fix-1", cachedHit)
        assertEquals(1, fetchCount.get())

        // After 20s TTL expiry, a fresh fetch runs once; a null failure never poisons subsequent retries
        clock.addAndGet(15_000L)
        val failedAttempt = pool.acquire(nowProvider = { clock.get() }) {
            fetchCount.incrementAndGet()
            null
        }
        assertNull(failedAttempt)
        assertEquals(2, fetchCount.get())

        val recovered = pool.acquire(nowProvider = { clock.get() }) {
            fetchCount.incrementAndGet()
            "fix-3"
        }
        assertEquals("fix-3", recovered)
        assertEquals(3, fetchCount.get())
    }
}
