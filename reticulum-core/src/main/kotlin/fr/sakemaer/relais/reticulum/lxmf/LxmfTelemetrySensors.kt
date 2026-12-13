package fr.sakemaer.relais.reticulum.lxmf

import kotlin.math.roundToInt

/**
 * Sideband / LXMF Telemeter standard sensor IDs (`SID_*`) and rich telemetry snapshot models
 * supporting both GPS-less device telemetry (battery, CPU, RAM, NVM, radio link, environment)
 * and location fixes.
 */
data class TelemetrySnapshot(
    val location: LxmfTelemetryCodec.LocationTelemetry?,
    val fixTimestampSec: Long,
    val batteryPercent: Int? = null,
    val batteryCharging: Boolean? = null,
    val batteryTempC: Double? = null,
    val pressureHpa: Double? = null,
    val temperatureC: Double? = null,
    val humidityPct: Double? = null,
    val lightLux: Double? = null,
    val rssiDbm: Double? = null,
    val snrDb: Double? = null,
    val linkQualityPct: Double? = null,
    val cpuLoadPct: Double? = null,
    val ramUsedPct: Double? = null,
    val nvmUsedPct: Double? = null,
    val information: String? = null,
    val customFields: Map<String, String> = emptyMap(),
) {
    val hasLocation: Boolean get() = location != null

    val hasExtraNonMapSensors: Boolean
        get() = batteryTempC != null ||
            pressureHpa != null ||
            temperatureC != null ||
            humidityPct != null ||
            lightLux != null ||
            rssiDbm != null ||
            snrDb != null ||
            linkQualityPct != null ||
            cpuLoadPct != null ||
            ramUsedPct != null ||
            nvmUsedPct != null ||
            !information.isNullOrBlank() ||
            customFields.isNotEmpty()

    val hasNonLocationSensors: Boolean
        get() = batteryPercent != null || hasExtraNonMapSensors
}

data class TelemetryFullStreamEntry(
    val peerHash: ByteArray?,
    val receivedAtSec: Long,
    val snapshot: TelemetrySnapshot,
)

internal data class DecodedExtraSensors(
    val batteryTempC: Double? = null,
    val pressureHpa: Double? = null,
    val temperatureC: Double? = null,
    val humidityPct: Double? = null,
    val lightLux: Double? = null,
    val rssiDbm: Double? = null,
    val snrDb: Double? = null,
    val linkQualityPct: Double? = null,
    val cpuLoadPct: Double? = null,
    val ramUsedPct: Double? = null,
    val nvmUsedPct: Double? = null,
    val information: String? = null,
    val customFields: Map<String, String> = emptyMap(),
)

internal object LxmfTelemetrySensors {
    const val SID_PRESSURE = 0x03
    const val SID_PHYSICAL_LINK = 0x05
    const val SID_TEMPERATURE = 0x07
    const val SID_HUMIDITY = 0x08
    const val SID_AMBIENT_LIGHT = 0x0A
    const val SID_INFORMATION = 0x0E
    const val SID_PROCESSOR = 0x12
    const val SID_RAM = 0x13
    const val SID_NVM = 0x14
    const val SID_CUSTOM = 0xFF

    private const val MAX_INFO_CHARS = 240
    private const val MAX_CUSTOM_ENTRIES = 16
    private const val MAX_CUSTOM_KEY_CHARS = 32
    private const val MAX_CUSTOM_VAL_CHARS = 80

