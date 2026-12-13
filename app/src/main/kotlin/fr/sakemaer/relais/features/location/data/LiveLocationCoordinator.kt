package fr.sakemaer.relais.features.location.data

import android.location.Location
import fr.sakemaer.relais.data.db.IdentityAndSettingsDao
import fr.sakemaer.relais.features.location.domain.model.LiveLocationDuration
import fr.sakemaer.relais.features.location.domain.model.LiveLocationSession
import fr.sakemaer.relais.features.location.domain.policy.LiveFixFilterState
import fr.sakemaer.relais.features.location.domain.policy.LiveLocationSchedulePolicy
import fr.sakemaer.relais.features.location.domain.policy.LocationFixQualityPolicy
import fr.sakemaer.relais.features.location.domain.policy.LocationProviderKind
import fr.sakemaer.relais.features.location.domain.usecase.ManageLiveLocationSessionUseCase
import fr.sakemaer.relais.reticulum.lxmf.LxmfTelemetryCodec
import fr.sakemaer.relais.service.RelaisNotificationPresenter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Coordinates clock-aligned, single-flight live-location sharing (`15m / 1h / 8h / UNLIMITED`)
 * inside `RelaisNodeService`. Acquires at most one shared GNSS fix per wall-clock boundary and
 * shuts down all location listeners between slots to minimize battery drain.
 */
