package fr.sakemaer.relais.desktop.engine

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.desktop.audio.DesktopAudioPipeline
import fr.sakemaer.relais.desktop.audio.DesktopCallRinger
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.platform.DesktopPlatformActions
import fr.sakemaer.relais.features.calls.domain.CallHistoryRecordPolicy
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.LxstCallMode
import fr.sakemaer.relais.reticulum.lxst.LxstCallProfile
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import fr.sakemaer.relais.shared.ui.shell.SharedLayoutPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Single owner for Desktop LXST call lifecycle: audio start strictly on ACTIVE,
 * sequential ordered TX frame delivery, incoming ringtone/notification/attention,
 * and post-ENDED idle reset.
 */
internal class DesktopCallCoordinator(
    private val identityDao: DesktopIdentityNetworkDao,
    private val contactsDao: DesktopContactsGroupsDao,
    private val audio: DesktopAudioPipeline,
    private val platform: DesktopPlatformActions,
    private val ringer: DesktopCallRinger = DesktopCallRinger(),
) {
    private var callCollectJob: Job? = null
    private var txJob: Job? = null
    private var resetIdleJob: Job? = null
    private var txChannel: Channel<Pair<Int, ByteArray>>? = null

    var onRequestWindowAttention: (() -> Unit)? = null

    fun createCallEngine(
        transport: RnsTransport,
        identity: fr.sakemaer.relais.reticulum.crypto.RnsIdentity,
        onStateUpdated: () -> Unit,
    ): LxstCallEngine = LxstCallEngine(transport, identity) { callerIdHex ->
        if (identityDao.getSetting("allow_unknown_calls") == "1") true
        else {
            val d = contactsDao.findDestByIdentity(callerIdHex)
            d != null && contactsDao.getContact(d)?.isTrusted == true
        }
    }.apply {
        defaultProfile = LxstCallProfile.fromId(
            identityDao.getSetting("default_call_profile")?.toIntOrNull() ?: LxstCallProfile.DEFAULT.id,
        ) ?: LxstCallProfile.DEFAULT
        onAudioFrameReceived = { cid, bytes -> audio.onRemoteAudioFrame(cid, bytes) }
        onAudioProfileChanged = { prof -> audio.switchProfile(prof) }
        onTransmitGateChanged = { allow -> audio.setTransmitAllowed(allow) }
        onCallCompleted = { done ->
            stopAudioAndTx()
            ringer.stop()
            val dest = contactsDao.findDestByIdentity(done.peerIdentityHex).orEmpty()
            val contactName = dest.takeIf { it.isNotBlank() }?.let { contactsDao.getContact(it)?.displayName }
            val lbl = CallHistoryRecordPolicy.resolveDisplayLabel(contactName, dest, done.peerIdentityHex)
            val durSec = CallHistoryRecordPolicy.resolveDurationSec(done.answered, done.answeredAtMs, done.endedAtMs)
            val dir = CallHistoryRecordPolicy.resolveDirection(done.incoming, done.answered)
            val isRead = CallHistoryRecordPolicy.isInitiallyRead(dir)
            identityDao.insertCall(dest, done.peerIdentityHex, lbl, dir, done.startedAtMs, durSec, done.reason, isRead)
            onStateUpdated()
        }
    }

    fun observeCallEngine(
        scope: CoroutineScope,
        callEngine: LxstCallEngine?,
        onCallDetailVisibilityChanged: (Boolean) -> Unit,
        onResetMute: () -> Unit,
        onRefresh: () -> Unit,
    ) {
        callCollectJob?.cancel()
        if (callEngine == null) return
        callCollectJob = scope.launch {
            var prevState = LxstCallEngine.CallState.IDLE
            var activeAudioStarted = false
            callEngine.snapshot.collect { snap ->
                try {
                    val state = snap.state
                    val ongoingNow = SharedLayoutPolicy.isCallOngoing(state)
                    val ongoingBefore = SharedLayoutPolicy.isCallOngoing(prevState)
                    if (ongoingNow && !ongoingBefore) {
                        onCallDetailVisibilityChanged(true)
                    } else if (!ongoingNow) {
                        onCallDetailVisibilityChanged(false)
                    }

                    if (state == LxstCallEngine.CallState.INCOMING_RINGING && prevState != LxstCallEngine.CallState.INCOMING_RINGING) {
                        resetIdleJob?.cancel()
                        ringer.start()
                        val callerLabel = resolveCallerLabel(snap.peerIdentityHex)
                        platform.notifyIncomingCall(callerLabel)
                        runCatching { onRequestWindowAttention?.invoke() }
                    } else if (state != LxstCallEngine.CallState.INCOMING_RINGING && prevState == LxstCallEngine.CallState.INCOMING_RINGING) {
                        ringer.stop()
                    }

                    if (state == LxstCallEngine.CallState.ACTIVE && !activeAudioStarted) {
                        activeAudioStarted = true
                        resetIdleJob?.cancel()
                        onResetMute()
                        audio.setMuted(false)
                        audio.setTransmitAllowed(callEngine.isTransmitAllowed())
                        startAudioWithOrderedTx(scope, callEngine, snap.activeProfile)
                    } else if (state != LxstCallEngine.CallState.ACTIVE && activeAudioStarted) {
                        activeAudioStarted = false
                        stopAudioAndTx()
                    }

                    if (state == LxstCallEngine.CallState.ENDED && prevState != LxstCallEngine.CallState.ENDED) {
                        ringer.stop()
                        stopAudioAndTx()
                        resetIdleJob?.cancel()
                        resetIdleJob = scope.launch {
                            delay(2_500L)
                            callEngine.resetToIdle()
                        }
                    } else if (state == LxstCallEngine.CallState.IDLE) {
                        ringer.stop()
                    }

                    prevState = state
                    onRefresh()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun startAudioWithOrderedTx(
        scope: CoroutineScope,
        engine: LxstCallEngine,
        profile: LxstCallProfile,
    ) {
        stopAudioAndTx()
        val ch = Channel<Pair<Int, ByteArray>>(capacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        txChannel = ch
        txJob = scope.launch {
            for ((cid, bytes) in ch) {
                runCatching { engine.sendAudioFrame(cid, bytes) }
            }
        }
        audio.startCallAudio(profile) { cid, bytes -> ch.trySend(cid to bytes) }
    }

    private fun stopAudioAndTx() {
        audio.stopCallAudio()
        txChannel?.close()
        txChannel = null
        txJob?.cancel()
        txJob = null
    }

    fun startCall(
        scope: CoroutineScope,
        callEngine: LxstCallEngine?,
        transport: RnsTransport?,
        destHash: String,
        onStateUpdated: (() -> Unit)?,
    ) {
        val eng = callEngine ?: return
        val t = transport ?: return
        val contact = contactsDao.getContact(destHash) ?: return
        val idHex = contact.identityHash.takeIf { it.length == 32 } ?: return
        val idBytes = RelaisCryptoPrimitives.hexToBytes(idHex)
        val destBytes = RnsDestination.destinationHash(RnsDestination.nameHash("lxst", "telephony"), idBytes)
        if (!eng.prepareOutboundCall(idHex)) return
        scope.launch { eng.startOutboundCall(destBytes, t.pathTable.recallIdentity(RelaisCryptoPrimitives.hexToBytes(destHash))) }
        onStateUpdated?.invoke()
    }

    fun answerCall(scope: CoroutineScope, callEngine: LxstCallEngine?) {
        val eng = callEngine ?: return
        ringer.stop()
        scope.launch { eng.answerIncomingCall() }
    }

    fun hangupCall(scope: CoroutineScope, callEngine: LxstCallEngine?) {
        ringer.stop()
        stopAudioAndTx()
        scope.launch { callEngine?.hangup() }
    }

    fun togglePttMode(scope: CoroutineScope, callEngine: LxstCallEngine?) {
        val e = callEngine ?: return
        val next = if (e.snapshot.value.activeMode == LxstCallMode.HALF_DUPLEX) {
            LxstCallMode.FULL_DUPLEX
        } else {
            LxstCallMode.HALF_DUPLEX
        }
        scope.launch { e.switchMode(next) }
    }

    fun shutdown() {
        callCollectJob?.cancel()
        callCollectJob = null
        resetIdleJob?.cancel()
        resetIdleJob = null
        ringer.stop()
        stopAudioAndTx()
    }

    private fun resolveCallerLabel(peerIdentityHex: String): String {
        val dest = contactsDao.findDestByIdentity(peerIdentityHex).orEmpty()
        val contactName = dest.takeIf { it.isNotBlank() }?.let { contactsDao.getContact(it)?.displayName }
        return CallHistoryRecordPolicy.resolveDisplayLabel(contactName, dest, peerIdentityHex)
    }
}
