package fr.sakemaer.relais.features.location.data

import android.location.Location
import android.location.LocationListener
import android.os.Bundle
import fr.sakemaer.relais.reticulum.lxmf.LxmfTelemetryCodec
import fr.sakemaer.relais.data.db.IdentityAndSettingsDao
import fr.sakemaer.relais.features.location.domain.model.LiveLocationDuration
import fr.sakemaer.relais.features.location.domain.model.LiveLocationSession
import fr.sakemaer.relais.features.location.domain.policy.LiveFixFilterState
import fr.sakemaer.relais.features.location.domain.policy.LocationFixQualityPolicy
import fr.sakemaer.relais.features.location.domain.policy.LocationProviderKind
import fr.sakemaer.relais.features.location.domain.usecase.ManageLiveLocationSessionUseCase
import fr.sakemaer.relais.service.RelaisNotificationPresenter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Coordinates persistent live-location sharing (`15m / 1h / 8h / UNLIMITED`) inside `RelaisNodeService`.
 * Restores active sessions automatically after swipe-kill or device reboot.
 */
class LiveLocationCoordinator(
    private val locationProvider: AndroidLocationProvider,
    private val sessionUseCase: ManageLiveLocationSessionUseCase,
    private val notificationPresenter: RelaisNotificationPresenter,
    private val identityDao: IdentityAndSettingsDao,
) {
    private var monitorJob: Job? = null
    private var listenerRegistered = false
    private var registeredIntervalMs = 0L
    private var isForegroundUiProvider: () -> Boolean = { false }
    private var telemetrySender: (suspend (LiveLocationSession, LxmfTelemetryCodec.LocationTelemetry) -> Unit)? = null
    private var onForegroundTypeChanged: ((hasActiveLocation: Boolean) -> Unit)? = null

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            onNewFix(location)
        }
        @Deprecated("Deprecated")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    private var activeScope: CoroutineScope? = null
    private val filterLock = Any()
    private var filterState = LiveFixFilterState()

    private fun acceptLiveFix(loc: Location, allowInitialPinFallback: Boolean = false): Boolean {
        val sample = with(locationProvider) { loc.toFixSample() }
        val now = System.currentTimeMillis()
        synchronized(filterLock) {
            val decision = LocationFixQualityPolicy.evaluateLiveFix(sample, filterState, now)
            filterState = decision.nextState
            if (decision.accept) return true
            if (allowInitialPinFallback &&
                filterState.lastAccepted == null &&
                LocationFixQualityPolicy.isFixAcceptable(
                    sample,
                    now,
                    maxAccuracyM = LocationFixQualityPolicy.MAX_PIN_ACCURACY_M,
                    maxAgeMs = LocationFixQualityPolicy.MAX_PIN_FIX_AGE_MS,
                )
            ) {
                filterState = LiveFixFilterState(
                    lastAccepted = sample,
                    lastGpsAccepted = if (sample.provider == LocationProviderKind.GPS) sample else null,
                )
                return true
            }
            return false
        }
    }

    private fun resetFilterState() {
        synchronized(filterLock) {
            filterState = LiveFixFilterState()
        }
    }

    fun attach(
        scope: CoroutineScope,
        isForegroundUi: () -> Boolean,
        onForegroundNeedsUpdate: (hasActiveLocation: Boolean) -> Unit,
        onSendTelemetry: suspend (LiveLocationSession, LxmfTelemetryCodec.LocationTelemetry) -> Unit,
    ) {
        activeScope = scope
        isForegroundUiProvider = isForegroundUi
        onForegroundTypeChanged = onForegroundNeedsUpdate
        telemetrySender = onSendTelemetry
        refreshTrackingState()
    }

    fun startSharing(
        conversationId: String,
        isGroup: Boolean,
        duration: LiveLocationDuration,
    ): LiveLocationSession {
        val session = sessionUseCase.startSession(
            conversationId = conversationId,
            isGroup = isGroup,
            duration = duration,
            nowMs = System.currentTimeMillis(),
        )
        refreshTrackingState()
        activeScope?.launch(Dispatchers.IO) {
            val loc = locationProvider.fetchFreshLocation(
                timeoutMs = 8_000L,
                maxAccuracyM = LocationFixQualityPolicy.MAX_PIN_ACCURACY_M,
                maxAgeMs = LocationFixQualityPolicy.MAX_PIN_FIX_AGE_MS,
            ) ?: return@launch
            if (acceptLiveFix(loc, allowInitialPinFallback = true)) {
                broadcastFixToSession(session, loc, force = true)
            }
        }
        return session
    }

    fun stopSharing(conversationId: String) {
        sessionUseCase.stopSession(conversationId)
        refreshTrackingState()
    }

    fun stopAll() {
        val sessions = sessionUseCase.activeResumableSessions(System.currentTimeMillis())
        for (s in sessions) sessionUseCase.stopSession(s.conversationId)
        refreshTrackingState()
    }

    fun hasActiveSessions(): Boolean =
        sessionUseCase.activeResumableSessions(System.currentTimeMillis()).isNotEmpty()

    fun refreshTrackingState() {
        val now = System.currentTimeMillis()
        val sessions = sessionUseCase.activeResumableSessions(now)
        if (sessions.isEmpty()) {
            unregisterListener()
            monitorJob?.cancel()
            monitorJob = null
            resetFilterState()
            notificationPresenter.postLiveLocationNotification(0)
            onForegroundTypeChanged?.invoke(false)
            return
        }

        val canRunInBackground = isForegroundUiProvider() || locationProvider.hasBackgroundPermission()
        if (!locationProvider.hasFineOrCoarsePermission() || !canRunInBackground) {
            unregisterListener()
            notificationPresenter.postLiveLocationPausedNotification()
            onForegroundTypeChanged?.invoke(false)
            return
        }

        onForegroundTypeChanged?.invoke(true)
        notificationPresenter.postLiveLocationNotification(sessions.size)
        val interval = identityDao.getLiveLocationInterval()
        val intervalChanged = listenerRegistered && registeredIntervalMs != interval.gpsRequestIntervalMs
        if (!listenerRegistered || intervalChanged) {
            if (listenerRegistered) unregisterListener()
            listenerRegistered = locationProvider.registerUpdates(interval.gpsRequestIntervalMs, 25f, locationListener)
            registeredIntervalMs = if (listenerRegistered) interval.gpsRequestIntervalMs else 0L
        }
        if (intervalChanged) {
            monitorJob?.cancel()
            monitorJob = null
        }
        if (monitorJob?.isActive != true) {
            monitorJob = activeScope?.launch(Dispatchers.IO) {
                while (isActive) {
                    val active = sessionUseCase.activeResumableSessions(System.currentTimeMillis())
                    if (active.isEmpty()) {
                        refreshTrackingState()
                        break
                    }
                    val candidate = locationProvider.lastKnownBestLocation(
                        maxAccuracyM = LocationFixQualityPolicy.MAX_LIVE_ACCURACY_M,
                        maxAgeMs = LocationFixQualityPolicy.MAX_LIVE_FIX_AGE_MS,
                    ) ?: locationProvider.fetchFreshLocation(
                        timeoutMs = 5_000L,
                        maxAccuracyM = LocationFixQualityPolicy.MAX_LIVE_ACCURACY_M,
                        maxAgeMs = LocationFixQualityPolicy.MAX_LIVE_FIX_AGE_MS,
                    )
                    if (candidate != null && acceptLiveFix(candidate)) {
                        for (s in active) broadcastFixToSession(s, candidate, force = false)
                    }
                    delay(identityDao.getLiveLocationInterval().millis)
                }
            }
        }
    }

    fun detach() {
        unregisterListener()
        monitorJob?.cancel()
        monitorJob = null
        resetFilterState()
        activeScope = null
    }

    private fun unregisterListener() {
        if (listenerRegistered) {
            locationProvider.unregisterUpdates(locationListener)
            listenerRegistered = false
        }
    }

    private fun onNewFix(location: Location) {
        if (!acceptLiveFix(location)) return
        val scope = activeScope ?: return
        scope.launch(Dispatchers.IO) {
            val active = sessionUseCase.activeResumableSessions(System.currentTimeMillis())
            for (s in active) broadcastFixToSession(s, location, force = false)
        }
    }

    fun sendImmediateFixIfSharing(conversationId: String) {
        val cleanId = conversationId.lowercase()
        val scope = activeScope ?: return
        scope.launch(Dispatchers.IO) {
            val session = sessionUseCase.activeResumableSessions(System.currentTimeMillis())
                .firstOrNull { it.conversationId.equals(cleanId, ignoreCase = true) } ?: return@launch
            val loc = locationProvider.lastKnownBestLocation(
                maxAccuracyM = LocationFixQualityPolicy.MAX_LIVE_ACCURACY_M,
                maxAgeMs = LocationFixQualityPolicy.MAX_LIVE_FIX_AGE_MS,
            ) ?: locationProvider.fetchFreshLocation(
                timeoutMs = 5_000L,
                maxAccuracyM = LocationFixQualityPolicy.MAX_PIN_ACCURACY_M,
                maxAgeMs = LocationFixQualityPolicy.MAX_PIN_FIX_AGE_MS,
            ) ?: return@launch
            if (acceptLiveFix(loc, allowInitialPinFallback = true)) {
                broadcastFixToSession(session, loc, force = true)
            }
        }
    }

    private suspend fun broadcastFixToSession(
        session: LiveLocationSession,
        loc: Location,
        force: Boolean,
    ) {
        val now = System.currentTimeMillis()
        val minGapMs = identityDao.getLiveLocationInterval().minBroadcastGapMs
        if (!force && now - session.lastSentMs < minGapMs) return
        val (battPct, battChg) = locationProvider.readBatteryStatus()
        val tel = LxmfTelemetryCodec.LocationTelemetry(
            latitude = loc.latitude,
            longitude = loc.longitude,
            altitudeM = loc.altitude,
            speedMps = loc.speed.toDouble(),
            bearingDeg = loc.bearing.toDouble(),
            accuracyM = loc.accuracy.toDouble(),
            fixTimestampSec = (loc.time.takeIf { it > 0L } ?: now) / 1000L,
            batteryPercent = battPct,
            batteryCharging = battChg,
        )
        telemetrySender?.invoke(session, tel)
        sessionUseCase.markSent(session, now)
    }
}
