package fr.sakemaer.relais.reticulum.lxmf

import fr.sakemaer.relais.reticulum.crypto.MinimalMsgPack
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Interoperable Sideband / Columba / RTH `FIELD_TELEMETRY` (`0x02`), `FIELD_TELEMETRY_STREAM` (`0x03`),
 * and `FIELD_COMMANDS` (`0x09`) codec.
 *
 * Encodes `SID_LOCATION (0x02)` in Sideband's canonical big-endian scaled fixed-point format:
 * `[!i lat*1e6, !i lon*1e6, !i alt*1e2, !I speed*1e2, !i bearing*1e2, !H accuracy*1e2, updatedEpochSec]`
 * and tolerates both binary fixed-point and numeric float/int arrays on decode.
 */
object LxmfTelemetryCodec {

    const val SID_TIME = 0x01
    const val SID_LOCATION = 0x02
    const val SID_BATTERY = 0x04

    const val CMD_TELEMETER_REQUEST = 0x01
    const val NULL_ISLAND_EPSILON_DEG = 0.001

    fun isPlausibleCoordinate(latitude: Double, longitude: Double): Boolean =
        latitude.isFinite() &&
            longitude.isFinite() &&
            latitude in -90.0..90.0 &&
            longitude in -180.0..180.0 &&
            !(kotlin.math.abs(latitude) < NULL_ISLAND_EPSILON_DEG && kotlin.math.abs(longitude) < NULL_ISLAND_EPSILON_DEG)

    data class LocationTelemetry(
        val latitude: Double,
        val longitude: Double,
        val altitudeM: Double,
        val speedMps: Double,
        val bearingDeg: Double,
        val accuracyM: Double,
        val fixTimestampSec: Long,
        val batteryPercent: Int? = null,
        val batteryCharging: Boolean? = null,
    )

    data class TelemetryStreamEntry(
        val peerHash: ByteArray?,
        val receivedAtSec: Long,
        val telemetry: LocationTelemetry,
    )

    fun encodeTelemetryField(loc: LxmfTelemetryCodec.LocationTelemetry): ByteArray =
        encodeTelemetrySnapshot(
            TelemetrySnapshot(
                location = loc,
                fixTimestampSec = loc.fixTimestampSec,
                batteryPercent = loc.batteryPercent,
                batteryCharging = loc.batteryCharging,
            ),
        )

    fun encodeTelemetrySnapshot(snap: TelemetrySnapshot): ByteArray {
        val sensorMap = LinkedHashMap<Int, Any?>()
        sensorMap[SID_TIME] = snap.fixTimestampSec
        snap.location?.let { loc ->
            sensorMap[SID_LOCATION] = listOf<Any?>(
                packSignedI32((loc.latitude * 1_000_000.0).roundToLong().toInt()),
                packSignedI32((loc.longitude * 1_000_000.0).roundToLong().toInt()),
                packSignedI32((loc.altitudeM * 100.0).roundToLong().toInt()),
                packUnsignedI32((loc.speedMps.coerceAtLeast(0.0) * 100.0).roundToLong()),
                packSignedI32((loc.bearingDeg * 100.0).roundToLong().toInt()),
                packUnsignedI16((loc.accuracyM.coerceIn(0.0, 655.35) * 100.0).roundToInt()),
                loc.fixTimestampSec,
            )
        }
        if (snap.batteryPercent != null) {
            sensorMap[SID_BATTERY] = listOf<Any?>(
                snap.batteryPercent.toDouble(),
                snap.batteryCharging == true,
                snap.batteryTempC,
            )
        }
        LxmfTelemetrySensors.encodeExtraSensors(snap, sensorMap)
        return MinimalMsgPack.pack(sensorMap)
    }

    fun encodeTelemeterRequestCommand(
        timebaseSec: Long? = null,
        isCollectorRequest: Boolean = false,
    ): List<Map<Int, Any?>> =
        listOf(mapOf(CMD_TELEMETER_REQUEST to listOf(timebaseSec ?: 0L, isCollectorRequest)))

    fun isTelemeterRequest(fields: Map<Int, Any?>): Boolean {
        val cmds = fields[LxmfConstants.FIELD_COMMANDS] as? List<*> ?: return false
        return cmds.any { entry ->
            val m = entry as? Map<*, *> ?: return@any false
            m.keys.any { (it as? Number)?.toInt() == CMD_TELEMETER_REQUEST }
        }
    }

    fun isExplicitLocationPin(fields: Map<Int, Any?>): Boolean = when (val raw = fields[LxmfConstants.FIELD_LOCATION_PIN]) {
        is Boolean -> raw
        is Number -> raw.toInt() != 0
        else -> false
    }

    fun decodeTelemetryFromFields(fields: Map<Int, Any?>): List<TelemetryStreamEntry> =
        decodeFullTelemetryFromFields(fields).mapNotNull { entry ->
            val loc = entry.snapshot.location ?: return@mapNotNull null
            TelemetryStreamEntry(peerHash = entry.peerHash, receivedAtSec = entry.receivedAtSec, telemetry = loc)
        }

