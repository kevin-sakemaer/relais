package fr.sakemaer.relais.features.location.domain.model

data class ContactTelemetryExtras(
    val batteryPercent: Int? = null,
    val batteryCharging: Boolean? = null,
    val batteryTempC: Double? = null,
    val speedMps: Double? = null,
    val bearingDeg: Double? = null,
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
    val hasNonMapTelemetry: Boolean
        get() = batteryTempC != null ||
            speedMps != null ||
            bearingDeg != null ||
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

    val hasStandaloneSensor: Boolean
        get() = batteryPercent != null ||
            batteryTempC != null ||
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

    val hasAnySensor: Boolean
        get() = batteryPercent != null || hasNonMapTelemetry
}

enum class ContactTelemetryDisplayState {
    LOADING,
    MAP,
    SENSORS,
    EMPTY,
}

data class ContactTelemetryReading(
    val timestampMs: Long,
    val isLive: Boolean,
    val extras: ContactTelemetryExtras,
)

data class ContactTelemetryOverview(
    val track: ContactLocationTrack = ContactLocationTrack(emptyList()),
    val latestReading: ContactTelemetryReading? = null,
) {
    val hasLocation: Boolean get() = !track.isEmpty
    val hasDisplayableReading: Boolean get() = latestReading?.extras?.hasStandaloneSensor == true
    val hasAnyTelemetry: Boolean get() = hasLocation || hasDisplayableReading

    fun resolveDisplayState(isTelemetryLoaded: Boolean): ContactTelemetryDisplayState = when {
        hasLocation -> ContactTelemetryDisplayState.MAP
        hasDisplayableReading -> ContactTelemetryDisplayState.SENSORS
        !isTelemetryLoaded -> ContactTelemetryDisplayState.LOADING
        else -> ContactTelemetryDisplayState.EMPTY
    }

    fun activeWithinWindowAt(
        nowMs: Long,
        windowMs: Long = ContactLocationTrack.LAST_24_HOURS_MS,
    ): ContactTelemetryOverview {
        val cutoff = nowMs - windowMs
        val validPoints = track.pointsChronological.filter { it.timestampMs >= cutoff }
        val validReading = latestReading?.takeIf { it.timestampMs >= cutoff }
        return if (validPoints.size == track.pointsChronological.size && validReading == latestReading) {
            this
        } else {
            ContactTelemetryOverview(track = ContactLocationTrack(validPoints), latestReading = validReading)
        }
    }

    val effectiveBatteryPercent: Int?
        get() {
            val locPt = track.latest
            val r = latestReading
            return when {
                r?.extras?.batteryPercent != null && (locPt == null || r.timestampMs >= locPt.timestampMs) ->
                    r.extras.batteryPercent
                locPt?.batteryPercent != null -> locPt.batteryPercent
                else -> r?.extras?.batteryPercent
            }
        }

    val effectiveBatteryCharging: Boolean?
        get() {
            val locPt = track.latest
            val r = latestReading
            return when {
                r?.extras?.batteryPercent != null && (locPt == null || r.timestampMs >= locPt.timestampMs) ->
                    r.extras.batteryCharging
                locPt?.batteryPercent != null -> locPt.batteryCharging
                else -> r?.extras?.batteryCharging
            }
        }

    val hasExtraMapTelemetry: Boolean
        get() = hasLocation && (latestReading?.extras?.hasNonMapTelemetry == true)

    fun isActivelyLiveAt(nowMs: Long, liveWindowMs: Long = ContactLocationTrack.ACTIVE_LIVE_WINDOW_MS): Boolean =
        track.isActivelyLiveAt(nowMs, liveWindowMs) ||
            (latestReading?.let { it.isLive && (nowMs - it.timestampMs) in 0L..liveWindowMs } == true)
}

object ContactTelemetryParser {

    private val TS_REGEX = Regex(""""ts"\s*:\s*(\d+)""")
    private val LIVE_REGEX = Regex(""""live"\s*:\s*(true|false)""", RegexOption.IGNORE_CASE)
    private val BATT_REGEX = Regex(""""batt"\s*:\s*(\d+)""")
    private val CHG_REGEX = Regex(""""chg"\s*:\s*(true|false)""", RegexOption.IGNORE_CASE)
    private val CUSTOM_OBJ_REGEX = Regex(""""custom"\s*:\s*\{([^}]*)\}""")
    private val STRING_PAIR_REGEX = Regex(""""((?:\\.|[^"\\])*)"\s*:\s*"((?:\\.|[^"\\])*)"""")

    private fun numRegex(key: String): Regex =
        Regex(""""$key"\s*:\s*(-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?)""")

    private val DOUBLE_REGEXES = mapOf(
        "btemp" to numRegex("btemp"),
        "spd" to numRegex("spd"),
        "brg" to numRegex("brg"),
        "pres" to numRegex("pres"),
        "temp" to numRegex("temp"),
        "hum" to numRegex("hum"),
        "lux" to numRegex("lux"),
        "rssi" to numRegex("rssi"),
        "snr" to numRegex("snr"),
        "lq" to numRegex("lq"),
        "cpu" to numRegex("cpu"),
        "ram" to numRegex("ram"),
        "nvm" to numRegex("nvm"),
    )

    fun parseReading(
        metadataJson: String,
        fallbackTimestampMs: Long,
        nowMs: Long,
    ): ContactTelemetryReading? {
        val extras = ContactTelemetryExtras(
            batteryPercent = BATT_REGEX.find(metadataJson)?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it in 0..100 },
            batteryCharging = CHG_REGEX.find(metadataJson)?.groupValues?.getOrNull(1)?.equals("true", ignoreCase = true),
            batteryTempC = extractDouble(metadataJson, "btemp"),
            speedMps = extractDouble(metadataJson, "spd"),
            bearingDeg = extractDouble(metadataJson, "brg"),
            pressureHpa = extractDouble(metadataJson, "pres"),
            temperatureC = extractDouble(metadataJson, "temp"),
            humidityPct = extractDouble(metadataJson, "hum"),
            lightLux = extractDouble(metadataJson, "lux"),
            rssiDbm = extractDouble(metadataJson, "rssi"),
            snrDb = extractDouble(metadataJson, "snr"),
            linkQualityPct = extractDouble(metadataJson, "lq"),
            cpuLoadPct = extractDouble(metadataJson, "cpu"),
            ramUsedPct = extractDouble(metadataJson, "ram"),
            nvmUsedPct = extractDouble(metadataJson, "nvm"),
            information = extractString(metadataJson, "info"),
            customFields = extractCustom(metadataJson),
        )
        if (!extras.hasAnySensor) return null
        val tsSec = TS_REGEX.find(metadataJson)?.groupValues?.getOrNull(1)?.toLongOrNull()
        val parsedTsMs = if (tsSec != null && tsSec in 1_000_000_000L..10_000_000_000L) tsSec * 1000L else fallbackTimestampMs
        val effectiveTsMs = if (parsedTsMs > nowMs + 300_000L) fallbackTimestampMs else parsedTsMs
        val isLive = LIVE_REGEX.find(metadataJson)?.groupValues?.getOrNull(1)?.equals("true", ignoreCase = true) == true
        return ContactTelemetryReading(timestampMs = effectiveTsMs, isLive = isLive, extras = extras)
    }

