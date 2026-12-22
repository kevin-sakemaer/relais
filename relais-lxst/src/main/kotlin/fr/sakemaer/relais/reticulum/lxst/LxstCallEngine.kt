/*
 * Relais app-specific Kotlin lxst.telephony interoperability implementation (:relais-lxst).
 * Based on LXST - Copyright (c) Mark Qvist (unsigned.io), https://github.com/markqvist/LXST
 * Upstream LXST license: CC BY-NC-ND 4.0 (https://creativecommons.org/licenses/by-nc-nd/4.0/)
 * Strictly non-commercial; excluded from CC BY-NC-SA 4.0 derivative/redistribution grants (see relais-lxst/LICENSE).
 */
package fr.sakemaer.relais.reticulum.lxst

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Pure-Kotlin real-time LXST voice call signaling + audio frame engine on `lxst.telephony` (`RnsLink`),
 * wire-compatible with `markqvist/LXST` (Sideband, Columba, `rnphone`) and Relais peers.
 *
 * Enforces the Relais Contact Firewall on incoming calls (`isPeerAllowed`).
 */
class LxstCallEngine(
    private val transport: RnsTransport,
    private val localIdentity: RnsIdentity,
    private val isPeerAllowed: (callerIdentityHashHex: String) -> Boolean,
) {
    enum class CallState { IDLE, OUTGOING_RINGING, INCOMING_RINGING, ACTIVE, ENDED }

    data class CallSnapshot(
        val state: CallState = CallState.IDLE,
        val peerIdentityHex: String = "",
        val startedAtMs: Long = 0L,
        val reason: String = "",
        val statusDetail: String = "",
        val activeProfile: LxstCallProfile = LxstCallProfile.DEFAULT,
        val activeMode: LxstCallMode = LxstCallMode.DEFAULT,
        val isPttTalking: Boolean = false,
    )

    val telephonyDestHash: ByteArray = RnsDestination.destinationHash(
        localIdentity,
        LxstConstants.APP_NAME,
        LxstConstants.ASPECT_TELEPHONY,
    )
    val telephonyDestHex: String = RelaisCryptoPrimitives.toHexLower(telephonyDestHash)

    private val _snapshot = MutableStateFlow(CallSnapshot())
    val snapshot: StateFlow<CallSnapshot> = _snapshot.asStateFlow()
    private val stateLock = Any()

    @Volatile private var activeLink: RnsLink? = null
    @Volatile private var isDialing: Boolean = false
    @Volatile private var outboundEstablished: Boolean = false
    @Volatile private var callStatus: Int = LxstConstants.STATUS_AVAILABLE
    private var callGeneration: Long = 0L
    private var outboundTimeoutJob: Job? = null
    private var activeSession: LxstActiveCallSession? = null
    @Volatile private var lastLocalPathReplyMs: Long = 0L

    @Volatile var onCallCompleted: ((LxstCompletedCall) -> Unit)? = null
    @Volatile var onAudioFrameReceived: ((codecId: Int, frameBytes: ByteArray) -> Unit)? = null
    @Volatile var onAudioProfileChanged: ((LxstCallProfile) -> Unit)? = null
    @Volatile var onTransmitGateChanged: ((allowTx: Boolean) -> Unit)? = null
    @Volatile var defaultProfile: LxstCallProfile = LxstCallProfile.DEFAULT
    @Volatile var defaultMode: LxstCallMode = LxstCallMode.DEFAULT
    @Volatile var onLog: ((String) -> Unit)? = null
    @Volatile var onLinkAttached: ((link: RnsLink, isIncoming: Boolean) -> Unit)? = null
    @Volatile var onOutboundRemoteRinging: ((link: RnsLink) -> Unit)? = null
    @Volatile var onLinkDetached: ((link: RnsLink) -> Unit)? = null
    @Volatile var onChannelMessage: (suspend (link: RnsLink, msg: RnsLink.ChannelMessage) -> Unit)? = null
    @Volatile var audioFrameSender: (suspend (link: RnsLink, wireBytes: ByteArray) -> Boolean)? = null

    fun markSessionHadVideo() = synchronized(stateLock) {
        activeSession?.hadVideo = true
    }

    fun isTransmitAllowed(): Boolean {
        val snap = _snapshot.value
        return LxstSignalingCodec.isTransmitAllowed(snap.activeMode, snap.isPttTalking)
    }
    internal fun emitLog(msg: String) { onLog?.invoke(msg) }
    suspend fun handleLocalPathRequest(interfaceId: String) {
        val now = System.currentTimeMillis()
        if (now - lastLocalPathReplyMs >= 3_000L) {
            lastLocalPathReplyMs = now
            announceTelephony(preferredInterfaceId = interfaceId, pathResponse = true)
        }
    }
    suspend fun announceTelephony(preferredInterfaceId: String? = null, pathResponse: Boolean = false): Boolean =
        LxstTelephonyAnnouncer.announceTelephony(transport, localIdentity, telephonyDestHash, telephonyDestHex, preferredInterfaceId, pathResponse)

    fun prepareOutboundCall(peerIdentityHex: String): Boolean = synchronized(stateLock) {
        if (activeLink != null || isDialing) return false
        val st = _snapshot.value.state
        if (st != CallState.IDLE && st != CallState.ENDED) return false
        callGeneration++
        isDialing = true
        outboundEstablished = false
        callStatus = LxstConstants.STATUS_CALLING
        activeSession = LxstActiveCallSession(peerIdentityHex, incoming = false, startedAtMs = System.currentTimeMillis())
        _snapshot.value = CallSnapshot(state = CallState.OUTGOING_RINGING, peerIdentityHex = peerIdentityHex, statusDetail = "CONNECTING…", activeProfile = defaultProfile, activeMode = defaultMode)
        true
    }

    fun attachIncomingLink(link: RnsLink) =
        LxstInboundAcceptor.attachIncomingLink(this, transport, link, isPeerAllowed)

    suspend fun startOutboundCall(
        peerTelephonyDestHash16: ByteArray, peerIdentityHint: RnsIdentity? = null,
        establishTimeoutMs: Long = 12_000L, signalingTimeoutMs: Long = 15_000L, ringTimeoutMs: Long = 60_000L,
    ): Boolean = LxstOutboundDialer.startOutboundCall(this, transport, peerTelephonyDestHash16, peerIdentityHint, establishTimeoutMs, signalingTimeoutMs, ringTimeoutMs)

    suspend fun answerIncomingCall(): Boolean {
        val link: RnsLink
        val chosenProfile: LxstCallProfile
        val chosenMode: LxstCallMode
        synchronized(stateLock) {
            link = activeLink ?: return false
            if (_snapshot.value.state != CallState.INCOMING_RINGING) return false
            chosenProfile = _snapshot.value.activeProfile
            chosenMode = _snapshot.value.activeMode
        }
        emitLog("Answering incoming call on link ${link.linkIdHex.take(8)} (profile=${chosenProfile.shortLabel}, mode=${chosenMode.shortLabel}) -> TX STATUS_CONNECTING + STATUS_ESTABLISHED")
        val okConnecting = sendSignaling(link, listOf(LxstConstants.STATUS_CONNECTING))
        sendSignaling(link, listOf(LxstConstants.PREFERRED_PROFILE + chosenProfile.id, LxstConstants.PREFERRED_MODE + chosenMode.id))
        val allowTx = synchronized(stateLock) {
            if (activeLink !== link || _snapshot.value.state != CallState.INCOMING_RINGING) return false
            val now = System.currentTimeMillis()
            activeSession?.answeredAtMs = now
            callStatus = LxstConstants.STATUS_ESTABLISHED
            _snapshot.value = _snapshot.value.copy(
                state = CallState.ACTIVE,
                startedAtMs = now,
                statusDetail = "CONNECTED",
                isPttTalking = false,
            )
            isTransmitAllowed()
        }
        onAudioProfileChanged?.invoke(chosenProfile)
        onTransmitGateChanged?.invoke(allowTx)
        return sendSignaling(link, listOf(LxstConstants.STATUS_ESTABLISHED)) || okConnecting
    }

    suspend fun switchProfile(profile: LxstCallProfile) {
        val link: RnsLink?
        val shouldSignal: Boolean
        synchronized(stateLock) {
            val snap = _snapshot.value
            if (snap.activeProfile == profile) return
            _snapshot.value = snap.copy(activeProfile = profile)
            link = activeLink
            shouldSignal = snap.state == CallState.ACTIVE || snap.state == CallState.OUTGOING_RINGING
        }
        emitLog("Switched call profile -> ${profile.shortLabel} (${profile.frameTimeMs}ms, ${profile.bitrateBps}bps)")
        onAudioProfileChanged?.invoke(profile)
        if (link != null && shouldSignal) sendSignaling(link, listOf(LxstConstants.PREFERRED_PROFILE + profile.id))
    }

    suspend fun switchMode(mode: LxstCallMode) {
        val link: RnsLink?
        val shouldSignal: Boolean
        val allowTx: Boolean
        synchronized(stateLock) {
            val snap = _snapshot.value
            if (snap.activeMode == mode) return
            _snapshot.value = snap.copy(activeMode = mode, isPttTalking = false)
            link = activeLink
            shouldSignal = snap.state == CallState.ACTIVE || snap.state == CallState.OUTGOING_RINGING
            allowTx = isTransmitAllowed()
        }
        emitLog("Switched call mode -> ${mode.shortLabel}")
        onTransmitGateChanged?.invoke(allowTx)
        if (link != null && shouldSignal) sendSignaling(link, listOf(LxstConstants.PREFERRED_MODE + mode.id))
    }

    fun setPttTalking(talking: Boolean) {
        synchronized(stateLock) {
            val snap = _snapshot.value
            if (snap.activeMode != LxstCallMode.HALF_DUPLEX || snap.isPttTalking == talking) return
            _snapshot.value = snap.copy(isPttTalking = talking)
        }
        emitLog("PTT tx=$talking")
        onTransmitGateChanged?.invoke(talking)
    }

    suspend fun hangup(reason: String = "HANGUP") {
        val link: RnsLink?
        val wasIncomingRinging: Boolean
        val completed: LxstCompletedCall?
        synchronized(stateLock) {
            callGeneration++
            isDialing = false
            outboundTimeoutJob?.cancel()
            outboundTimeoutJob = null
            link = activeLink
            activeLink = null
            wasIncomingRinging = _snapshot.value.state == CallState.INCOMING_RINGING
            callStatus = LxstConstants.STATUS_AVAILABLE
            _snapshot.value = _snapshot.value.copy(state = CallState.ENDED, reason = reason, statusDetail = reason)
            completed = finishSessionLocked(reason)
        }
        completed?.let { onCallCompleted?.invoke(it) }
        if (link != null) {
            onLinkDetached?.invoke(link)
            if (wasIncomingRinging && link.state == RnsLink.State.ACTIVE) runCatching { sendSignaling(link, listOf(LxstConstants.STATUS_REJECTED)) }
            runCatching { link.close() }
        }
    }

    fun resetToIdle() = synchronized(stateLock) {
        if (activeLink == null && !isDialing) {
            callStatus = LxstConstants.STATUS_AVAILABLE
            _snapshot.value = CallSnapshot(state = CallState.IDLE)
        }
    }

    suspend fun sendAudioFrame(codecId: Int, frameBytes: ByteArray): Boolean {
        val link = activeLink ?: return false
        if (_snapshot.value.state != CallState.ACTIVE || frameBytes.isEmpty() || !isTransmitAllowed()) return false
        val wire = LxstSignalingCodec.encodeAudioFramePacket(codecId, frameBytes)
        return audioFrameSender?.invoke(link, wire) ?: link.sendEncrypted(RnsConstants.CONTEXT_NONE, wire)
    }

    internal fun isLineBusyFor(link: RnsLink): Boolean = synchronized(stateLock) {
        val st = _snapshot.value.state
        isDialing || (activeLink != null && activeLink !== link) || (st != CallState.IDLE && st != CallState.ENDED)
    }

    internal fun tryClaimIncomingCall(link: RnsLink, peerHex: String): Boolean = synchronized(stateLock) {
        val st = _snapshot.value.state
        if (isDialing || (activeLink != null && activeLink !== link) || (st != CallState.IDLE && st != CallState.ENDED)) {
            false
        } else {
            callGeneration++
            activeLink = link
            callStatus = LxstConstants.STATUS_RINGING
            activeSession = LxstActiveCallSession(peerHex, incoming = true, startedAtMs = System.currentTimeMillis())
            _snapshot.value = CallSnapshot(state = CallState.INCOMING_RINGING, peerIdentityHex = peerHex, statusDetail = "INCOMING CALL", activeProfile = defaultProfile, activeMode = defaultMode)
            true
        }
    }.also { if (it) onLinkAttached?.invoke(link, true) }

    internal fun bindLinkCallbacks(link: RnsLink, isIncoming: Boolean, bindClose: Boolean = true) {
        link.onPacket = { context, plaintext ->
            LxstSignalingHandler.handleLxstPacket(this, localIdentity, link, context, plaintext, isIncoming)
        }
        link.onChannelMessage = { msg -> onChannelMessage?.invoke(link, msg) }
        if (!bindClose) return
        link.onClosed = {
            val completed = synchronized(stateLock) {
                if (activeLink === link && _snapshot.value.state != CallState.ENDED && _snapshot.value.state != CallState.IDLE) {
                    val endReason = if (!isIncoming && !outboundEstablished) "UNREACHABLE" else "REMOTE_HANGUP"
                    val endDetail = if (!isIncoming && !outboundEstablished) "UNREACHABLE" else "REMOTE HANGUP"
                    clearActiveLinkLocked(endReason, endDetail)
                } else {
                    if (activeLink === link) clearActiveLinkLocked()
                    null
                }
            }
            onLinkDetached?.invoke(link)
            completed?.let { onCallCompleted?.invoke(it); emitLog("Link ${link.linkIdHex.take(8)} closed -> REMOTE_HANGUP") }
        }
    }

    internal fun beginOrResumeOutboundDial(peerHex: String): Long? = synchronized(stateLock) {
        if (activeLink != null) return null
        val st = _snapshot.value.state
        if (isDialing && st == CallState.OUTGOING_RINGING) {
            outboundEstablished = false
            callGeneration
        } else if (!isDialing && (st == CallState.IDLE || st == CallState.ENDED)) {
            isDialing = true
            outboundEstablished = false
            callStatus = LxstConstants.STATUS_CALLING
            activeSession = LxstActiveCallSession(peerHex, incoming = false, startedAtMs = System.currentTimeMillis())
            _snapshot.value = CallSnapshot(
                state = CallState.OUTGOING_RINGING, peerIdentityHex = peerHex, statusDetail = "CONNECTING…",
                activeProfile = defaultProfile, activeMode = defaultMode,
            )
            ++callGeneration
        } else null
    }

    internal fun isDialGenerationActive(gen: Long): Boolean = synchronized(stateLock) { callGeneration == gen && isDialing }
    internal fun attachOutboundLink(gen: Long, link: RnsLink, bindClose: Boolean = true): Boolean = synchronized(stateLock) {
        if (callGeneration != gen || !isDialing) false else { activeLink = link; bindLinkCallbacks(link, false, bindClose); true }
    }
    internal fun markOutboundLinkEstablished(gen: Long, link: RnsLink): Boolean = synchronized(stateLock) {
        if (callGeneration != gen || activeLink !== link) false else {
            outboundEstablished = true; bindLinkCallbacks(link, false, true)
            if (_snapshot.value.state == CallState.OUTGOING_RINGING && _snapshot.value.statusDetail == "CONNECTING…") _snapshot.value = _snapshot.value.copy(statusDetail = "WAITING FOR LINE…")
            true
        }
    }.also { if (it) onLinkAttached?.invoke(link, false) }
    internal fun failOutboundEstablish(gen: Long, link: RnsLink, peerHex: String) {
        val completed = synchronized(stateLock) {
            if (activeLink === link || callGeneration == gen) {
                if (activeLink === link) activeLink = null
                isDialing = false
                callStatus = LxstConstants.STATUS_AVAILABLE
                if (_snapshot.value.state == CallState.OUTGOING_RINGING) {
                    _snapshot.value = CallSnapshot(state = CallState.ENDED, peerIdentityHex = peerHex, reason = "UNREACHABLE", statusDetail = "UNREACHABLE")
                    finishSessionLocked("UNREACHABLE", peerHex)
                } else null
            } else null
        }
        completed?.let { onCallCompleted?.invoke(it) }
    }
    internal fun isOutboundSignalingTimedOut(gen: Long, link: RnsLink): Boolean = synchronized(stateLock) {
        callGeneration == gen && activeLink === link && callStatus < LxstConstants.STATUS_RINGING
    }
    internal fun isOutboundRingTimedOut(gen: Long, link: RnsLink): Boolean = synchronized(stateLock) {
        callGeneration == gen && activeLink === link && _snapshot.value.state == CallState.OUTGOING_RINGING
    }
    internal fun setOutboundTimeoutJob(job: Job) = synchronized(stateLock) { outboundTimeoutJob?.cancel(); outboundTimeoutJob = job }
    internal fun isActiveLink(link: RnsLink): Boolean = activeLink === link

    internal fun dispatchDecodedAudioFrames(frames: List<Pair<Int, ByteArray>>) {
        if (_snapshot.value.state != CallState.ACTIVE) return
        for ((codecId, body) in frames) onAudioFrameReceived?.invoke(codecId, body)
    }
    internal fun onRemoteAvailable(link: RnsLink) = synchronized(stateLock) {
        if (activeLink === link) { callStatus = LxstConstants.STATUS_AVAILABLE; _snapshot.value = _snapshot.value.copy(statusDetail = "AUTHENTICATING…") }
    }
    internal fun onRemoteRinging(link: RnsLink): Pair<LxstCallProfile, LxstCallMode> = synchronized(stateLock) {
        if (activeLink === link) { callStatus = LxstConstants.STATUS_RINGING; _snapshot.value = _snapshot.value.copy(statusDetail = "RINGING…") }
        _snapshot.value.activeProfile to _snapshot.value.activeMode
    }.also {
        if (activeLink === link) onOutboundRemoteRinging?.invoke(link)
    }
    internal fun onRemoteConnecting(link: RnsLink) = synchronized(stateLock) {
        if (activeLink === link) { callStatus = LxstConstants.STATUS_CONNECTING; _snapshot.value = _snapshot.value.copy(statusDetail = "CONNECTING AUDIO…") }
    }
    internal fun activateOutboundCallOnEstablished(link: RnsLink) {
        val pair = synchronized(stateLock) {
            if (activeLink === link && _snapshot.value.state == CallState.OUTGOING_RINGING) {
                val now = System.currentTimeMillis()
                activeSession?.answeredAtMs = now
                isDialing = false; outboundTimeoutJob?.cancel(); outboundTimeoutJob = null; callStatus = LxstConstants.STATUS_ESTABLISHED
                _snapshot.value = _snapshot.value.copy(state = CallState.ACTIVE, startedAtMs = now, statusDetail = "CONNECTED", isPttTalking = false)
                _snapshot.value.activeProfile to isTransmitAllowed()
            } else null
        } ?: return
        emitLog("RX STATUS_ESTABLISHED -> ACTIVE (profile=${pair.first.shortLabel}, mode=${_snapshot.value.activeMode.shortLabel})")
        onAudioProfileChanged?.invoke(pair.first); onTransmitGateChanged?.invoke(pair.second)
    }
    internal fun applyInboundProfile(link: RnsLink, profile: LxstCallProfile) {
        synchronized(stateLock) { if (activeLink === link) _snapshot.value = _snapshot.value.copy(activeProfile = profile) }
        onAudioProfileChanged?.invoke(profile)
    }
    internal fun applyInboundMode(link: RnsLink, mode: LxstCallMode) {
        val allowTx = synchronized(stateLock) {
            if (activeLink === link) _snapshot.value = _snapshot.value.copy(activeMode = mode, isPttTalking = false)
            isTransmitAllowed()
        }
        onTransmitGateChanged?.invoke(allowTx)
    }
    internal suspend fun terminateFromRemoteSignal(link: RnsLink, reason: String) {
        val (matched, completed) = synchronized(stateLock) {
            if (activeLink !== link) false to null else true to clearActiveLinkLocked(reason, reason)
        }
        completed?.let { onCallCompleted?.invoke(it) }
        if (matched) { onLinkDetached?.invoke(link); runCatching { link.close() } }
    }
    private fun clearActiveLinkLocked(endReason: String? = null, endDetail: String = endReason.orEmpty()): LxstCompletedCall? {
        callGeneration++; activeLink = null; isDialing = false; outboundTimeoutJob?.cancel(); outboundTimeoutJob = null
        callStatus = LxstConstants.STATUS_AVAILABLE
        if (endReason == null) return null
        _snapshot.value = _snapshot.value.copy(state = CallState.ENDED, reason = endReason, statusDetail = endDetail)
        return finishSessionLocked(endReason)
    }
    private fun finishSessionLocked(reason: String, fallbackPeerHex: String = ""): LxstCompletedCall? =
        activeSession?.also { activeSession = null }?.toCompleted(reason, System.currentTimeMillis(), fallbackPeerHex)
    internal fun notifyMissedBusyCall(peerHex: String) {
        val now = System.currentTimeMillis(); if (peerHex.isNotBlank()) onCallCompleted?.invoke(LxstCompletedCall(peerHex, true, false, now, 0L, now, "BUSY"))
    }
    internal suspend fun sendSignaling(link: RnsLink, signals: List<Int>): Boolean =
        link.sendEncrypted(RnsConstants.CONTEXT_NONE, LxstSignalingCodec.encodeSignalingPacket(signals))
}