    fun encodeExtraSensors(snap: TelemetrySnapshot, target: MutableMap<Int, Any?>) {
        snap.pressureHpa?.takeIf { it.isFinite() }?.let { target[SID_PRESSURE] = it }
        if (snap.rssiDbm != null || snap.snrDb != null || snap.linkQualityPct != null) {
            target[SID_PHYSICAL_LINK] = listOf(snap.rssiDbm, snap.snrDb, snap.linkQualityPct)
        }
        snap.temperatureC?.takeIf { it.isFinite() }?.let { target[SID_TEMPERATURE] = it }
        snap.humidityPct?.takeIf { it.isFinite() }?.let { target[SID_HUMIDITY] = it }
        snap.lightLux?.takeIf { it.isFinite() }?.let { target[SID_AMBIENT_LIGHT] = it }
        snap.information?.trim()?.take(MAX_INFO_CHARS)?.takeIf { it.isNotEmpty() }?.let {
            target[SID_INFORMATION] = it
        }
        snap.cpuLoadPct?.takeIf { it.isFinite() }?.let { target[SID_PROCESSOR] = listOf(it) }
        snap.ramUsedPct?.takeIf { it.isFinite() }?.let { target[SID_RAM] = it }
        snap.nvmUsedPct?.takeIf { it.isFinite() }?.let { target[SID_NVM] = it }
        if (snap.customFields.isNotEmpty()) {
            val out = LinkedHashMap<String, String>()
            for ((k, v) in snap.customFields) {
                if (out.size >= MAX_CUSTOM_ENTRIES) break
                val ck = k.trim().take(MAX_CUSTOM_KEY_CHARS)
                val cv = v.trim().take(MAX_CUSTOM_VAL_CHARS)
                if (ck.isNotEmpty() && cv.isNotEmpty()) out[ck] = cv
            }
            if (out.isNotEmpty()) target[SID_CUSTOM] = out
        }
    }

    fun decodeBattery(raw: Any?): Triple<Int?, Boolean?, Double?> = when (raw) {
        is List<*> -> if (raw.isEmpty()) {
            Triple(null, null, null)
        } else {
            val pct = (raw[0] as? Number)?.toDouble()?.takeIf { it.isFinite() }?.roundToInt()?.coerceIn(0, 100)
            val chg = raw.getOrNull(1) as? Boolean
            val temp = (raw.getOrNull(2) as? Number)?.toDouble()?.takeIf { it.isFinite() }
            Triple(pct, chg, temp)
        }
        is Map<*, *> -> {
            val rawPct = LxmfTelemetryCodec.findMapValue(raw, "charge_percent", "percent")
            val pct = (rawPct as? Number)?.toDouble()?.takeIf { it.isFinite() }?.roundToInt()?.coerceIn(0, 100)
            val chg = raw["charging"] as? Boolean
            val temp = (raw["temperature"] as? Number)?.toDouble()?.takeIf { it.isFinite() }
            Triple(pct, chg, temp)
        }
        else -> Triple(null, null, null)
    }

    fun decodeExtraSensors(sensorMap: Map<*, *>, battTempC: Double?): DecodedExtraSensors {
        var rssi: Double? = null
        var snr: Double? = null
        var lq: Double? = null
        findSensorValue(sensorMap, SID_PHYSICAL_LINK)?.let { raw ->
            when (raw) {
                is List<*> -> {
                    rssi = finiteDouble(raw.getOrNull(0))
                    snr = finiteDouble(raw.getOrNull(1))
                    lq = finiteDouble(raw.getOrNull(2))
                }
                is Map<*, *> -> {
                    rssi = finiteDouble(raw["rssi"])
                    snr = finiteDouble(raw["snr"])
                    lq = finiteDouble(LxmfTelemetryCodec.findMapValue(raw, "q", "quality"))
                }
            }
        }
        return DecodedExtraSensors(
            batteryTempC = battTempC,
            pressureHpa = decodeScalar(findSensorValue(sensorMap, SID_PRESSURE), "pressure"),
            temperatureC = decodeScalar(findSensorValue(sensorMap, SID_TEMPERATURE), "temperature"),
            humidityPct = decodeScalar(findSensorValue(sensorMap, SID_HUMIDITY), "humidity"),
            lightLux = decodeScalar(findSensorValue(sensorMap, SID_AMBIENT_LIGHT), "illuminance", "lux"),
            rssiDbm = rssi,
            snrDb = snr,
            linkQualityPct = lq,
            cpuLoadPct = decodeCpu(findSensorValue(sensorMap, SID_PROCESSOR)),
            ramUsedPct = decodeUsagePct(findSensorValue(sensorMap, SID_RAM)),
            nvmUsedPct = decodeUsagePct(findSensorValue(sensorMap, SID_NVM)),
            information = decodeText(findSensorValue(sensorMap, SID_INFORMATION), MAX_INFO_CHARS),
            customFields = decodeCustomFields(findSensorValue(sensorMap, SID_CUSTOM)),
        )
    }

