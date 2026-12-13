package fr.sakemaer.relais.features.location.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import android.os.Looper
import fr.sakemaer.relais.features.location.domain.policy.LocationFixQualityPolicy
import fr.sakemaer.relais.features.location.domain.policy.LocationFixSample
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Pure Android `LocationManager` provider (GPS + Fused/Network, zero Google Play Services).
 */
class AndroidLocationProvider(context: Context) {

    private val appContext = context.applicationContext
    private val locationManager = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    fun hasFineOrCoarsePermission(): Boolean =
        appContext.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            appContext.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun hasBackgroundPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appContext.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        } else {
            hasFineOrCoarsePermission()
        }

    fun Location.toFixSample(): LocationFixSample = LocationFixSample(
        latitude = latitude,
        longitude = longitude,
        accuracyM = if (hasAccuracy()) accuracy.toDouble() else 0.0,
        timestampMs = time,
        provider = LocationFixQualityPolicy.parseProvider(provider),
    )

    @SuppressLint("MissingPermission")
    fun lastKnownBestLocation(
        maxAccuracyM: Double = LocationFixQualityPolicy.MAX_PIN_ACCURACY_M,
        maxAgeMs: Long = LocationFixQualityPolicy.MAX_PIN_FIX_AGE_MS,
    ): Location? {
        if (!hasFineOrCoarsePermission()) return null
        val lm = locationManager ?: return null
        val providers = buildList {
            add(LocationManager.GPS_PROVIDER)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(LocationManager.FUSED_PROVIDER)
            }
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.PASSIVE_PROVIDER)
        }
        val candidates = providers.mapNotNull { prov ->
            runCatching { lm.getLastKnownLocation(prov) }.getOrNull()?.let { loc -> loc.toFixSample() to loc }
        }
        val winner = LocationFixQualityPolicy.pickBestCandidate(
            candidates = candidates.map { it.first },
            nowMs = System.currentTimeMillis(),
            maxAccuracyM = maxAccuracyM,
            maxAgeMs = maxAgeMs,
        ) ?: return null
        return candidates.firstOrNull { it.first == winner }?.second
    }

    @SuppressLint("MissingPermission")
    suspend fun fetchFreshLocation(
        timeoutMs: Long = 10_000L,
        maxAccuracyM: Double = LocationFixQualityPolicy.MAX_LIVE_ACCURACY_M,
        maxAgeMs: Long = LocationFixQualityPolicy.MAX_LIVE_FIX_AGE_MS,
    ): Location? {
        if (!hasFineOrCoarsePermission()) return null
        val lm = locationManager ?: return null
        lastKnownBestLocation(
            maxAccuracyM = LocationFixQualityPolicy.FAST_ACCEPT_ACCURACY_M,
            maxAgeMs = 20_000L,
        )?.let { return it }

        var bestLoc: Location? = null
        val fastHit = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                val lock = Any()
                var bestSample: LocationFixSample? = null
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        val sample = location.toFixSample()
                        val now = System.currentTimeMillis()
                        if (!LocationFixQualityPolicy.isFixAcceptable(sample, now, maxAccuracyM, maxAgeMs)) {
                            return
                        }
                        val picked = synchronized(lock) {
                            val winner = LocationFixQualityPolicy.pickBestCandidate(
                                candidates = listOfNotNull(bestSample, sample),
                                nowMs = now,
                                maxAccuracyM = maxAccuracyM,
                                maxAgeMs = maxAgeMs,
                            )
                            if (winner == sample) {
                                bestSample = sample
                                bestLoc = location
                            }
                            winner
                        }
                        if (picked != null && picked.accuracyM <= LocationFixQualityPolicy.FAST_ACCEPT_ACCURACY_M) {
                            runCatching { lm.removeUpdates(this) }
                            if (cont.isActive) cont.resume(location)
                        }
                    }

                    @Deprecated("Deprecated in Android")
                    override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
                }
                val looper = Looper.getMainLooper()
                runCatching {
                    if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                        lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_000L, 0f, listener, looper)
                    }
                    var fusedRegistered = false
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        lm.isProviderEnabled(LocationManager.FUSED_PROVIDER)
                    ) {
                        lm.requestLocationUpdates(LocationManager.FUSED_PROVIDER, 1_000L, 0f, listener, looper)
                        fusedRegistered = true
                    }
                    if (!fusedRegistered && lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                        lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 1_000L, 0f, listener, looper)
                    }
                }
                cont.invokeOnCancellation { runCatching { lm.removeUpdates(listener) } }
            }
        }
        return fastHit ?: bestLoc ?: lastKnownBestLocation(maxAccuracyM = maxAccuracyM, maxAgeMs = maxAgeMs)
    }

    @SuppressLint("MissingPermission")
    fun registerUpdates(
        minTimeMs: Long = 45_000L,
        minDistanceM: Float = 25f,
        listener: LocationListener,
    ): Boolean {
        if (!hasFineOrCoarsePermission()) return false
        val lm = locationManager ?: return false
        var registered = false
        val looper = Looper.getMainLooper()
        if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            registered = runCatching {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, minTimeMs, minDistanceM, listener, looper)
                true
            }.getOrDefault(false) || registered
        }
        var fusedRegistered = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && lm.isProviderEnabled(LocationManager.FUSED_PROVIDER)) {
            fusedRegistered = runCatching {
                lm.requestLocationUpdates(LocationManager.FUSED_PROVIDER, minTimeMs, minDistanceM, listener, looper)
                true
            }.getOrDefault(false)
            registered = fusedRegistered || registered
        }
        if (!fusedRegistered && lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
            registered = runCatching {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, minTimeMs, minDistanceM, listener, looper)
                true
            }.getOrDefault(false) || registered
        }
        return registered
    }

    fun unregisterUpdates(listener: LocationListener) {
        runCatching { locationManager?.removeUpdates(listener) }
    }

    fun readBatteryStatus(): Pair<Int?, Boolean?> {
        val intent = runCatching {
            appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val pctFromIntent = if (intent != null) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (level >= 0 && scale > 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else null
        } else null
        val pct = pctFromIntent ?: runCatching {
            val bm = appContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }
        }.getOrNull()
        val charging = intent?.let {
            val status = it.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val plugged = it.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
            status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL ||
                plugged != 0
        }
        return pct to charging
    }
}
