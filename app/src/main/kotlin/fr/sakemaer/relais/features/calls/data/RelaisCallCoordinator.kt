package fr.sakemaer.relais.features.calls.data

import android.content.Context
import android.content.Intent
import android.util.Log
import fr.sakemaer.relais.R
import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.data.db.CallHistoryRow
import fr.sakemaer.relais.data.db.ContactTrustState
import fr.sakemaer.relais.data.db.ContactsAndGroupsDao
import fr.sakemaer.relais.data.db.IdentityAndSettingsDao
import fr.sakemaer.relais.data.db.NetworkAndCallsDao
import fr.sakemaer.relais.features.calls.domain.CallHistoryRecordPolicy
import fr.sakemaer.relais.features.calls.presentation.RelaisCallActivity
import fr.sakemaer.relais.features.privacy.domain.model.InboundCallDecision
import fr.sakemaer.relais.features.privacy.domain.model.TrustVerdict
import fr.sakemaer.relais.features.privacy.domain.policy.CallNotificationAction
import fr.sakemaer.relais.features.privacy.domain.policy.InboundTrustPolicy
import fr.sakemaer.relais.features.privacy.domain.policy.NotificationVisibilityPolicy
import fr.sakemaer.relais.reticulum.audio.AndroidOpusLxstAudioPipeline
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.LxstCallMode
import fr.sakemaer.relais.reticulum.lxst.LxstCallProfile
import fr.sakemaer.relais.reticulum.lxst.LxstCompletedCall
import fr.sakemaer.relais.reticulum.lxst.LxstConstants
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import fr.sakemaer.relais.service.RelaisAppForegroundTracker
import fr.sakemaer.relais.service.RelaisNotificationPresenter
import fr.sakemaer.relais.service.RelaisRuntimeState
import fr.sakemaer.relais.ui.navigation.RelaisAdaptiveLayoutPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class RelaisCallCoordinator(
    private val appContext: Context,
    private val identityDao: IdentityAndSettingsDao,
    private val contactsDao: ContactsAndGroupsDao,
    private val networkDao: NetworkAndCallsDao,
    private val notificationPresenter: RelaisNotificationPresenter,
    private val ringer: RelaisCallRinger,
    private val foregroundTracker: RelaisAppForegroundTracker,
) {
    @Volatile
    var callEngine: LxstCallEngine? = null
        private set

    @Volatile
    var audioPipeline: AndroidOpusLxstAudioPipeline? = null
        private set

    @Volatile
    var videoBridge: RelaisVideoCallBridge? = null
        private set

    private var monitorJob: Job? = null
    private var lastObservedState = LxstCallEngine.CallState.IDLE
    @Volatile private var micActiveForForeground = false
    @Volatile private var cameraActiveForForeground = false

    fun start(
        transport: RnsTransport,
        localIdentity: RnsIdentity,
        scope: CoroutineScope,
        onForegroundNeedsChanged: (micNeeded: Boolean, cameraNeeded: Boolean) -> Unit,
    ): LxstCallEngine {
        val engine = LxstCallEngine(transport, localIdentity) { callerIdHex ->
            evaluateCallerAllowed(callerIdHex) != InboundCallDecision.DROP_SILENTLY
        }
        identityDao.getSetting(IdentityAndSettingsDao.KEY_CALL_PROFILE).toIntOrNull()?.let { pid ->
            LxstCallProfile.fromId(pid)?.let { engine.defaultProfile = it }
        }
        identityDao.getSetting(IdentityAndSettingsDao.KEY_CALL_MODE).toIntOrNull()?.let { mid ->
            LxstCallMode.fromId(mid)?.let { engine.defaultMode = it }
        }

        val pipeline = AndroidOpusLxstAudioPipeline(appContext, scope) { codecId, frame ->
            engine.sendAudioFrame(codecId, frame)
        }
        val vBridge = RelaisVideoCallBridge(appContext, identityDao, scope) { camNeeded ->
            cameraActiveForForeground = camNeeded
            onForegroundNeedsChanged(micActiveForForeground, cameraActiveForForeground)
        }.also { it.attachToEngine(engine, transport, ::lxmfDestFromIdentityHex) }
        videoBridge = vBridge
        engine.onLog = { msg -> Log.i("RelaisLxst", msg) }
        engine.onCallCompleted = { completed ->
            scope.launch(Dispatchers.IO) {
                runCatching { persistCallRecord(completed) }
                    .onFailure { Log.e("RelaisCall", "Persist call history failed", it) }
            }
        }
        engine.onAudioFrameReceived = { codecId, frame -> pipeline.playRemoteFrame(codecId, frame) }
        engine.onAudioProfileChanged = { profile -> pipeline.updateProfile(profile) }
        engine.onTransmitGateChanged = { allowTx -> pipeline.setTransmitAllowed(allowTx) }

        callEngine = engine
        audioPipeline = pipeline
        RelaisRuntimeState.activeCallEngine = engine

        transport.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = engine.telephonyDestHash,
                identity = localIdentity,
                onData = {},
                onLinkRequest = { reqPkt, ifaceId ->
                    RnsLink.acceptInbound(transport, reqPkt, localIdentity, ifaceId) { link ->
                        engine.attachIncomingLink(link)
                    }
                },
                onPathRequest = { ifaceId -> engine.handleLocalPathRequest(ifaceId) },
            ),
        )

        monitorJob?.cancel()
        var resetJob: Job? = null
        monitorJob = scope.launch {
            engine.snapshot.collect { snap ->
                RelaisRuntimeState.update { it.copy(callSnapshot = snap) }
                val prev = lastObservedState
                lastObservedState = snap.state
                if (snap.state != LxstCallEngine.CallState.INCOMING_RINGING) {
                    ringer.stopRinging()
                }
                if (snap.state != LxstCallEngine.CallState.ENDED) {
                    resetJob?.cancel()
                    resetJob = null
                }

                when (snap.state) {
                    LxstCallEngine.CallState.OUTGOING_RINGING -> Unit
                    LxstCallEngine.CallState.INCOMING_RINGING -> {
                        if (prev != LxstCallEngine.CallState.INCOMING_RINGING) {
                            val (label, isUnknown) = resolveCallerUiInfo(snap.peerIdentityHex)
                            val callerDest = lxmfDestFromIdentityHex(snap.peerIdentityHex)
                            RelaisRuntimeState.update { it.copy(activeCallLabel = label, activeCallDestHash = callerDest, activeCallIsUnknown = isUnknown) }
                            ringer.startRinging()
                            if (NotificationVisibilityPolicy.shouldShowIncomingCallNotification(foregroundTracker.isAppInForeground)) {
                                notificationPresenter.postIncomingCallNotification(label, isUnknown)
                            } else {
                                notificationPresenter.cancelCallNotification()
                            }
                            if (RelaisAdaptiveLayoutPolicy.shouldLaunchSeparateCallActivity(RelaisRuntimeState.isSplitLayoutActive, foregroundTracker.isAppInForeground)) {
                                launchCallActivity(label, isUnknown)
                            }
                        }
                    }
                    LxstCallEngine.CallState.ACTIVE -> {
                        if (prev != LxstCallEngine.CallState.ACTIVE) {
                            micActiveForForeground = true
                            onForegroundNeedsChanged(true, cameraActiveForForeground)
                            pipeline.updateProfile(snap.activeProfile)
                            pipeline.setTransmitAllowed(engine.isTransmitAllowed())
                            pipeline.start()
                            if (prev == LxstCallEngine.CallState.OUTGOING_RINGING) vBridge.onOutboundCallActivated()
                            notificationPresenter.cancelCallNotification()
                            if (NotificationVisibilityPolicy.shouldShowOngoingCallNotification(foregroundTracker.isAppInForeground, callActive = true)) {
                                val (label, _) = resolveCallerUiInfo(snap.peerIdentityHex)
                                notificationPresenter.postOngoingCallNotification(label, snap.startedAtMs, isVideo = isCurrentCallVideo(), isRinging = false)
                            }
                        }
                    }
                    LxstCallEngine.CallState.ENDED -> {
                        pipeline.stop()
                        micActiveForForeground = false; cameraActiveForForeground = false
                        onForegroundNeedsChanged(false, false)
                        notificationPresenter.cancelCallNotification()
                        resetJob?.cancel()
                        resetJob = scope.launch {
                            delay(2_500L)
                            if (engine.snapshot.value === snap) engine.resetToIdle()
                        }
                    }
                    LxstCallEngine.CallState.IDLE -> {
                        pipeline.stop()
                        micActiveForForeground = false; cameraActiveForForeground = false
                        onForegroundNeedsChanged(false, false)
                        notificationPresenter.cancelCallNotification()
                        RelaisRuntimeState.update { it.copy(activeCallLabel = "", activeCallDestHash = "", activeCallIsUnknown = false) }
                    }
                }
            }
        }
        return engine
    }

    fun startOutboundCall(
        transport: RnsTransport?,
        scope: CoroutineScope,
        destHashHex: String,
        label: String,
        withVideo: Boolean = false,
    ): Boolean {
        val engine = callEngine ?: return false
        if (RelaisAdaptiveLayoutPolicy.isCallOngoing(engine.snapshot.value.state)) return false
        val contact = contactsDao.getContact(destHashHex)
        val pkHex = contact?.publicKeyHex?.takeIf { it.length == 128 }
            ?: networkDao.findAnnounce(destHashHex)?.publicKeyHex?.takeIf { it.length == 128 }
            ?: return false
        val pubBytes = runCatching { RelaisCryptoPrimitives.hexToBytes(pkHex) }.getOrNull() ?: return false
        val peerId = RnsIdentity.fromPublicKey(pubBytes)
        val telDest = RnsDestination.destinationHash(peerId, LxstConstants.APP_NAME, LxstConstants.ASPECT_TELEPHONY)
        transport?.pathTable?.rememberIdentity(telDest, peerId)
        val peerSupportsVid = ((contact?.capabilitiesMask ?: 0) and LxmfConstants.CAP_VIDEO_CALL) != 0
        videoBridge?.prepareOutboundCall(destHashHex, wantVideo = withVideo, peerSupportsVideo = peerSupportsVid)
        val prepared = engine.prepareOutboundCall(peerId.hexHash)
        val resolvedLabel = label.ifBlank { contact?.displayName ?: destHashHex.take(8) }
        RelaisRuntimeState.update { it.copy(activeCallLabel = resolvedLabel, activeCallDestHash = destHashHex.trim().lowercase(), activeCallIsUnknown = false) }
        if (prepared) {
            if (NotificationVisibilityPolicy.shouldShowOngoingCallNotification(foregroundTracker.isAppInForeground, callActive = true)) {
                notificationPresenter.postOngoingCallNotification(resolvedLabel, 0L, isVideo = withVideo, isRinging = true)
            }
            if (RelaisAdaptiveLayoutPolicy.shouldLaunchSeparateCallActivity(RelaisRuntimeState.isSplitLayoutActive, foregroundTracker.isAppInForeground)) {
                launchCallActivity(resolvedLabel, isUnknown = false)
            }
            scope.launch { engine.startOutboundCall(telDest, peerId) }
        }
        return prepared
    }

    fun answerCall(scope: CoroutineScope, withVideo: Boolean = false) {
        ringer.stopRinging()
        notificationPresenter.cancelCallNotification()
        scope.launch {
            callEngine?.answerIncomingCall()
            videoBridge?.answerCall(withVideo)
        }
    }

    fun onAppForegroundChanged(inForeground: Boolean) {
        val snap = callEngine?.snapshot?.value
        val isIncoming = snap?.state == LxstCallEngine.CallState.INCOMING_RINGING
        val isRinging = snap?.state == LxstCallEngine.CallState.OUTGOING_RINGING
        val isActive = snap?.state == LxstCallEngine.CallState.ACTIVE || isRinging
        when (
            NotificationVisibilityPolicy.callNotificationActionForForegroundChange(
                appInForeground = inForeground,
                isIncomingRinging = isIncoming,
                isCallActive = isActive,
            )
        ) {
            CallNotificationAction.CANCEL -> {
                notificationPresenter.cancelCallNotification()
                if (inForeground &&
                    isIncoming &&
                    !foregroundTracker.isCallActivityInForeground &&
                    snap != null &&
                    RelaisAdaptiveLayoutPolicy.shouldLaunchSeparateCallActivity(RelaisRuntimeState.isSplitLayoutActive, foregroundTracker.isAppInForeground)
                ) {
                    val (label, isUnknown) = resolveCallerUiInfo(snap.peerIdentityHex)
                    launchCallActivity(label, isUnknown)
                }
            }
            CallNotificationAction.SHOW_INCOMING -> if (snap != null) {
                val (label, isUnknown) = resolveCallerUiInfo(snap.peerIdentityHex)
                notificationPresenter.postIncomingCallNotification(label, isUnknown)
            }
            CallNotificationAction.SHOW_ONGOING -> if (snap != null) {
                val (label, _) = resolveCallerUiInfo(snap.peerIdentityHex)
                notificationPresenter.postOngoingCallNotification(label, snap.startedAtMs, isVideo = isCurrentCallVideo(), isRinging = isRinging)
            }
            CallNotificationAction.NONE -> Unit
        }
    }

    fun hangupCall(scope: CoroutineScope) {
        ringer.stopRinging()
        notificationPresenter.cancelCallNotification()
        scope.launch {
            audioPipeline?.stop()
            callEngine?.hangup()
            callEngine?.resetToIdle()
        }
    }

    suspend fun announceTelephony() {
        runCatching { callEngine?.announceTelephony() }
    }

    fun stopImmediate() {
        ringer.stopRinging()
        notificationPresenter.cancelCallNotification()
        monitorJob?.cancel()
        monitorJob = null
        runCatching { audioPipeline?.stop() }
        runCatching { videoBridge?.stopImmediate() }
        callEngine?.onCallCompleted = null
        callEngine = null
        audioPipeline = null
        videoBridge = null
        RelaisRuntimeState.activeCallEngine = null
        RelaisRuntimeState.update { it.copy(activeCallLabel = "", activeCallDestHash = "", activeCallIsUnknown = false) }
    }

    private fun isCurrentCallVideo(): Boolean =
        videoBridge?.snapshot?.value?.let { it.hasHadVideoInSession || it.localVideoEnabled || it.remoteVideoEnabled } == true

    private fun evaluateCallerAllowed(callerIdHex: String): InboundCallDecision {
        val lxmfDest = lxmfDestFromIdentityHex(callerIdHex)
        val contact = contactsDao.getContact(lxmfDest)
            ?: contactsDao.listAllContacts().firstOrNull { it.identityHash.equals(callerIdHex, ignoreCase = true) }
        val verdict = contact?.trustState?.let {
            when (it) {
                ContactTrustState.TRUSTED -> TrustVerdict.TRUSTED
                ContactTrustState.REQUEST_PENDING -> TrustVerdict.REQUEST_PENDING
                ContactTrustState.BLOCKED -> TrustVerdict.BLOCKED
            }
        }
        return InboundTrustPolicy.evaluateIncomingCall(verdict, identityDao.getPrivacySettings())
    }

    private fun resolveCallerUiInfo(callerIdHex: String): Pair<String, Boolean> {
        val lxmfDest = lxmfDestFromIdentityHex(callerIdHex)
        val contact = contactsDao.getContact(lxmfDest)
            ?: contactsDao.listAllContacts().firstOrNull { it.identityHash.equals(callerIdHex, ignoreCase = true) }
        return if (contact != null && contact.trustState == ContactTrustState.TRUSTED) {
            contact.displayName to false
        } else {
            appContext.getString(R.string.calls_unknown_warning) to true
        }
    }

    private fun persistCallRecord(completed: LxstCompletedCall) {
        val peerIdHex = completed.peerIdentityHex.trim().lowercase()
        if (peerIdHex.isBlank()) return
        val lxmfDest = lxmfDestFromIdentityHex(peerIdHex)
        val contact = (if (lxmfDest.isNotBlank()) contactsDao.getContact(lxmfDest) else null)
            ?: contactsDao.listAllContacts().firstOrNull { it.identityHash.equals(peerIdHex, ignoreCase = true) }
        val effectiveDest = lxmfDest.ifBlank { contact?.destHash.orEmpty() }
        val direction = CallHistoryRecordPolicy.resolveDirection(completed.incoming, completed.answered)
        val durSec = CallHistoryRecordPolicy.resolveDurationSec(
            answered = completed.answered,
            answeredAtMs = completed.answeredAtMs,
            endedAtMs = completed.endedAtMs,
        )
        val label = CallHistoryRecordPolicy.resolveDisplayLabel(
            contactName = contact?.displayName,
            lxmfDestHash = effectiveDest,
            peerIdentityHash = peerIdHex,
        )
        networkDao.insertCallHistory(
            CallHistoryRow(
                id = 0L,
                peerDestHash = effectiveDest,
                peerIdentityHash = peerIdHex,
                contactLabel = label,
                direction = direction,
                startedAtMs = completed.startedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
                durationSec = durSec,
                statusReason = completed.reason,
                isRead = CallHistoryRecordPolicy.isInitiallyRead(direction),
                hasVideo = completed.hasVideo,
            ),
        )
        Log.i("RelaisCall", "Persisted call history: dir=$direction peer=${effectiveDest.take(8)} dur=${durSec}s reason=${completed.reason}")
    }

    private fun launchCallActivity(label: String, isUnknown: Boolean) {
        val intent = Intent(appContext, RelaisCallActivity::class.java).apply {
            putExtra(RelaisCallActivity.EXTRA_CALLER_LABEL, label)
            putExtra(RelaisCallActivity.EXTRA_UNKNOWN_CALLER, isUnknown)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        }
        runCatching { appContext.startActivity(intent) }
    }

    private fun lxmfDestFromIdentityHex(identityHex: String): String {
        val idBytes = runCatching { RelaisCryptoPrimitives.hexToBytes(identityHex.trim()) }.getOrNull()
        if (idBytes == null || idBytes.size != 16) return ""
        val nh = RnsDestination.nameHash(LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        return RelaisCryptoPrimitives.toHexLower(RnsDestination.destinationHash(nh, idBytes))
    }
}
