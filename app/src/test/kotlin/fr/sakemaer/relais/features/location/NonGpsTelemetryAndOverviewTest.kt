package fr.sakemaer.relais.features.location

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.core.time.WallClock
import fr.sakemaer.relais.features.location.domain.model.ContactLocationPoint
import fr.sakemaer.relais.features.location.domain.model.ContactLocationTrack
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryExtras
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryOverview
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryParser
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryReading
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundMessageToPersist
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundStoragePort
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundTelemetrySample
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundTelemetrySerializer
import fr.sakemaer.relais.features.messaging.domain.usecase.ProcessInboundLxmfUseCase
import fr.sakemaer.relais.features.privacy.domain.model.GroupMembershipVerdict
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.features.privacy.domain.model.TrustVerdict
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.lxmf.LxmfTelemetryCodec
import fr.sakemaer.relais.reticulum.lxmf.TelemetrySnapshot
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NonGpsTelemetryAndOverviewTest {

    private class FakeStorage : InboundStoragePort {
        val contacts = HashMap<String, Pair<TrustVerdict?, String?>>()
        val messages = ArrayList<InboundMessageToPersist>()
        val telemetrySamples = ArrayList<InboundTelemetrySample>()
        override fun getPrivacySettings() = PrivacySettings()
        override fun getContactTrust(destHash: String) = contacts[destHash.lowercase()] ?: (null to null)
        override fun createPendingRequestContact(destHash: String, displayName: String) {}
        override fun getGroupState(groupIdHex: String, senderDestHash: String) = GroupMembershipVerdict.JOINED to true
        override fun upsertGroupInvite(groupIdHex: String, groupName: String, invitedByHash: String, members: List<LxmfGroupCodec.GroupMemberDescriptor>) {}
        override fun applyGroupMutation(envelope: LxmfGroupCodec.GroupEnvelope, senderDestHash: String) {}
        override fun storeInboundReaction(targetHash: String, conversationId: String, senderHash: String, emoji: String, tsMs: Long) {}
        override fun storeInboundMessage(msg: InboundMessageToPersist) { messages += msg }
        override fun storeInboundTelemetrySample(sample: InboundTelemetrySample) { telemetrySamples += sample }
        override fun rememberContactPublicKeyIfVerified(destHash: String, publicKeyHex: String) {}
        override fun getGroupDisplayName(groupIdHex: String) = null
    }

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null && !(File(dir, "settings.gradle.kts").isFile && File(dir, "app/build.gradle.kts").isFile)) {
            dir = dir.parentFile
        }
        return dir ?: error("Unable to locate repo root")
    }

    @Test
    fun inboundBatteryOnlyAndSensorTelemetryPersistsSilentlyAndBuildsOverview() {
        val peer = RnsIdentity.generate()
        val me = RnsIdentity.generate()
        val peerDest = RnsDestination.destinationHash(peer, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val peerHex = RelaisCryptoPrimitives.toHexLower(peerDest)
        val meDest = RnsDestination.destinationHash(me, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)

        val storage = FakeStorage()
        storage.contacts[peerHex] = TrustVerdict.TRUSTED to "Laptop"
        val nowMs = 1_733_500_000_000L
        val uc = ProcessInboundLxmfUseCase(storage, object : WallClock { override fun currentTimeMillis() = nowMs })

        val sample1 = LxmfTelemetryCodec.encodeTelemetrySnapshot(
            TelemetrySnapshot(
                location = null,
                fixTimestampSec = (nowMs - 120_000L) / 1000L,
                batteryPercent = 48,
                batteryCharging = true,
                cpuLoadPct = 14.5,
                ramUsedPct = 62.0,
                information = "Node \"alpha\"\nline2\tpath\\x\rline3",
                customFields = mapOf("role" to "relay", "host" to "relay\\node"),
            ),
        )
        val sample2 = LxmfTelemetryCodec.encodeTelemetrySnapshot(
            TelemetrySnapshot(
                location = null,
                fixTimestampSec = (nowMs - 30_000L) / 1000L,
                batteryPercent = 52,
                batteryCharging = true,
                temperatureC = 23.4,
            ),
        )

        // 1. Silent FIELD_TELEMETRY without GPS -> stored silently without message or notification
        val notif1 = uc.execute(
            LxmfMessage(
                destinationHash = meDest,
                sourceHash = peerDest,
                timestampSeconds = (nowMs - 120_000L) / 1000.0,
                title = "",
                content = "",
                fields = mapOf(LxmfConstants.FIELD_TELEMETRY to sample1),
            ),
        )
        assertNull(notif1)
        assertTrue(storage.messages.isEmpty())
        assertEquals(1, storage.telemetrySamples.size)

        // 2. Non-GPS telemetry stream (multiple samples)
        val notif2 = uc.execute(
            LxmfMessage(
                destinationHash = meDest,
                sourceHash = peerDest,
                timestampSeconds = (nowMs - 30_000L) / 1000.0,
                title = "",
                content = "",
                fields = mapOf(
                    LxmfConstants.FIELD_TELEMETRY_STREAM to listOf(
                        listOf(peerDest, (nowMs - 30_000L) / 1000L, sample2),
                    ),
                ),
            ),
        )
        assertNull(notif2)
        assertEquals(2, storage.telemetrySamples.size)

        // Overview right after silent/stream telemetry is actively live
        val livePairs = storage.telemetrySamples.map { it.metadataJson to it.timestampMs }
        assertTrue(ContactTelemetryParser.buildOverview(livePairs, livePairs.lastOrNull(), nowMs).isActivelyLiveAt(nowMs))

        // 3. Explicit pin with non-GPS telemetry must not crash or create empty LOCATION chat bubble
        uc.execute(
            LxmfMessage(
                destinationHash = meDest,
                sourceHash = peerDest,
                timestampSeconds = nowMs / 1000.0,
                title = "",
                content = "Check battery",
                fields = mapOf(
                    LxmfConstants.FIELD_TELEMETRY to sample2,
                    LxmfConstants.FIELD_LOCATION_PIN to 1,
                ),
            ),
        )
        assertEquals(1, storage.messages.size)
        assertEquals("TEXT", storage.messages[0].kind)

        // 4. Overview merges chronological non-GPS sensors cleanly without GPS track
        val storedPairs = storage.telemetrySamples.map { it.metadataJson to it.timestampMs }
        val overview = ContactTelemetryParser.buildOverview(storedPairs, storedPairs.lastOrNull(), nowMs)
        assertFalse(overview.hasLocation)
        assertTrue(overview.hasAnyTelemetry)
        assertFalse("No map -> MoreVert extra flag must be false", overview.hasExtraMapTelemetry)
        assertEquals(52, overview.effectiveBatteryPercent)
        assertEquals(true, overview.effectiveBatteryCharging)
        assertFalse("Explicit pin sample (live=false) marks latest reading non-live", overview.isActivelyLiveAt(nowMs))
        val extras = overview.latestReading!!.extras
        assertEquals(14.5, extras.cpuLoadPct!!, 0.01)
        assertEquals(62.0, extras.ramUsedPct!!, 0.01)
        assertEquals(23.4, extras.temperatureC!!, 0.01)
        assertEquals("Node \"alpha\"\nline2\tpath\\x\rline3", extras.information)
        assertEquals("relay", extras.customFields["role"])
        assertEquals("relay\\node", extras.customFields["host"])
    }

    @Test
    fun contactTelemetryOverviewAndParserCoverFallbackMergeAndGatingRules() {
        val nowMs = 1_733_500_000_000L
        val empty = ContactTelemetryOverview()
        assertFalse(empty.hasLocation)
        assertFalse(empty.hasAnyTelemetry)
        assertNull(empty.effectiveBatteryPercent)
        assertNull(empty.effectiveBatteryCharging)
        assertFalse(empty.hasExtraMapTelemetry)
        assertFalse(empty.isActivelyLiveAt(nowMs))

        // Default nowMs parameter + merging 2 readings without customFields
        val defaultNowOverview = ContactTelemetryParser.buildOverview(emptyList(), null)
        assertFalse(defaultNowOverview.hasAnyTelemetry)
        val mergedNoCustom = ContactTelemetryParser.buildOverview(
            last24hSamples = listOf(
                """{"batt":40,"cpu":10,"live":true}""" to (nowMs - 20_000L),
                """{"temp":21.5,"live":true}""" to (nowMs - 10_000L),
            ),
            latestFallback = null,
            nowMs = nowMs,
        )
        assertEquals(40, mergedNoCustom.effectiveBatteryPercent)
        assertEquals(21.5, mergedNoCustom.latestReading!!.extras.temperatureC!!, 0.01)

        // Blank / non-sensor JSON returns null reading
        assertNull(ContactTelemetryParser.parseReading("""{"lat":48.85,"lon":2.35,"live":true}""", nowMs, nowMs))
        assertNull(ContactTelemetryParser.parseReading("""{"info":"   "}""", nowMs, nowMs))

        // Future timestamp falls back, custom unknown escape tolerated
        val skewed = ContactTelemetryParser.parseReading(
            """{"batt":80,"chg":false,"spd":4.5,"brg":90,"btemp":30,"pres":1012,"temp":20,"hum":55,"lux":400,"rssi":-70,"snr":8,"lq":90,"cpu":12,"ram":44,"nvm":77,"info":"ok\/z","custom":{"k":"v"},"ts":9999999999,"live":true}""",
            nowMs - 5_000L,
            nowMs,
        )!!
        assertEquals(nowMs - 5_000L, skewed.timestampMs)
        assertEquals("ok/z", skewed.extras.information)
        assertEquals(4.5, skewed.extras.speedMps!!, 0.01)
        assertEquals(90.0, skewed.extras.bearingDeg!!, 0.01)

        // Fallback sample older than 24h is rejected as expired; within 24h fallback still resolves
        val olderMs = nowMs - 48L * 3600_000L
        val expiredFallbackOverview = ContactTelemetryParser.buildOverview(
            last24hSamples = emptyList(),
            latestFallback = """{"batt":33,"cpu":70,"live":true}""" to olderMs,
            nowMs = nowMs,
        )
        assertFalse(expiredFallbackOverview.hasAnyTelemetry)

        val within12hMs = nowMs - 12L * 3600_000L
        val fallbackOverview = ContactTelemetryParser.buildOverview(
            last24hSamples = emptyList(),
            latestFallback = """{"batt":33,"cpu":70,"live":true}""" to within12hMs,
            nowMs = nowMs,
        )
        assertTrue(fallbackOverview.hasAnyTelemetry)
        assertFalse(fallbackOverview.isActivelyLiveAt(nowMs))
        assertEquals(33, fallbackOverview.effectiveBatteryPercent)
        assertEquals(70.0, fallbackOverview.latestReading!!.extras.cpuLoadPct!!, 0.01)

        // Has location + ONLY basic battery -> hasExtraMapTelemetry MUST be FALSE (no MoreVert icon)
        val locWithBasicBatt = ContactTelemetryOverview(
            track = ContactLocationTrack(
                listOf(ContactLocationPoint(48.85, 2.35, timestampMs = nowMs - 10_000L, isLive = true, batteryPercent = 75, batteryCharging = true)),
            ),
            latestReading = ContactTelemetryReading(
                timestampMs = nowMs - 10_000L,
                isLive = true,
                extras = ContactTelemetryExtras(batteryPercent = 75, batteryCharging = true),
            ),
        )
        assertTrue(locWithBasicBatt.hasLocation)
        assertFalse(locWithBasicBatt.hasExtraMapTelemetry)
        assertEquals(75, locWithBasicBatt.effectiveBatteryPercent)
        assertEquals(true, locWithBasicBatt.effectiveBatteryCharging)

        // Older reading battery loses to newer track point battery, while newer extra sensors still enable MoreVert
        val olderReadingNewerTrack = ContactTelemetryOverview(
            track = ContactLocationTrack(
                listOf(ContactLocationPoint(48.85, 2.35, timestampMs = nowMs - 5_000L, isLive = false, batteryPercent = 90, batteryCharging = false)),
            ),
            latestReading = ContactTelemetryReading(
                timestampMs = nowMs - 60_000L,
                isLive = false,
                extras = ContactTelemetryExtras(batteryPercent = 85, batteryCharging = true, rssiDbm = -75.0),
            ),
        )
        assertEquals(90, olderReadingNewerTrack.effectiveBatteryPercent)
        assertEquals(false, olderReadingNewerTrack.effectiveBatteryCharging)
        assertTrue(olderReadingNewerTrack.hasExtraMapTelemetry)
        assertFalse(olderReadingNewerTrack.isActivelyLiveAt(nowMs))

        // Track point without battery falls back to reading battery
        val trackNoBatt = ContactTelemetryOverview(
            track = ContactLocationTrack(
                listOf(ContactLocationPoint(48.85, 2.35, timestampMs = nowMs - 5_000L, isLive = false, batteryPercent = null, batteryCharging = null)),
            ),
            latestReading = ContactTelemetryReading(
                timestampMs = nowMs - 60_000L,
                isLive = false,
                extras = ContactTelemetryExtras(batteryPercent = 61, batteryCharging = true),
            ),
        )
        assertEquals(61, trackNoBatt.effectiveBatteryPercent)
        assertEquals(true, trackNoBatt.effectiveBatteryCharging)

        // Also cover InboundTelemetrySerializer helper branches cleanly
        val sFull = TelemetrySnapshot(
            location = LxmfTelemetryCodec.LocationTelemetry(48.85, 2.35, 10.0, 2.5, 45.0, 5.0, 1_700_000_000L, 50, true),
            fixTimestampSec = 1_700_000_000L,
            batteryPercent = 50,
            batteryCharging = true,
            batteryTempC = 29.0,
            pressureHpa = 1010.0,
            temperatureC = 22.0,
            humidityPct = 50.0,
            lightLux = 100.0,
            rssiDbm = -80.0,
            snrDb = 6.0,
            linkQualityPct = 75.0,
            cpuLoadPct = 15.0,
            ramUsedPct = 40.0,
            nvmUsedPct = 20.0,
            information = "ok",
            customFields = mapOf("a" to "b"),
        )
        val fullJson = InboundTelemetrySerializer.buildMetaJson(sFull, isLive = false)
        assertTrue(fullJson.contains("\"spd\":2.50") && fullJson.contains("\"brg\":45.00"))
        assertEquals(1_700_000_000_000L, InboundTelemetrySerializer.resolveFixTsMs(sFull, nowMs))
        assertEquals(nowMs, InboundTelemetrySerializer.resolveFixTsMs(sFull.copy(fixTimestampSec = 10L), nowMs))
    }

    @Test
    fun telemetryUiWiringRespectsCleanProfileMoreVertGatingAndNonGpsView() {
        val mainSrc = File(findRepoRoot(), "app/src/main/kotlin/fr/sakemaer/relais")
        val profileSrc = File(mainSrc, "features/contacts/presentation/ContactProfileScreen.kt").readText()
        val sharedProfileSrc = File(
            findRepoRoot(),
            "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/ui/screens/SharedContactProfileScreen.kt",
        ).readText()
        val overlaySrc = File(mainSrc, "ui/ContactProfileLocationOverlay.kt").readText()
        val dialogSrc = File(mainSrc, "features/location/presentation/ContactLocationMapDialog.kt").readText()
        val enStrings = File(findRepoRoot(), "app/src/main/res/values/strings.xml").readText()
        val frStrings = File(findRepoRoot(), "app/src/main/res/values-fr/strings.xml").readText()

        assertTrue(profileSrc.contains("onViewTelemetry"))
        assertTrue(profileSrc.contains("SharedContactProfileScreen("))
        assertTrue(sharedProfileSrc.contains("contact_view_telemetry"))
        assertFalse("ContactProfileScreen must stay clean without raw battery widget", profileSrc.contains("batteryPercent"))
        assertFalse("SharedContactProfileScreen must stay clean without raw battery widget", sharedProfileSrc.contains("batteryPercent"))

        assertTrue(overlaySrc.contains("if (showContactLocationMap)"))
        assertTrue(dialogSrc.contains("overview.hasLocation && overview.hasExtraMapTelemetry"))
        assertTrue(dialogSrc.contains("Icons.Default.MoreVert"))
        assertTrue(dialogSrc.contains("ModalBottomSheet"))
        assertTrue(dialogSrc.contains("ContactTelemetrySensorsContent"))
        assertTrue(dialogSrc.contains("ContactTelemetryEmptyView"))

        assertTrue(enStrings.contains("name=\"contact_view_telemetry\""))
        assertTrue(frStrings.contains("name=\"contact_view_telemetry\""))
        assertTrue(enStrings.contains("name=\"telemetry_more_details\""))
        assertTrue(frStrings.contains("name=\"telemetry_more_details\""))
    }
}