    fun decodeFullTelemetryFromFields(fields: Map<Int, Any?>): List<TelemetryFullStreamEntry> {
        val results = ArrayList<TelemetryFullStreamEntry>()

        fields[LxmfConstants.FIELD_TELEMETRY]?.let { raw ->
            decodeFullSnapshot(raw)?.let { snap ->
                results.add(TelemetryFullStreamEntry(peerHash = null, receivedAtSec = snap.fixTimestampSec, snapshot = snap))
            }
        }

        val stream = fields[LxmfConstants.FIELD_TELEMETRY_STREAM] as? List<*>
        if (stream != null) {
            for (item in stream) {
                val tuple = item as? List<*> ?: continue
                if (tuple.size < 3) continue
                val peerHash = tuple[0] as? ByteArray
                val ts = normalizeEpochSec((tuple[1] as? Number)?.toLong() ?: 0L)
                val snap = decodeFullSnapshot(tuple[2]) ?: continue
                results.add(
                    TelemetryFullStreamEntry(
                        peerHash = peerHash,
                        receivedAtSec = if (ts > 0L) ts else snap.fixTimestampSec,
                        snapshot = snap,
                    ),
                )
            }
        }
        return results
    }

    fun decodeSingleSnapshot(raw: Any?): LocationTelemetry? = decodeFullSnapshot(raw)?.location

    fun decodeFullSnapshot(raw: Any?): TelemetrySnapshot? {
        val sensorMap: Map<*, *> = when (raw) {
            is ByteArray -> runCatching { MinimalMsgPack.unpack(raw) }.getOrNull() as? Map<*, *> ?: return null
            is Map<*, *> -> raw
            else -> return null
        }

        var snapshotTs = 0L
        var locValue: Any? = null
        var batteryValue: Any? = null

        for ((k, v) in sensorMap) {
            when ((k as? Number)?.toInt()) {
                SID_TIME -> snapshotTs = normalizeEpochSec((v as? Number)?.toLong() ?: 0L).takeIf { it > 0L } ?: snapshotTs
                SID_LOCATION -> locValue = v
                SID_BATTERY -> batteryValue = v
            }
        }

        val (battPct, battCharging, battTempC) = LxmfTelemetrySensors.decodeBattery(batteryValue)
        val extra = LxmfTelemetrySensors.decodeExtraSensors(sensorMap, battTempC)
        val (loc, locTs) = decodeLocationPart(locValue, snapshotTs, battPct, battCharging)
        val effectiveTs = loc?.fixTimestampSec ?: locTs.takeIf { it > 0L } ?: (System.currentTimeMillis() / 1000L)

        val snapshot = TelemetrySnapshot(
            location = loc,
            fixTimestampSec = effectiveTs,
            batteryPercent = battPct,
            batteryCharging = battCharging,
            batteryTempC = extra.batteryTempC,
            pressureHpa = extra.pressureHpa,
            temperatureC = extra.temperatureC,
            humidityPct = extra.humidityPct,
            lightLux = extra.lightLux,
            rssiDbm = extra.rssiDbm,
            snrDb = extra.snrDb,
            linkQualityPct = extra.linkQualityPct,
            cpuLoadPct = extra.cpuLoadPct,
            ramUsedPct = extra.ramUsedPct,
            nvmUsedPct = extra.nvmUsedPct,
            information = extra.information,
            customFields = extra.customFields,
        )
        return if (snapshot.hasLocation || snapshot.hasNonLocationSensors) snapshot else null
    }