class LiveLocationCoordinator(
    private val locationProvider: AndroidLocationProvider,
    private val sessionUseCase: ManageLiveLocationSessionUseCase,
    private val notificationPresenter: RelaisNotificationPresenter,
    private val identityDao: IdentityAndSettingsDao,
    private val alarmScheduler: LiveLocationAlarmScheduler,
) {
    private var monitorJob: Job? = null
    private var isForegroundUiProvider: () -> Boolean = { false }
    private var telemetrySender: (suspend (LiveLocationSession, LxmfTelemetryCodec.LocationTelemetry) -> Unit)? = null
    private var onForegroundTypeChanged: ((hasActiveLocation: Boolean) -> Unit)? = null

    private var activeScope: CoroutineScope? = null
    private val filterLock = Any()
    private var filterState = LiveFixFilterState()
    private val sharedFixPool = SharedLocationFixPool<Location>()
    private val slotMutex = Mutex()

    @Volatile
    private var lastExecutedSlotMs: Long = 0L

    @Volatile
    private var scheduledIntervalSeconds: Int = 0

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
        val now = System.currentTimeMillis()
        val session = sessionUseCase.startSession(
            conversationId = conversationId,
            isGroup = isGroup,
            duration = duration,
            nowMs = now,
        )
        refreshTrackingState()
        activeScope?.launch(Dispatchers.IO) {
            val loc = acquireSharedValidatedFix(
                timeoutMs = 8_000L,
                maxAccuracyM = LocationFixQualityPolicy.MAX_PIN_ACCURACY_M,
                maxAgeMs = LocationFixQualityPolicy.MAX_PIN_FIX_AGE_MS,
                allowInitialPinFallback = true,
            ) ?: return@launch
            val sentAt = System.currentTimeMillis()
            val snapshot = buildTelemetrySnapshot(loc, sentAt)
            telemetrySender?.invoke(session, snapshot)
            sessionUseCase.markSent(session, sentAt)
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
            alarmScheduler.cancel()
            monitorJob?.cancel()
            monitorJob = null
            sharedFixPool.clear()
            resetFilterState()
            lastExecutedSlotMs = 0L
            scheduledIntervalSeconds = 0
            notificationPresenter.postLiveLocationNotification(0)
            onForegroundTypeChanged?.invoke(false)
            return
        }

        val canRunInBackground = isForegroundUiProvider() || locationProvider.hasBackgroundPermission()
        if (!locationProvider.hasFineOrCoarsePermission() || !canRunInBackground) {
            alarmScheduler.cancel()
            monitorJob?.cancel()
            monitorJob = null
            notificationPresenter.postLiveLocationPausedNotification()
            onForegroundTypeChanged?.invoke(false)
            return
        }

        onForegroundTypeChanged?.invoke(true)
        notificationPresenter.postLiveLocationNotification(sessions.size)
        val interval = identityDao.getLiveLocationInterval()
        if (scheduledIntervalSeconds != interval.seconds) {
            scheduledIntervalSeconds = interval.seconds
            lastExecutedSlotMs = LiveLocationSchedulePolicy.currentSlotMs(now, interval.millis)
            monitorJob?.cancel()
            monitorJob = null
        }

        if (monitorJob?.isActive != true) {
            monitorJob = activeScope?.launch(Dispatchers.IO) {
                while (isActive) {
                    val loopNow = System.currentTimeMillis()
                    if (sessionUseCase.activeResumableSessions(loopNow).isEmpty()) {
                        refreshTrackingState()
                        break
                    }
                    val curInterval = identityDao.getLiveLocationInterval()
                    val waitMs = LiveLocationSchedulePolicy.delayUntilNextSlotMs(
                        nowMs = loopNow,
                        intervalMs = curInterval.millis,
                        lastExecutedSlotMs = lastExecutedSlotMs,
                    )
                    if (waitMs > 0L) {
                        alarmScheduler.scheduleSlotAlarm(LiveLocationSchedulePolicy.nextSlotMs(loopNow, curInterval.millis))
                        delay(waitMs)
                    }
                    executeSlotIfDue()
                }
            }
        }
    }

    fun onSlotAlarmWakeup() {
        val scope = activeScope ?: return
        scope.launch(Dispatchers.IO) {
            executeSlotIfDue()
        }
    }

    private suspend fun executeSlotIfDue() = slotMutex.withLock {
        val now = System.currentTimeMillis()
        val active = sessionUseCase.activeResumableSessions(now)
        if (active.isEmpty()) {
            refreshTrackingState()
            return
        }
        val canRunInBackground = isForegroundUiProvider() || locationProvider.hasBackgroundPermission()
        if (!locationProvider.hasFineOrCoarsePermission() || !canRunInBackground) return

        val interval = identityDao.getLiveLocationInterval()
        val dueSlotMs = LiveLocationSchedulePolicy.resolveDueSlotMs(now, interval.millis, lastExecutedSlotMs) ?: return
        lastExecutedSlotMs = dueSlotMs

        val dueSessions = active.filter { LiveLocationSchedulePolicy.isSessionDueForSlot(it.lastSentMs, dueSlotMs) }
        if (dueSessions.isNotEmpty()) {
            alarmScheduler.withWakeLock(interval.acquisitionTimeoutMs + 8_000L) {
                val candidate = acquireSharedValidatedFix(
                    timeoutMs = interval.acquisitionTimeoutMs,
                    maxAccuracyM = LocationFixQualityPolicy.MAX_LIVE_ACCURACY_M,
                    maxAgeMs = LocationFixQualityPolicy.MAX_LIVE_FIX_AGE_MS,
                    allowInitialPinFallback = false,
                )
                if (candidate != null) {
                    val snapshot = buildTelemetrySnapshot(candidate, System.currentTimeMillis())
                    for (session in dueSessions) {
                        telemetrySender?.invoke(session, snapshot)
                        sessionUseCase.markSent(session, dueSlotMs)
                    }
                }
            }
        }
        alarmScheduler.scheduleSlotAlarm(LiveLocationSchedulePolicy.nextSlotMs(System.currentTimeMillis(), interval.millis))
    }

    fun detach() {
        alarmScheduler.cancel()
        monitorJob?.cancel()
        monitorJob = null
        sharedFixPool.clear()
        resetFilterState()
        lastExecutedSlotMs = 0L
        scheduledIntervalSeconds = 0
        activeScope = null
    }

    fun sendImmediateFixIfSharing(conversationId: String) {
        val cleanId = conversationId.lowercase()
        val scope = activeScope ?: return
        scope.launch(Dispatchers.IO) {
            val session = sessionUseCase.activeResumableSessions(System.currentTimeMillis())
                .firstOrNull { it.conversationId.equals(cleanId, ignoreCase = true) } ?: return@launch
            val loc = acquireSharedValidatedFix(
                timeoutMs = 5_000L,
                maxAccuracyM = LocationFixQualityPolicy.MAX_PIN_ACCURACY_M,
                maxAgeMs = LocationFixQualityPolicy.MAX_PIN_FIX_AGE_MS,
                allowInitialPinFallback = true,
            ) ?: return@launch
            val sentAt = System.currentTimeMillis()
            val snapshot = buildTelemetrySnapshot(loc, sentAt)
            telemetrySender?.invoke(session, snapshot)
            sessionUseCase.markSent(session, sentAt)
        }
    }

    private suspend fun acquireSharedValidatedFix(
        timeoutMs: Long,
        maxAccuracyM: Double,
        maxAgeMs: Long,
        allowInitialPinFallback: Boolean,
    ): Location? = sharedFixPool.acquire {
        val candidate = locationProvider.lastKnownBestLocation(
            maxAccuracyM = LocationFixQualityPolicy.FAST_ACCEPT_ACCURACY_M,
            maxAgeMs = LiveLocationSchedulePolicy.SHARED_FIX_CACHE_TTL_MS,
        ) ?: locationProvider.fetchFreshLocation(
            timeoutMs = timeoutMs,
            maxAccuracyM = maxAccuracyM,
            maxAgeMs = maxAgeMs,
        ) ?: return@acquire null
        if (acceptLiveFix(candidate, allowInitialPinFallback = allowInitialPinFallback)) candidate else null
    }

    private fun buildTelemetrySnapshot(loc: Location, nowMs: Long): LxmfTelemetryCodec.LocationTelemetry {
        val (battPct, battChg) = locationProvider.readBatteryStatus()
        return LxmfTelemetryCodec.LocationTelemetry(
            latitude = loc.latitude,
            longitude = loc.longitude,
            altitudeM = loc.altitude,
            speedMps = loc.speed.toDouble(),
            bearingDeg = loc.bearing.toDouble(),
            accuracyM = loc.accuracy.toDouble(),
            fixTimestampSec = (loc.time.takeIf { it > 0L } ?: nowMs) / 1000L,
            batteryPercent = battPct,
            batteryCharging = battChg,
        )
    }
}