    private fun findSensorValue(sensorMap: Map<*, *>, sid: Int): Any? {
        for ((k, v) in sensorMap) {
            if ((k as? Number)?.toInt() == sid) return v
        }
        return null
    }

    private fun finiteDouble(raw: Any?): Double? =
        (raw as? Number)?.toDouble()?.takeIf { it.isFinite() }

    private fun decodeScalar(raw: Any?, vararg mapKeys: String): Double? = when (raw) {
        is Number -> raw.toDouble().takeIf { it.isFinite() }
        is Map<*, *> -> finiteDouble(LxmfTelemetryCodec.findMapValue(raw, *mapKeys))
        else -> null
    }

    private fun decodeCpu(raw: Any?): Double? = when (raw) {
        is Number -> raw.toDouble().takeIf { it.isFinite() }
        is List<*> -> finiteDouble(raw.getOrNull(0))
        is Map<*, *> -> finiteDouble(LxmfTelemetryCodec.findMapValue(raw, "load", "percent"))
        else -> null
    }

    private fun decodeUsagePct(raw: Any?): Double? = when (raw) {
        is Number -> raw.toDouble().takeIf { it.isFinite() }?.coerceIn(0.0, 100.0)
        is List<*> -> {
            val first = finiteDouble(raw.getOrNull(0))
            val second = finiteDouble(raw.getOrNull(1))
            if (first != null && second != null && second > 0.0 && second >= first) {
                ((first / second) * 100.0).coerceIn(0.0, 100.0)
            } else {
                first?.coerceIn(0.0, 100.0)
            }
        }
        is Map<*, *> -> {
            val pct = finiteDouble(LxmfTelemetryCodec.findMapValue(raw, "percent"))
            if (pct != null) {
                pct.coerceIn(0.0, 100.0)
            } else {
                val used = finiteDouble(raw["used"])
                val total = finiteDouble(raw["total"])
                if (used != null && total != null && total > 0.0) ((used / total) * 100.0).coerceIn(0.0, 100.0) else null
            }
        }
        else -> null
    }

    private fun decodeText(raw: Any?, maxLen: Int): String? = when (raw) {
        is String -> raw.trim().take(maxLen).takeIf { it.isNotEmpty() }
        is ByteArray -> runCatching { raw.toString(Charsets.UTF_8) }.getOrNull()?.trim()?.take(maxLen)?.takeIf { it.isNotEmpty() }
        else -> null
    }

    private fun decodeCustomFields(raw: Any?): Map<String, String> = when (raw) {
        is Map<*, *> -> {
            val out = LinkedHashMap<String, String>()
            for ((k, v) in raw) {
                if (out.size >= MAX_CUSTOM_ENTRIES) break
                val keyStr = decodeText(k, MAX_CUSTOM_KEY_CHARS) ?: k?.toString()?.trim()?.take(MAX_CUSTOM_KEY_CHARS)
                val valStr = decodeText(v, MAX_CUSTOM_VAL_CHARS) ?: v?.toString()?.trim()?.take(MAX_CUSTOM_VAL_CHARS)
                if (!keyStr.isNullOrBlank() && !valStr.isNullOrBlank()) out[keyStr] = valStr
            }
            out
        }
        else -> decodeText(raw, MAX_CUSTOM_VAL_CHARS)?.let { mapOf("value" to it) } ?: emptyMap()
    }
}
