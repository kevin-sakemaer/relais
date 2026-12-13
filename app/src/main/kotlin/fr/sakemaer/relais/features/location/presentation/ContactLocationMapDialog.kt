package fr.sakemaer.relais.features.location.presentation

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.location.domain.model.ContactLocationPoint
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryDisplayState
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryOverview
import fr.sakemaer.relais.shared.ui.components.SharedFilterChip
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactLocationMapDialog(
    contactName: String,
    overview: ContactTelemetryOverview,
    isLoading: Boolean = false,
    onRefreshLocation: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val displayState = overview.resolveDisplayState(isTelemetryLoaded = !isLoading)
    val track = overview.track
    val points = track.pointsChronological
    val context = LocalContext.current
    var selectedIndex by remember { mutableIntStateOf(points.lastIndex.coerceAtLeast(0)) }
    var followLatest by remember { mutableStateOf(true) }
    var showSensorsSheet by remember { mutableStateOf(false) }

    LaunchedEffect(points.size, points.lastOrNull()?.timestampMs) {
        if (points.isNotEmpty()) {
            selectedIndex = if (followLatest) points.lastIndex else selectedIndex.coerceIn(0, points.lastIndex)
        }
    }

    val safeIndex = if (points.isNotEmpty()) selectedIndex.coerceIn(0, points.lastIndex) else -1
    val selected = if (safeIndex >= 0) points[safeIndex] else null
    val dateTimeFmt = remember { SimpleDateFormat("d MMM, HH:mm:ss", Locale.getDefault()) }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    val nowMs = System.currentTimeMillis()
    val isLiveNow = overview.isActivelyLiveAt(nowMs)
    val latestTsMs = points.lastOrNull()?.timestampMs ?: overview.latestReading?.timestampMs
    val subtitle = when {
        points.isNotEmpty() -> {
            val latestTimeStr = timeFmt.format(Date(points.last().timestampMs))
            val countSubtitle = if (points.size == 1) {
                stringResource(R.string.location_history_single)
            } else {
                stringResource(R.string.location_history_24h_count, points.size)
            }
            val statusPrefix = if (isLiveNow) {
                stringResource(R.string.location_live_updated, latestTimeStr)
            } else {
                stringResource(R.string.location_last_updated, latestTimeStr)
            }
            "$statusPrefix · $countSubtitle"
        }
        latestTsMs != null -> stringResource(R.string.telemetry_updated_at, dateTimeFmt.format(Date(latestTsMs)))
        else -> null
    }
    val battPct = selected?.batteryPercent ?: overview.effectiveBatteryPercent
    val battCharging = if (selected?.batteryPercent != null) selected.batteryCharging else overview.effectiveBatteryCharging

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = contactName,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                battPct?.let { pct ->
                                    val isCharging = battCharging == true
                                    val battColor = when {
                                        !isCharging && pct <= 15 -> MaterialTheme.colorScheme.error
                                        isCharging || pct >= 50 -> Color(0xFF22A06B)
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                    val battIcon = when {
                                        isCharging -> Icons.Default.BatteryChargingFull
                                        pct <= 15 -> Icons.Default.BatteryAlert
                                        else -> Icons.Default.BatteryStd
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Icon(battIcon, contentDescription = null, tint = battColor, modifier = Modifier.size(16.dp))
                                        Text(
                                            text = "$pct%",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = battColor,
                                        )
                                    }
                                }
                            }
                            if (subtitle != null) {
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isLiveNow) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_close))
                        }
                    },
                    actions = {
                        if (onRefreshLocation != null) {
                            IconButton(onClick = onRefreshLocation) {
                                Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.telemetry_refresh))
                            }
                        }
                        if (overview.hasLocation && overview.hasExtraMapTelemetry) {
                            IconButton(onClick = { showSensorsSheet = true }) {
                                Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.telemetry_more_details))
                            }
                        }
                    },
                )
            },
            bottomBar = {
                if (selected != null) {
                    MapTrackBottomBar(
                        contactName = contactName,
                        points = points,
                        safeIndex = safeIndex,
                        selected = selected,
                        hasHistory = track.hasHistory,
                        dateTimeFmt = dateTimeFmt,
                        timeFmt = timeFmt,
                        onOpenExternal = {
                            val encoded = Uri.encode(contactName)
                            val uri = Uri.parse("geo:${selected.latitude},${selected.longitude}?q=${selected.latitude},${selected.longitude}($encoded)")
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                        },
                        onSelectPoint = { idx ->
                            selectedIndex = idx
                            followLatest = (idx == points.lastIndex)
                        },
                    )
                }
            },
        ) { innerPadding ->
            when {
                displayState == ContactTelemetryDisplayState.MAP && safeIndex >= 0 -> MapLibreTrackView(
                    points = points,
                    selectedIndex = safeIndex,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                )
                displayState == ContactTelemetryDisplayState.SENSORS -> Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .verticalScroll(rememberScrollState()),
                ) {
                    ContactTelemetrySensorsContent(
                        reading = overview.latestReading,
                        selectedPoint = null,
                    )
                }
                displayState == ContactTelemetryDisplayState.LOADING -> ContactTelemetryLoadingView(
                    modifier = Modifier.padding(innerPadding),
                )
                else -> ContactTelemetryEmptyView(
                    contactName = contactName,
                    onRequestTelemetry = onRefreshLocation,
                    modifier = Modifier.padding(innerPadding),
                )
            }
        }
    }

    if (showSensorsSheet && overview.hasLocation && overview.hasExtraMapTelemetry) {
        ModalBottomSheet(
            onDismissRequest = { showSensorsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 24.dp),
            ) {
                Text(
                    text = stringResource(R.string.telemetry_more_details),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
                ContactTelemetrySensorsContent(
                    reading = overview.latestReading,
                    selectedPoint = selected,
                )
            }
        }
    }
}

@Composable
private fun MapTrackBottomBar(
    contactName: String,
    points: List<ContactLocationPoint>,
    safeIndex: Int,
    selected: ContactLocationPoint,
    hasHistory: Boolean,
    dateTimeFmt: SimpleDateFormat,
    timeFmt: SimpleDateFormat,
    onOpenExternal: () -> Unit,
    onSelectPoint: (Int) -> Unit,
) {
    Surface(tonalElevation = 3.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = dateTimeFmt.format(Date(selected.timestampMs)),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val accSuffix = if (selected.accuracyM > 0.0) " · ±${selected.accuracyM.toInt()} m" else ""
                    Text(
                        text = "%.6f, %.6f%s".format(selected.latitude, selected.longitude, accSuffix),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Button(onClick = onOpenExternal) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
                    Text("  ${stringResource(R.string.location_open_external)}")
                }
            }

            if (hasHistory) {
                val reversedIndices = remember(points.size) { (points.lastIndex downTo 0).toList() }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(reversedIndices, key = { idx -> "${idx}_${points[idx].timestampMs}" }) { idx ->
                        val pt = points[idx]
                        val label = if (idx == points.lastIndex) {
                            "${stringResource(R.string.location_history_latest)} (${timeFmt.format(Date(pt.timestampMs))})"
                        } else {
                            timeFmt.format(Date(pt.timestampMs))
                        }
                        SharedFilterChip(
                            selected = idx == safeIndex,
                            onClick = { onSelectPoint(idx) },
                            label = { Text(label) },
                        )
                    }
                }
            }
        }
    }
}
