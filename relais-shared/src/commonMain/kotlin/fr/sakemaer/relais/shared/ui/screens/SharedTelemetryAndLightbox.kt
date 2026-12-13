package fr.sakemaer.relais.shared.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryExtras
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedTelemetryOverview
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.theme.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.tan

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedTelemetryDialog(
    overview: SharedTelemetryOverview,
    tileLoader: suspend (zoom: Int, x: Int, y: Int) -> ImageBitmap?,
    onRefreshTelemetry: () -> Unit,
    onOpenExternalMap: (lat: Double, lon: Double) -> Unit,
    onDismiss: () -> Unit,
) {
    val domainOverview = overview.overview
    val trackPoints = domainOverview.track.pointsChronological
    val latestReading = domainOverview.latestReading
    var selectedIdx by remember(trackPoints.size) { mutableIntStateOf(trackPoints.lastIndex.coerceAtLeast(0)) }
    val selectedPoint = trackPoints.getOrNull(selectedIdx)
    var zoom by remember { mutableIntStateOf(14) }
    var showExtraSheet by remember { mutableStateOf(false) }
    val battPct = selectedPoint?.batteryPercent ?: domainOverview.effectiveBatteryPercent
    val battCharging = if (selectedPoint?.batteryPercent != null) selectedPoint.batteryCharging else domainOverview.effectiveBatteryCharging

    Dialog(onDismissRequest = onDismiss) {
        Scaffold(
            modifier = Modifier.fillMaxWidth().height(640.dp).clip(RoundedCornerShape(24.dp)),
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(overview.contactName)
                            if (battPct != null) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Icon(
                                        if (battCharging == true) Icons.Default.BatteryChargingFull else Icons.Default.BatteryStd,
                                        contentDescription = null,
                                        tint = Color(0xFF22A06B),
                                    )
                                    Text("$battPct%", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onDismiss, modifier = Modifier.handCursor()) { Icon(Icons.Default.Close, tr("action_close")) }
                    },
                    actions = {
                        IconButton(onClick = onRefreshTelemetry, modifier = Modifier.handCursor()) { Icon(Icons.Default.Refresh, tr("telemetry_refresh")) }
                        if (domainOverview.hasExtraMapTelemetry) {
                            IconButton(onClick = { showExtraSheet = !showExtraSheet }, modifier = Modifier.handCursor()) { Icon(Icons.Default.MoreVert, tr("telemetry_more_details")) }
                        }
                    },
                )
            },
        ) { pad ->
            Column(modifier = Modifier.fillMaxSize().padding(pad).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val lat = selectedPoint?.latitude ?: trackPoints.lastOrNull()?.latitude
                val lon = selectedPoint?.longitude ?: trackPoints.lastOrNull()?.longitude
                if (lat != null && lon != null && !showExtraSheet) {
                    Box(modifier = Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(16.dp))) {
                        OsmTileMapCanvas(
                            centerLat = lat,
                            centerLon = lon,
                            zoom = zoom,
                            track = trackPoints.map { it.latitude to it.longitude },
                            tileLoader = tileLoader,
                        )
                        Column(modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilledTonalIconButton(onClick = { if (zoom < 18) zoom++ }, modifier = Modifier.handCursor()) { Icon(Icons.Default.Add, "Zoom in") }
                            FilledTonalIconButton(onClick = { if (zoom > 3) zoom-- }, modifier = Modifier.handCursor()) { Icon(Icons.Default.Remove, "Zoom out") }
                            FilledTonalIconButton(onClick = { onOpenExternalMap(lat, lon) }, modifier = Modifier.handCursor()) { Icon(Icons.AutoMirrored.Filled.OpenInNew, "Open") }
                        }
                    }
                    Text("%.6f, %.6f".format(lat, lon), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    val sensorRows = buildTelemetrySensorRows(latestReading?.extras, selectedPoint?.altitudeM, selectedPoint?.accuracyM)
                    LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (sensorRows.isEmpty()) {
                            item { Text(tr("telemetry_empty_title"), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        } else {
                            items(sensorRows, key = { it.first }) { (k, v) ->
                                Card(Modifier.fillMaxWidth()) { ListItem(headlineContent = { Text(k) }, supportingContent = { Text(v) }) }
                            }
                        }
                    }
                }
                if (trackPoints.size > 1 && !showExtraSheet) {
                    Slider(
                        value = selectedIdx.toFloat(),
                        onValueChange = { selectedIdx = it.toInt().coerceIn(0, trackPoints.lastIndex) },
                        valueRange = 0f..trackPoints.lastIndex.toFloat(),
                    )
                }
            }
        }
    }
}

