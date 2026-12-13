package fr.sakemaer.relais.features.location.presentation

import android.content.Context
import android.graphics.Color
import android.os.Bundle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.location.domain.model.ContactLocationPoint
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

object MapLibreHelper {
    const val OPEN_FREE_MAP_LIBERTY = "https://tiles.openfreemap.org/styles/liberty"

    @Volatile
    private var initialized = false

    fun ensureInitialized(context: Context): Boolean {
        if (initialized) return true
        return runCatching {
            MapLibre.getInstance(context.applicationContext)
            initialized = true
            true
        }.getOrDefault(false)
    }
}

@Composable
fun MapLibrePinView(
    latitude: Double,
    longitude: Double,
    zoom: Double = 14.5,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mapAvailable = remember { MapLibreHelper.ensureInitialized(context) }
    var tileLoadFailed by remember { mutableStateOf(false) }

    if (!mapAvailable) {
        Box(
            modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "%.5f, %.5f".format(latitude, longitude),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        return
    }

    val mapView = remember {
        MapView(context).apply {
            onCreate(Bundle())
            addOnDidFailLoadingMapListener { tileLoadFailed = true }
        }
    }

    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> mapView.onDestroy()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            runCatching { mapView.onPause() }
            runCatching { mapView.onStop() }
            runCatching { mapView.onDestroy() }
        }
    }

    Box(modifier = modifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { mapView },
            update = { view ->
                view.getMapAsync { map ->
                    map.cameraPosition = CameraPosition.Builder()
                        .target(LatLng(latitude, longitude))
                        .zoom(zoom)
                        .build()
                    map.setStyle(Style.Builder().fromUri(MapLibreHelper.OPEN_FREE_MAP_LIBERTY)) { style ->
                        tileLoadFailed = false
                        val point = Feature.fromGeometry(Point.fromLngLat(longitude, latitude))
                        val src = style.getSourceAs<GeoJsonSource>("relais-pin-src")
                        if (src != null) {
                            src.setGeoJson(point)
                        } else {
                            style.addSource(GeoJsonSource("relais-pin-src", point))
                            style.addLayer(
                                CircleLayer("relais-pin-layer", "relais-pin-src").withProperties(
                                    PropertyFactory.circleRadius(9f),
                                    PropertyFactory.circleColor(Color.parseColor("#0E6565")),
                                    PropertyFactory.circleStrokeWidth(3f),
                                    PropertyFactory.circleStrokeColor(Color.WHITE),
                                ),
                            )
                        }
                    }
                }
            },
        )
        if (tileLoadFailed) {
            Text(
                text = stringResource(R.string.location_offline_map_fallback),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(8.dp)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.9f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
fun MapLibreTrackView(
    points: List<ContactLocationPoint>,
    selectedIndex: Int,
    modifier: Modifier = Modifier,
) {
    if (points.isEmpty()) return
    val safeIndex = selectedIndex.coerceIn(0, points.lastIndex)
    val selectedPoint = points[safeIndex]

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mapAvailable = remember { MapLibreHelper.ensureInitialized(context) }
    var tileLoadFailed by remember { mutableStateOf(false) }

    if (!mapAvailable) {
        Box(
            modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "%.5f, %.5f".format(selectedPoint.latitude, selectedPoint.longitude),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        return
    }

    val mapView = remember {
        MapView(context).apply {
            onCreate(Bundle())
            addOnDidFailLoadingMapListener { tileLoadFailed = true }
        }
    }

    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> mapView.onDestroy()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            runCatching { mapView.onPause() }
            runCatching { mapView.onStop() }
            runCatching { mapView.onDestroy() }
        }
    }

    Box(modifier = modifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { mapView },
            update = { view ->
                view.getMapAsync { map ->
                    map.cameraPosition = CameraPosition.Builder()
                        .target(LatLng(selectedPoint.latitude, selectedPoint.longitude))
                        .zoom(15.5)
                        .build()
                    val existingStyle = map.style
                    if (existingStyle != null && existingStyle.isFullyLoaded) {
                        tileLoadFailed = false
                        updateTrackLayers(existingStyle, points, safeIndex)
                    } else {
                        map.setStyle(Style.Builder().fromUri(MapLibreHelper.OPEN_FREE_MAP_LIBERTY)) { style ->
                            tileLoadFailed = false
                            updateTrackLayers(style, points, safeIndex)
                        }
                    }
                }
            },
        )
        if (tileLoadFailed) {
            Text(
                text = stringResource(R.string.location_offline_map_fallback),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(8.dp)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.9f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

private fun updateTrackLayers(
    style: Style,
    points: List<ContactLocationPoint>,
    selectedIndex: Int,
) {
    val lineCollection = if (points.size >= 2) {
        val coords = points.map { Point.fromLngLat(it.longitude, it.latitude) }
        FeatureCollection.fromFeature(Feature.fromGeometry(LineString.fromLngLats(coords)))
    } else {
        FeatureCollection.fromFeatures(emptyArray())
    }
    val ptsCollection = FeatureCollection.fromFeatures(
        points.map { Feature.fromGeometry(Point.fromLngLat(it.longitude, it.latitude)) },
    )
    val selected = points[selectedIndex]
    val selFeature = Feature.fromGeometry(Point.fromLngLat(selected.longitude, selected.latitude))

    val lineSrc = style.getSourceAs<GeoJsonSource>("relais-track-line-src")
    if (lineSrc != null) {
        lineSrc.setGeoJson(lineCollection)
    } else {
        style.addSource(GeoJsonSource("relais-track-line-src", lineCollection))
        style.addLayer(
            LineLayer("relais-track-line-layer", "relais-track-line-src").withProperties(
                PropertyFactory.lineColor(Color.parseColor("#0E6565")),
                PropertyFactory.lineOpacity(0.7f),
                PropertyFactory.lineWidth(4f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            ),
        )
    }

    val ptsSrc = style.getSourceAs<GeoJsonSource>("relais-track-pts-src")
    if (ptsSrc != null) {
        ptsSrc.setGeoJson(ptsCollection)
    } else {
        style.addSource(GeoJsonSource("relais-track-pts-src", ptsCollection))
        style.addLayer(
            CircleLayer("relais-track-pts-layer", "relais-track-pts-src").withProperties(
                PropertyFactory.circleRadius(5f),
                PropertyFactory.circleColor(Color.parseColor("#4D9E9E")),
                PropertyFactory.circleStrokeWidth(1.5f),
                PropertyFactory.circleStrokeColor(Color.WHITE),
            ),
        )
    }

    val isLatest = selectedIndex == points.lastIndex
    val selColor = Color.parseColor(if (isLatest) "#0E6565" else "#E65100")
    val selSrc = style.getSourceAs<GeoJsonSource>("relais-track-sel-src")
    if (selSrc != null) {
        selSrc.setGeoJson(selFeature)
        style.getLayerAs<CircleLayer>("relais-track-sel-layer")
            ?.setProperties(PropertyFactory.circleColor(selColor))
    } else {
        style.addSource(GeoJsonSource("relais-track-sel-src", selFeature))
        style.addLayer(
            CircleLayer("relais-track-sel-layer", "relais-track-sel-src").withProperties(
                PropertyFactory.circleRadius(10f),
                PropertyFactory.circleColor(selColor),
                PropertyFactory.circleStrokeWidth(3.5f),
                PropertyFactory.circleStrokeColor(Color.WHITE),
            ),
        )
    }
}
