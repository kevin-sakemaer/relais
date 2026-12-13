package fr.sakemaer.relais.reticulum

import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfTelemetryCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LxmfTelemetryCodecSanityTest {

    @Test
    fun decodeSingleSnapshot_rejectsNullIslandAndOutOfRangeWhilePreservingPrimeMeridianAndEquator() {
        val exactNullIsland = LxmfTelemetryCodec.encodeTelemetryField(
            LxmfTelemetryCodec.LocationTelemetry(
                latitude = 0.0,
                longitude = 0.0,
                altitudeM = 0.0,
                speedMps = 0.0,
                bearingDeg = 0.0,
                accuracyM = 0.0,
                fixTimestampSec = 1_765_296_000L,
            ),
        )
        assertNull(LxmfTelemetryCodec.decodeSingleSnapshot(exactNullIsland))
        assertTrue(LxmfTelemetryCodec.decodeTelemetryFromFields(mapOf(LxmfConstants.FIELD_TELEMETRY to exactNullIsland)).isEmpty())

        val nearNullIsland = LxmfTelemetryCodec.encodeTelemetryField(
            LxmfTelemetryCodec.LocationTelemetry(
                latitude = 0.0004,
                longitude = -0.0004,
                altitudeM = 0.0,
                speedMps = 0.0,
                bearingDeg = 0.0,
                accuracyM = 5.0,
                fixTimestampSec = 1_765_296_000L,
            ),
        )
        assertNull(LxmfTelemetryCodec.decodeSingleSnapshot(nearNullIsland))

        assertFalse(LxmfTelemetryCodec.isPlausibleCoordinate(0.0, 0.0))
        assertFalse(LxmfTelemetryCodec.isPlausibleCoordinate(Double.NaN, 1.0))
        assertFalse(LxmfTelemetryCodec.isPlausibleCoordinate(91.0, 1.0))

        // Valid Prime Meridian (London) & Equator (Libreville) must remain valid
        assertTrue(LxmfTelemetryCodec.isPlausibleCoordinate(51.5007, 0.0))
        assertTrue(LxmfTelemetryCodec.isPlausibleCoordinate(0.0, 9.45))

        val primeMeridian = LxmfTelemetryCodec.encodeTelemetryField(
            LxmfTelemetryCodec.LocationTelemetry(
                latitude = 51.5007,
                longitude = 0.0,
                altitudeM = 12.0,
                speedMps = 0.0,
                bearingDeg = 0.0,
                accuracyM = 8.0,
                fixTimestampSec = 1_765_296_100L,
            ),
        )
        val decodedLondon = LxmfTelemetryCodec.decodeSingleSnapshot(primeMeridian)
        assertEquals(51.5007, decodedLondon!!.latitude, 1e-5)
        assertEquals(0.0, decodedLondon.longitude, 1e-6)
    }
}
