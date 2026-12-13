package fr.sakemaer.relais.features.messaging.domain.usecase

import fr.sakemaer.relais.reticulum.lxmf.TelemetryFullStreamEntry
import fr.sakemaer.relais.reticulum.lxmf.TelemetrySnapshot
import java.util.Locale

/**
 * Pure Kotlin serializer and deduplicator for incoming `FIELD_TELEMETRY` / `FIELD_TELEMETRY_STREAM`
 * snapshots, supporting both GPS fixes and sensor-only (e.g. battery, CPU, radio) telemetry.
 */
internal object InboundTelemetrySerializer {

    fun dedupeAndSort(entries: List<TelemetryFullStreamEntry>): List<TelemetryFullStreamEntry> = entries
        .distinctBy { entry ->
            val s = entry.snapshot
            val loc = s.location
            "${s.fixTimestampSec}:${loc?.latitude}:${loc?.longitude}:${s.batteryPercent}:${s.batteryCharging}:${s.cpuLoadPct}:${s.temperatureC}:${s.information}"
        }
        .sortedBy { it.snapshot.fixTimestampSec }

    fun resolveFixTsMs(snap: TelemetrySnapshot, fallbackTsMs: Long): Long =
        (snap.fixTimestampSec * 1000L).takeIf { snap.fixTimestampSec > 1_000_000_000L } ?: fallbackTsMs

    fun buildMetaJson(snap: TelemetrySnapshot, isLive: Boolean): String {
        val parts = ArrayList<String>(16)
        snap.location?.let { loc ->
            parts.add(""""lat":${loc.latitude}""")
            parts.add(""""lon":${loc.longitude}""")
            parts.add(""""alt":${loc.altitudeM}""")
            parts.add(""""acc":${loc.accuracyM}""")
            if (loc.speedMps > 0.0) parts.add(""""spd":${fmt2(loc.speedMps)}""")
            if (loc.bearingDeg >= 0.0) parts.add(""""brg":${fmt2(loc.bearingDeg)}""")
        }
        parts.add(""""ts":${snap.fixTimestampSec}""")
        parts.add(""""live":$isLive""")
        snap.batteryPercent?.let { parts.add(""""batt":$it""") }
        snap.batteryCharging?.let { parts.add(""""chg":$it""") }
        snap.batteryTempC?.let { parts.add(""""btemp":${fmt2(it)}""") }
        snap.pressureHpa?.let { parts.add(""""pres":${fmt2(it)}""") }
        snap.temperatureC?.let { parts.add(""""temp":${fmt2(it)}""") }
        snap.humidityPct?.let { parts.add(""""hum":${fmt2(it)}""") }
        snap.lightLux?.let { parts.add(""""lux":${fmt2(it)}""") }
        snap.rssiDbm?.let { parts.add(""""rssi":${fmt2(it)}""") }
        snap.snrDb?.let { parts.add(""""snr":${fmt2(it)}""") }
        snap.linkQualityPct?.let { parts.add(""""lq":${fmt2(it)}""") }
        snap.cpuLoadPct?.let { parts.add(""""cpu":${fmt2(it)}""") }
        snap.ramUsedPct?.let { parts.add(""""ram":${fmt2(it)}""") }
        snap.nvmUsedPct?.let { parts.add(""""nvm":${fmt2(it)}""") }
        snap.information?.takeIf { it.isNotBlank() }?.let { parts.add(""""info":"${escapeJson(it)}"""") }
        if (snap.customFields.isNotEmpty()) {
            val entriesJson = snap.customFields.entries.joinToString(",") { (k, v) ->
                """"${escapeJson(k)}":"${escapeJson(v)}""""
            }
            parts.add(""""custom":{$entriesJson}""")
        }
        return "{${parts.joinToString(",")}}"
    }

    fun escapeJson(raw: String): String = raw
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\r", "\\r")
        .replace("\n", "\\n")
        .replace("\t", "\\t")

    private fun fmt2(v: Double): String = String.format(Locale.US, "%.2f", v)
}
