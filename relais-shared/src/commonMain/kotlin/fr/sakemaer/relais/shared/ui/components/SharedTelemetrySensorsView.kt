package fr.sakemaer.relais.shared.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.features.location.domain.model.ContactLocationPoint
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryReading
import fr.sakemaer.relais.shared.ui.theme.tr
import java.util.Locale

@Composable
fun SharedTelemetrySensorsContent(
    reading: ContactTelemetryReading?,
    selectedPoint: ContactLocationPoint?,
    modifier: Modifier = Modifier,
) {
    val extras = reading?.extras
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (extras != null && (extras.batteryPercent != null || extras.batteryTempC != null)) {
            val rows = buildList {
                extras.batteryPercent?.let { add(tr("telemetry_battery_level") to "$it %") }
                extras.batteryCharging?.let { chg ->
                    add(tr("telemetry_battery_status") to tr(if (chg) "telemetry_battery_charging" else "telemetry_battery_discharging"))
                }
                extras.batteryTempC?.let { add(tr("telemetry_battery_temp") to fmtSensor(it, "°C")) }
            }
            TelemetrySectionCard(tr("telemetry_section_battery"), Icons.Default.BatteryStd, rows)
        }

        if (selectedPoint != null) {
            val rows = buildList {
                if (selectedPoint.altitudeM != 0.0) add(tr("telemetry_altitude") to "${selectedPoint.altitudeM.toInt()} m")
                extras?.speedMps?.takeIf { it > 0.0 }?.let { add(tr("telemetry_speed") to fmtSensor(it * 3.6, "km/h")) }
                extras?.bearingDeg?.takeIf { it >= 0.0 }?.let { add(tr("telemetry_bearing") to "${it.toInt()}°") }
                if (selectedPoint.accuracyM > 0.0) add(tr("telemetry_accuracy") to "±${selectedPoint.accuracyM.toInt()} m")
            }
            if (rows.isNotEmpty()) {
                TelemetrySectionCard(tr("telemetry_section_location"), Icons.Default.MyLocation, rows)
            }
        }

        if (extras != null && (extras.rssiDbm != null || extras.snrDb != null || extras.linkQualityPct != null)) {
            val rows = buildList {
                extras.rssiDbm?.let { add(tr("telemetry_rssi") to fmtSensor(it, "dBm")) }
                extras.snrDb?.let { add(tr("telemetry_snr") to fmtSensor(it, "dB")) }
                extras.linkQualityPct?.let { add(tr("telemetry_link_quality") to fmtSensor(it, "%")) }
            }
            TelemetrySectionCard(tr("telemetry_section_radio"), Icons.Default.Wifi, rows)
        }

        if (extras != null && (extras.temperatureC != null || extras.humidityPct != null || extras.pressureHpa != null || extras.lightLux != null)) {
            val rows = buildList {
                extras.temperatureC?.let { add(tr("telemetry_temperature") to fmtSensor(it, "°C")) }
                extras.humidityPct?.let { add(tr("telemetry_humidity") to fmtSensor(it, "%")) }
                extras.pressureHpa?.let { add(tr("telemetry_pressure") to fmtSensor(it, "hPa")) }
                extras.lightLux?.let { add(tr("telemetry_light") to fmtSensor(it, "lx")) }
            }
            TelemetrySectionCard(tr("telemetry_section_environment"), Icons.Default.Thermostat, rows)
        }

        if (extras != null && (extras.cpuLoadPct != null || extras.ramUsedPct != null || extras.nvmUsedPct != null)) {
            val rows = buildList {
                extras.cpuLoadPct?.let { add(tr("telemetry_cpu") to fmtSensor(it, "%")) }
                extras.ramUsedPct?.let { add(tr("telemetry_ram") to fmtSensor(it, "%")) }
                extras.nvmUsedPct?.let { add(tr("telemetry_storage") to fmtSensor(it, "%")) }
            }
            TelemetrySectionCard(tr("telemetry_section_system"), Icons.Default.Computer, rows)
        }

        extras?.information?.takeIf { it.isNotBlank() }?.let { info ->
            TelemetrySectionCard(tr("telemetry_section_info"), Icons.Default.Info, listOf("" to info))
        }

        if (extras != null && extras.customFields.isNotEmpty()) {
            TelemetrySectionCard(
                tr("telemetry_section_custom"),
                Icons.Default.Tune,
                extras.customFields.entries.map { it.key to it.value },
            )
        }
    }
}

@Composable
fun SharedTelemetryEmptyView(
    contactName: String,
    onRequestTelemetry: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Sensors,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(48.dp),
            )
            Text(
                text = tr("telemetry_empty_title"),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = tr("telemetry_empty_body", contactName),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (onRequestTelemetry != null) {
                Button(onClick = onRequestTelemetry, modifier = Modifier.handCursor()) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Text("  ${tr("telemetry_request_action")}")
                }
            }
        }
    }
}

@Composable
fun SharedTelemetryLoadingView(
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator()
            Text(
                text = tr("telemetry_loading"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun TelemetrySectionCard(
    title: String,
    icon: ImageVector,
    rows: List<Pair<String, String>>,
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            for ((label, value) in rows) {
                if (label.isBlank()) {
                    Text(value, style = MaterialTheme.typography.bodyMedium)
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

private fun fmtSensor(value: Double, unit: String): String =
    "${String.format(Locale.US, "%.1f", value)} $unit"