private fun buildTelemetrySensorRows(
    extras: ContactTelemetryExtras?,
    altitudeM: Double?,
    accuracyM: Double?,
): List<Pair<String, String>> {
    if (extras == null && altitudeM == null && accuracyM == null) return emptyList()
    val out = ArrayList<Pair<String, String>>()
    extras?.batteryPercent?.let { out += "Battery" to "$it%${if (extras.batteryCharging == true) " (charging)" else ""}" }
    extras?.batteryTempC?.let { out += "Battery temp" to "%.1f °C".format(it) }
    altitudeM?.takeIf { it != 0.0 }?.let { out += "Altitude" to "${it.toInt()} m" }
    accuracyM?.takeIf { it > 0.0 }?.let { out += "Accuracy" to "±${it.toInt()} m" }
    extras?.speedMps?.takeIf { it > 0.0 }?.let { out += "Speed" to "%.1f km/h".format(it * 3.6) }
    extras?.bearingDeg?.takeIf { it >= 0.0 }?.let { out += "Bearing" to "${it.toInt()}°" }
    extras?.rssiDbm?.let { out += "RSSI" to "%.1f dBm".format(it) }
    extras?.snrDb?.let { out += "SNR" to "%.1f dB".format(it) }
    extras?.linkQualityPct?.let { out += "Link quality" to "%.1f %%".format(it) }
    extras?.temperatureC?.let { out += "Temperature" to "%.1f °C".format(it) }
    extras?.humidityPct?.let { out += "Humidity" to "%.1f %%".format(it) }
    extras?.pressureHpa?.let { out += "Pressure" to "%.1f hPa".format(it) }
    extras?.lightLux?.let { out += "Light" to "%.1f lx".format(it) }
    extras?.cpuLoadPct?.let { out += "CPU" to "%.1f %%".format(it) }
    extras?.ramUsedPct?.let { out += "RAM" to "%.1f %%".format(it) }
    extras?.nvmUsedPct?.let { out += "Storage" to "%.1f %%".format(it) }
    extras?.information?.takeIf { it.isNotBlank() }?.let { out += "Info" to it }
    extras?.customFields?.forEach { (k, v) -> out += k to v }
    return out
}

@Composable
private fun OsmTileMapCanvas(
    centerLat: Double,
    centerLon: Double,
    zoom: Int,
    track: List<Pair<Double, Double>>,
    tileLoader: suspend (Int, Int, Int) -> ImageBitmap?,
) {
    val tileCache = remember { mutableStateMapOf<String, ImageBitmap>() }
    var panPx by remember(centerLat, centerLon, zoom) { mutableStateOf(Offset.Zero) }
    val tileSize = 256
    val n = 2.0.pow(zoom)
    val worldX = (centerLon + 180.0) / 360.0 * n * tileSize - panPx.x
    val latRad = centerLat * PI / 180.0
    val worldY = (1.0 - asinh(tan(latRad)) / PI) / 2.0 * n * tileSize - panPx.y

    val cxTile = floor(worldX / tileSize).toInt()
    val cyTile = floor(worldY / tileSize).toInt()
    val maxTile = n.toInt() - 1

    LaunchedEffect(zoom, cxTile, cyTile) {
        for (dx in -2..2) {
            for (dy in -2..2) {
                val tx = ((cxTile + dx) % (maxTile + 1) + (maxTile + 1)) % (maxTile + 1)
                val ty = (cyTile + dy).coerceIn(0, maxTile)
                val key = "$zoom/$tx/$ty"
                if (key !in tileCache) {
                    launch(Dispatchers.IO) { tileLoader(zoom, tx, ty)?.let { tileCache[key] = it } }
                }
            }
        }
    }

    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFE8ECEF))
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    panPx += dragAmount
                }
            },
    ) {
        val halfW = size.width / 2f
        val halfH = size.height / 2f
        for (dx in -2..2) {
            for (dy in -2..2) {
                val rawTx = cxTile + dx
                val ty = cyTile + dy
                if (ty !in 0..maxTile) continue
                val tx = ((rawTx % (maxTile + 1)) + (maxTile + 1)) % (maxTile + 1)
                val bmp = tileCache["$zoom/$tx/$ty"] ?: continue
                val left = (rawTx * tileSize - worldX + halfW).toInt()
                val top = (ty * tileSize - worldY + halfH).toInt()
                drawImage(bmp, dstOffset = IntOffset(left, top), dstSize = IntSize(tileSize, tileSize))
            }
        }
        if (track.size >= 2) {
            val path = Path()
            track.forEachIndexed { idx, (la, lo) ->
                val px = ((lo + 180.0) / 360.0 * n * tileSize - worldX + halfW).toFloat()
                val py = ((1.0 - asinh(tan(la * PI / 180.0)) / PI) / 2.0 * n * tileSize - worldY + halfH).toFloat()
                if (idx == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            drawPath(path, color = Color(0xFF0E6565), style = Stroke(width = 4f))
        }
        val markerX = ((centerLon + 180.0) / 360.0 * n * tileSize - worldX + halfW).toFloat()
        val markerY = ((1.0 - asinh(tan(latRad)) / PI) / 2.0 * n * tileSize - worldY + halfH).toFloat()
        drawCircle(Color.White, radius = 12f, center = Offset(markerX, markerY))
        drawCircle(Color(0xFF0E6565), radius = 8f, center = Offset(markerX, markerY))
    }
}

@Composable
fun SharedImageLightboxDialog(
    message: SharedMessage,
    imageLoader: (String) -> ImageBitmap?,
    onSave: (SharedMessage) -> Unit,
    onDismiss: () -> Unit,
) {
    val bmp = remember(message.attachmentPath) { imageLoader(message.attachmentPath) }
    Dialog(onDismissRequest = onDismiss) {
        Box(
            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp)).background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            if (bmp != null) {
                Image(bitmap = bmp, contentDescription = message.attachmentName, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            }
            Row(modifier = Modifier.align(Alignment.TopEnd).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalIconButton(onClick = { onSave(message) }, modifier = Modifier.handCursor()) { Icon(Icons.Default.Download, tr("action_download")) }
                FilledTonalIconButton(onClick = onDismiss, modifier = Modifier.handCursor()) { Icon(Icons.Default.Close, tr("action_close")) }
            }
        }
    }
}