    fun buildOverview(
        last24hSamples: List<Pair<String, Long>>,
        latestFallback: Pair<String, Long>?,
        nowMs: Long = System.currentTimeMillis(),
    ): ContactTelemetryOverview {
        val track = ContactLocationTrackBuilder.buildTrackWithFallback(last24hSamples, latestFallback, nowMs)
        val cutoff = nowMs - ContactLocationTrack.LAST_24_HOURS_MS
        val recent = last24hSamples.mapNotNull { (json, ts) ->
            parseReading(json, ts, nowMs)?.takeIf { it.timestampMs >= cutoff }
        }.sortedBy { it.timestampMs }

        val mergedReading = if (recent.isNotEmpty()) {
            recent.reduce(::mergeReadings)
        } else {
            latestFallback?.let { (json, ts) -> parseReading(json, ts, nowMs) }
                ?.takeIf { it.timestampMs >= cutoff }
        }
        return ContactTelemetryOverview(track = track, latestReading = mergedReading)
    }

    private fun mergeReadings(older: ContactTelemetryReading, newer: ContactTelemetryReading): ContactTelemetryReading {
        val o = older.extras
        val n = newer.extras
        val batt = n.batteryPercent ?: o.batteryPercent
        val chg = if (n.batteryPercent != null) n.batteryCharging else o.batteryCharging
        val mergedCustom = if (o.customFields.isEmpty() && n.customFields.isEmpty()) {
            emptyMap()
        } else {
            LinkedHashMap(o.customFields).apply { putAll(n.customFields) }
        }
        return ContactTelemetryReading(
            timestampMs = maxOf(older.timestampMs, newer.timestampMs),
            isLive = newer.isLive,
            extras = ContactTelemetryExtras(
                batteryPercent = batt,
                batteryCharging = chg,
                batteryTempC = n.batteryTempC ?: o.batteryTempC,
                speedMps = n.speedMps ?: o.speedMps,
                bearingDeg = n.bearingDeg ?: o.bearingDeg,
                pressureHpa = n.pressureHpa ?: o.pressureHpa,
                temperatureC = n.temperatureC ?: o.temperatureC,
                humidityPct = n.humidityPct ?: o.humidityPct,
                lightLux = n.lightLux ?: o.lightLux,
                rssiDbm = n.rssiDbm ?: o.rssiDbm,
                snrDb = n.snrDb ?: o.snrDb,
                linkQualityPct = n.linkQualityPct ?: o.linkQualityPct,
                cpuLoadPct = n.cpuLoadPct ?: o.cpuLoadPct,
                ramUsedPct = n.ramUsedPct ?: o.ramUsedPct,
                nvmUsedPct = n.nvmUsedPct ?: o.nvmUsedPct,
                information = n.information ?: o.information,
                customFields = mergedCustom,
            ),
        )
    }

    private fun extractDouble(json: String, key: String): Double? =
        DOUBLE_REGEXES[key]?.find(json)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.takeIf { it.isFinite() }

    private fun extractString(json: String, key: String): String? {
        val r = Regex(""""$key"\s*:\s*"((?:\\.|[^"\\])*)"""")
        return r.find(json)?.groupValues?.getOrNull(1)?.let(::unescapeJson)?.takeIf { it.isNotBlank() }
    }

    private fun extractCustom(json: String): Map<String, String> {
        val body = CUSTOM_OBJ_REGEX.find(json)?.groupValues?.getOrNull(1) ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (match in STRING_PAIR_REGEX.findAll(body)) {
            val k = unescapeJson(match.groupValues[1])
            val v = unescapeJson(match.groupValues[2])
            if (k.isNotBlank() && v.isNotBlank()) out[k] = v
        }
        return out
    }

    private fun unescapeJson(raw: String): String = buildString(raw.length) {
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '\\' && i + 1 < raw.length) {
                i++
                when (raw[i]) {
                    '\\' -> append('\\')
                    '"' -> append('"')
                    'n' -> append('\n')
                    'r' -> append('\r')
                    't' -> append('\t')
                    else -> append(raw[i])
                }
            } else {
                append(c)
            }
            i++
        }
    }
}