    private fun decodeLocationPart(
        locValue: Any?,
        snapshotTs: Long,
        battPct: Int?,
        battCharging: Boolean?,
    ): Pair<LocationTelemetry?, Long> {
        var lat: Double? = null
        var lon: Double? = null
        var alt = 0.0
        var speed = 0.0
        var bearing = -1.0
        var accuracy = 0.0
        var updatedTs = snapshotTs

        when (locValue) {
            is List<*> -> if (locValue.size >= 2) {
                val scaleInts = isIntegerScaledCoord(locValue[0]) || isIntegerScaledCoord(locValue[1])
                lat = decodeCoordOrScaled(locValue[0], 1_000_000.0, scaleInts)
                lon = decodeCoordOrScaled(locValue[1], 1_000_000.0, scaleInts)
                alt = locValue.getOrNull(2)?.let { decodeCoordOrScaled(it, 100.0, scaleInts) } ?: 0.0
                speed = locValue.getOrNull(3)?.let { decodeUnsignedOrScaled(it, 100.0, scaleInts) } ?: 0.0
                bearing = locValue.getOrNull(4)?.let { decodeCoordOrScaled(it, 100.0, scaleInts) } ?: -1.0
                accuracy = locValue.getOrNull(5)?.let { decodeUnsigned16OrScaled(it, 100.0, scaleInts) } ?: 0.0
                val rawTs = (locValue.getOrNull(6) as? Number)?.toLong() ?: 0L
                if (rawTs > 0L) updatedTs = normalizeEpochSec(rawTs)
            }
            is Map<*, *> -> {
                val rawLat = findMapValue(locValue, "lat", "latitude", 0)
                val rawLon = findMapValue(locValue, "lon", "lng", "longitude", 1)
                val scaleInts = isIntegerScaledCoord(rawLat) || isIntegerScaledCoord(rawLon)
                lat = decodeCoordOrScaled(rawLat, 1_000_000.0, scaleInts)
                lon = decodeCoordOrScaled(rawLon, 1_000_000.0, scaleInts)
                alt = findMapValue(locValue, "alt", "altitude", 2)?.let { decodeCoordOrScaled(it, 100.0, scaleInts) } ?: 0.0
                speed = findMapValue(locValue, "speed", 3)?.let { decodeUnsignedOrScaled(it, 100.0, scaleInts) } ?: 0.0
                bearing = findMapValue(locValue, "bearing", 4)?.let { decodeCoordOrScaled(it, 100.0, scaleInts) } ?: -1.0
                accuracy = findMapValue(locValue, "acc", "accuracy", 5)?.let { decodeUnsigned16OrScaled(it, 100.0, scaleInts) } ?: 0.0
                val rawTs = (findMapValue(locValue, "ts", "timestamp", "updated", 6) as? Number)?.toLong() ?: 0L
                if (rawTs > 0L) updatedTs = normalizeEpochSec(rawTs)
            }
        }
        val effectiveTs = if (updatedTs > 0L) updatedTs else (System.currentTimeMillis() / 1000L)
        if (lat == null || lon == null || !isPlausibleCoordinate(lat, lon)) return null to effectiveTs
        return LocationTelemetry(
            latitude = lat,
            longitude = lon,
            altitudeM = alt,
            speedMps = speed,
            bearingDeg = bearing,
            accuracyM = accuracy,
            fixTimestampSec = effectiveTs,
            batteryPercent = battPct,
            batteryCharging = battCharging,
        ) to effectiveTs
    }

    internal fun findMapValue(map: Map<*, *>, vararg keys: Any): Any? {
        for (key in keys) {
            if (map.containsKey(key)) return map[key]
        }
        return null
    }

    private fun isIntegerScaledCoord(elem: Any?): Boolean =
        elem is Number && elem !is Double && elem !is Float && kotlin.math.abs(elem.toDouble()) > 180.0

    private fun normalizeEpochSec(raw: Long): Long =
        if (raw > 10_000_000_000L) raw / 1000L else raw

    private fun decodeCoordOrScaled(elem: Any?, scale: Double, scaleInts: Boolean = false): Double? = when (elem) {
        is ByteArray -> when (elem.size) {
            4 -> ByteBuffer.wrap(elem).order(ByteOrder.BIG_ENDIAN).int.toDouble() / scale
            8 -> ByteBuffer.wrap(elem).order(ByteOrder.BIG_ENDIAN).double
            else -> null
        }
        is Double, is Float -> (elem as Number).toDouble()
        is Number -> if (scaleInts || kotlin.math.abs(elem.toDouble()) > 180.0) elem.toDouble() / scale else elem.toDouble()
        else -> null
    }

    private fun decodeUnsignedOrScaled(elem: Any?, scale: Double, scaleInts: Boolean = false): Double? = when (elem) {
        is ByteArray -> when (elem.size) {
            4 -> (ByteBuffer.wrap(elem).order(ByteOrder.BIG_ENDIAN).int.toLong() and 0xFFFF_FFFFL).toDouble() / scale
            else -> null
        }
        is Double, is Float -> (elem as Number).toDouble()
        is Number -> if (scaleInts) elem.toDouble() / scale else elem.toDouble()
        else -> null
    }

    private fun decodeUnsigned16OrScaled(elem: Any?, scale: Double, scaleInts: Boolean = false): Double? = when (elem) {
        is ByteArray -> when (elem.size) {
            2 -> (ByteBuffer.wrap(elem).order(ByteOrder.BIG_ENDIAN).short.toInt() and 0xFFFF).toDouble() / scale
            4 -> (ByteBuffer.wrap(elem).order(ByteOrder.BIG_ENDIAN).int.toLong() and 0xFFFF_FFFFL).toDouble() / scale
            else -> null
        }
        is Double, is Float -> (elem as Number).toDouble()
        is Number -> if (scaleInts) elem.toDouble() / scale else elem.toDouble()
        else -> null
    }

    private fun packSignedI32(v: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(v).array()

    private fun packUnsignedI32(v: Long): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt((v and 0xFFFF_FFFFL).toInt()).array()

    private fun packUnsignedI16(v: Int): ByteArray =
        ByteBuffer.allocate(2).order(ByteOrder.BIG_ENDIAN).putShort((v and 0xFFFF).toShort()).array()
}
