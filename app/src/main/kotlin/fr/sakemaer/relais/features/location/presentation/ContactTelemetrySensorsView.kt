package fr.sakemaer.relais.features.location.presentation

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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.location.domain.model.ContactLocationPoint
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryReading
import java.util.Locale

@Composable
fun ContactTelemetrySensorsContent(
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
                extras.batteryPercent?.let { add(stringResource(R.string.telemetry_battery_level) to "$it %") }
                extras.batteryCharging?.let { chg ->
                    add(
                        stringResource(R.string.telemetry_battery_status) to stringResource(
                            if (chg) R.string.telemetry_battery_charging else R.string.telemetry_battery_discharging,
                        ),
                    )
                }
                extras.batteryTempC?.let { add(stringResource(R.string.telemetry_battery_temp) to fmt(it, "°C")) }
            }
            TelemetrySectionCard(stringResource(R.string.telemetry_section_battery), Icons.Default.BatteryStd, rows)
        }

        if (selectedPoint != null) {
            val rows = buildList {
                if (selectedPoint.altitudeM != 0.0) add(stringResource(R.string.telemetry_altitude) to "${selectedPoint.altitudeM.toInt()} m")
                extras?.speedMps?.takeIf { it > 0.0 }?.let { add(stringResource(R.string.telemetry_speed) to fmt(it * 3.6, "km/h")) }
                extras?.bearingDeg?.takeIf { it >= 0.0 }?.let { add(stringResource(R.string.telemetry_bearing) to "${it.toInt()}°") }
                if (selectedPoint.accuracyM > 0.0) add(stringResource(R.string.telemetry_accuracy) to "±${selectedPoint.accuracyM.toInt()} m")
            }
            if (rows.isNotEmpty()) {
                TelemetrySectionCard(stringResource(R.string.telemetry_section_location), Icons.Default.MyLocation, rows)
            }
        }

        if (extras != null && (extras.rssiDbm != null || extras.snrDb != null || extras.linkQualityPct != null)) {
            val rows = buildList {
                extras.rssiDbm?.let { add(stringResource(R.string.telemetry_rssi) to fmt(it, "dBm")) }
                extras.snrDb?.let { add(stringResource(R.string.telemetry_snr) to fmt(it, "dB")) }
                extras.linkQualityPct?.let { add(stringResource(R.string.telemetry_link_quality) to fmt(it, "%")) }
            }
            TelemetrySectionCard(stringResource(R.string.telemetry_section_radio), Icons.Default.Wifi, rows)
        }

        if (extras != null && (extras.temperatureC != null || extras.humidityPct != null || extras.pressureHpa != null || extras.lightLux != null)) {
            val rows = buildList {
                extras.temperatureC?.let { add(stringResource(R.string.telemetry_temperature) to fmt(it, "°C")) }
                extras.humidityPct?.let { add(stringResource(R.string.telemetry_humidity) to fmt(it, "%")) }
                extras.pressureHpa?.let { add(stringResource(R.string.telemetry_pressure) to fmt(it, "hPa")) }
                extras.lightLux?.let { add(stringResource(R.string.telemetry_light) to fmt(it, "lx")) }
            }
            TelemetrySectionCard(stringResource(R.string.telemetry_section_environment), Icons.Default.Thermostat, rows)
        }

        if (extras != null && (extras.cpuLoadPct != null || extras.ramUsedPct != null || extras.nvmUsedPct != null)) {
            val rows = buildList {
                extras.cpuLoadPct?.let { add(stringResource(R.string.telemetry_cpu) to fmt(it, "%")) }
                extras.ramUsedPct?.let { add(stringResource(R.string.telemetry_ram) to fmt(it, "%")) }
                extras.nvmUsedPct?.let { add(stringResource(R.string.telemetry_storage) to fmt(it, "%")) }
            }
            TelemetrySectionCard(stringResource(R.string.telemetry_section_system), Icons.Default.Computer, rows)
        }

        extras?.information?.takeIf { it.isNotBlank() }?.let { info ->
            TelemetrySectionCard(stringResource(R.string.telemetry_section_info), Icons.Default.Info, listOf("" to info))
        }

        if (extras != null && extras.customFields.isNotEmpty()) {
            TelemetrySectionCard(
                stringResource(R.string.telemetry_section_custom),
                Icons.Default.Tune,
                extras.customFields.entries.map { it.key to it.value },
            )
        }
    }
}

@Composable
fun ContactTelemetryEmptyView(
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
                text = stringResource(R.string.telemetry_empty_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(R.string.telemetry_empty_body, contactName),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (onRequestTelemetry != null) {
                Button(onClick = onRequestTelemetry) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Text("  ${stringResource(R.string.telemetry_request_action)}")
                }
            }
        }
    }
}

@Composable
fun ContactTelemetryLoadingView(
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
                text = stringResource(R.string.telemetry_loading),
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

private fun fmt(value: Double, unit: String): String =
    "${String.format(Locale.US, "%.1f", value)} $unit"
