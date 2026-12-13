package fr.sakemaer.relais.reticulum.lxmf

import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LxmfTelemetryInteropTest {

    @Test
    fun telemeterRequestCommandMatchesCanonicalSidebandFormatAndDetectsBothFormats() {
        val canonical = LxmfTelemetryCodec.encodeTelemeterRequestCommand(1_700_000_000L)
        assertEquals(1, canonical.size)
        val payload = canonical[0][LxmfTelemetryCodec.CMD_TELEMETER_REQUEST] as? List<*>
        assertNotNull("CMD_TELEMETER_REQUEST payload must be a 2-element list [timebase, isCollector]", payload)
        assertEquals(listOf(1_700_000_000L, false), payload)

        val collector = LxmfTelemetryCodec.encodeTelemeterRequestCommand(1_700_000_123L, isCollectorRequest = true)
        assertEquals(listOf(1_700_000_123L, true), collector[0][LxmfTelemetryCodec.CMD_TELEMETER_REQUEST])

        assertTrue(LxmfTelemetryCodec.isTelemeterRequest(mapOf(LxmfConstants.FIELD_COMMANDS to canonical)))
        assertTrue(
            LxmfTelemetryCodec.isTelemeterRequest(
                mapOf(LxmfConstants.FIELD_COMMANDS to listOf(mapOf(LxmfTelemetryCodec.CMD_TELEMETER_REQUEST to 1_700_000_000L))),
            ),
        )
        assertFalse(
            LxmfTelemetryCodec.isTelemeterRequest(
                mapOf(LxmfConstants.FIELD_COMMANDS to listOf(mapOf(0x02 to listOf(1)))),
            ),
        )
    }

    @Test
    fun decodeTelemetrySupportsScaledIntegersMapLocationsAndMillisecondTimestamps() {
        // 1. Integer-scaled SID_LOCATION (1e6 lat/lon, 1e2 alt/speed/bearing/acc) + ms SID_TIME
        val intScaledPacked = MinimalMsgPack.pack(
            mapOf(
                LxmfTelemetryCodec.SID_TIME to 1_700_000_123_000L,
                LxmfTelemetryCodec.SID_LOCATION to listOf(
                    48_856_600,
                    2_352_200,
                    3_500,
                    120,
                    9_000,
                    500,
                    1_700_000_123_000L,
                ),
            ),
        )
        val decodedInt = LxmfTelemetryCodec.decodeTelemetryFromFields(
            mapOf(LxmfConstants.FIELD_TELEMETRY to intScaledPacked),
        )
        assertEquals(1, decodedInt.size)
        assertEquals(48.8566, decodedInt[0].telemetry.latitude, 0.0001)
        assertEquals(2.3522, decodedInt[0].telemetry.longitude, 0.0001)
        assertEquals(35.0, decodedInt[0].telemetry.altitudeM, 0.01)
        assertEquals(1.2, decodedInt[0].telemetry.speedMps, 0.01)
        assertEquals(90.0, decodedInt[0].telemetry.bearingDeg, 0.01)
        assertEquals(5.0, decodedInt[0].telemetry.accuracyM, 0.01)
        assertEquals(1_700_000_123L, decodedInt[0].telemetry.fixTimestampSec)

        // 2. Map-encoded SID_LOCATION
        val mapPacked = MinimalMsgPack.pack(
            mapOf(
                LxmfTelemetryCodec.SID_TIME to 1_700_000_500L,
                LxmfTelemetryCodec.SID_LOCATION to mapOf(
                    "lat" to 45.7640,
                    "lon" to 4.8357,
                    "alt" to 170.0,
                    "acc" to 12.5,
                ),
            ),
        )
        val decodedMap = LxmfTelemetryCodec.decodeTelemetryFromFields(
            mapOf(LxmfConstants.FIELD_TELEMETRY to mapPacked),
        )
        assertEquals(1, decodedMap.size)
        assertEquals(45.7640, decodedMap[0].telemetry.latitude, 0.0001)
        assertEquals(4.8357, decodedMap[0].telemetry.longitude, 0.0001)
        assertEquals(170.0, decodedMap[0].telemetry.altitudeM, 0.01)
        assertEquals(12.5, decodedMap[0].telemetry.accuracyM, 0.01)
    }

    @Test
    fun encodeAndDecodeTelemetryRoundTripsAccurately() {
        val sample = LxmfTelemetryCodec.LocationTelemetry(
            latitude = 43.2965,
            longitude = 5.3698,
            altitudeM = 24.5,
            speedMps = 3.2,
            bearingDeg = 180.0,
            accuracyM = 8.4,
            fixTimestampSec = 1_700_123_456L,
            batteryPercent = 82,
            batteryCharging = true,
        )
        val packed = LxmfTelemetryCodec.encodeTelemetryField(sample)
        val decoded = LxmfTelemetryCodec.decodeTelemetryFromFields(mapOf(LxmfConstants.FIELD_TELEMETRY to packed))
        assertEquals(1, decoded.size)
        assertEquals(43.2965, decoded[0].telemetry.latitude, 0.00001)
        assertEquals(5.3698, decoded[0].telemetry.longitude, 0.00001)
        assertEquals(24.5, decoded[0].telemetry.altitudeM, 0.02)
        assertEquals(8.4, decoded[0].telemetry.accuracyM, 0.02)
        assertEquals(1_700_123_456L, decoded[0].telemetry.fixTimestampSec)
        assertEquals(82, decoded[0].telemetry.batteryPercent)
        assertEquals(true, decoded[0].telemetry.batteryCharging)
        val fullGpsAndBasicBatt = LxmfTelemetryCodec.decodeFullSnapshot(packed)!!
        assertFalse(fullGpsAndBasicBatt.hasExtraNonMapSensors)
    }

    @Test
    fun batteryOnlyAndServerSensorsDecodeWithoutLocationAndPreserveValidSensorsWhenLocationIsNullIsland() {
        // 1. Battery-only packet (e.g. headless laptop or server without GPS)
        val laptopBatt = TelemetrySnapshot(
            location = null,
            fixTimestampSec = 1_700_200_000L,
            batteryPercent = 64,
            batteryCharging = false,
            batteryTempC = 31.5,
            cpuLoadPct = 22.4,
            ramUsedPct = 58.0,
            nvmUsedPct = 41.2,
            information = "Test laptop relay",
            customFields = mapOf("uptime" to "4d 3h"),
        )
        val packedLaptop = LxmfTelemetryCodec.encodeTelemetrySnapshot(laptopBatt)
        assertNull("Location-only API still returns null without GPS", LxmfTelemetryCodec.decodeSingleSnapshot(packedLaptop))
        assertTrue(LxmfTelemetryCodec.decodeTelemetryFromFields(mapOf(LxmfConstants.FIELD_TELEMETRY to packedLaptop)).isEmpty())

        val decodedLaptop = LxmfTelemetryCodec.decodeFullSnapshot(packedLaptop)!!
        assertFalse(decodedLaptop.hasLocation)
        assertTrue(decodedLaptop.hasNonLocationSensors)
        assertTrue(decodedLaptop.hasExtraNonMapSensors)
        assertEquals(64, decodedLaptop.batteryPercent)
        assertEquals(false, decodedLaptop.batteryCharging)
        assertEquals(31.5, decodedLaptop.batteryTempC!!, 0.01)
        assertEquals(22.4, decodedLaptop.cpuLoadPct!!, 0.01)
        assertEquals(58.0, decodedLaptop.ramUsedPct!!, 0.01)
        assertEquals(41.2, decodedLaptop.nvmUsedPct!!, 0.01)
        assertEquals("Test laptop relay", decodedLaptop.information)
        assertEquals("4d 3h", decodedLaptop.customFields["uptime"])

        // 2. Map-based Sideband sensors + radio + environment + Null Island coords -> strips Null Island, keeps sensors
        val mixedMap = MinimalMsgPack.pack(
            mapOf(
                LxmfTelemetryCodec.SID_TIME to 1_700_200_120L,
                LxmfTelemetryCodec.SID_LOCATION to listOf(0, 0, 0, 0, 0, 0, 1_700_200_120L),
                LxmfTelemetryCodec.SID_BATTERY to mapOf("percent" to 91, "charging" to true, "temperature" to 28.0),
                LxmfTelemetrySensors.SID_PRESSURE to 1013.25,
                LxmfTelemetrySensors.SID_TEMPERATURE to mapOf("temperature" to 21.5),
                LxmfTelemetrySensors.SID_HUMIDITY to 47.0,
                LxmfTelemetrySensors.SID_AMBIENT_LIGHT to 320.0,
                LxmfTelemetrySensors.SID_PHYSICAL_LINK to listOf(-78.0, 9.5, 88.0),
                LxmfTelemetrySensors.SID_RAM to listOf(4.0, 16.0),
                LxmfTelemetrySensors.SID_NVM to mapOf("used" to 120.0, "total" to 240.0),
            ),
        )
        val fullEntries = LxmfTelemetryCodec.decodeFullTelemetryFromFields(
            mapOf(LxmfConstants.FIELD_TELEMETRY to mixedMap),
        )
        assertEquals(1, fullEntries.size)
        val snap = fullEntries[0].snapshot
        assertNull("Null Island coords stripped", snap.location)
        assertEquals(91, snap.batteryPercent)
        assertEquals(true, snap.batteryCharging)
        assertEquals(28.0, snap.batteryTempC!!, 0.01)
        assertEquals(1013.25, snap.pressureHpa!!, 0.01)
        assertEquals(21.5, snap.temperatureC!!, 0.01)
        assertEquals(47.0, snap.humidityPct!!, 0.01)
        assertEquals(320.0, snap.lightLux!!, 0.01)
        assertEquals(-78.0, snap.rssiDbm!!, 0.01)
        assertEquals(9.5, snap.snrDb!!, 0.01)
        assertEquals(88.0, snap.linkQualityPct!!, 0.01)
        assertEquals(25.0, snap.ramUsedPct!!, 0.01)
        assertEquals(50.0, snap.nvmUsedPct!!, 0.01)
    }
}
