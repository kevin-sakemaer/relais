package fr.sakemaer.relais.reticulum.lxst.video

import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.rns.RnsLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Coordinates 1-to-1 video signaling, codec negotiation, dynamic toggle, and RTP transport
 * multiplexed over the active `lxst.telephony` [RnsLink] (`CONTEXT_CHANNEL = 0x0E`).
 *
 * Strictly preserves Sideband/Columba voice compatibility: zero `0x5211` RTP packets are
 * ever sent unless both peers negotiated a common [VideoCodec] AND the call is `ACTIVE`
 * AND the local user explicitly enabled video transmission.
 */
class LxstVideoSessionController(
    private val localCodecsProvider: () -> List<VideoCodec> = { listOf(VideoCodec.VP8) },
    private val transportFactory: () -> VideoMediaTransport = { RnsLinkRtpVideoTransport() },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val _snapshot = MutableStateFlow(VideoCallSnapshot())
    val snapshot: StateFlow<VideoCallSnapshot> = _snapshot.asStateFlow()

    private val lock = Any()
    @Volatile private var activeLink: RnsLink? = null
    @Volatile private var isIncomingLink: Boolean = false
    @Volatile private var isCallActive: Boolean = false
    @Volatile private var lastCallState: LxstCallEngine.CallState = LxstCallEngine.CallState.IDLE
    @Volatile private var txScheduler: PriorityCallTxScheduler? = null
    @Volatile private var mediaTransport: VideoMediaTransport? = null
    @Volatile private var pendingOutboundVideoRequest: Boolean = false
    @Volatile private var peerKnownVideoCapable: Boolean = false
    @Volatile private var offerSentForLink: Boolean = false
    @Volatile private var ringingEarlyLink: RnsLink? = null
    @Volatile private var pendingEarlyControl: Pair<RnsLink, VideoControlMessage>? = null
    @Volatile private var localRotationDeg: Int = 0
    @Volatile private var remoteMaxPayloadBytes: Int = 14_000

    @Volatile var onRemoteVideoFrame: ((EncodedVideoFrame) -> Unit)? = null
    @Volatile var onLocalKeyframeRequested: (() -> Unit)? = null
    @Volatile var onFeedbackReceived: ((VideoFeedbackReport) -> Unit)? = null
    @Volatile var onTxCongestionChanged: ((congested: Boolean, avgSendMs: Long) -> Unit)? = null
    @Volatile var onSessionMarkedVideo: (() -> Unit)? = null
    @Volatile var onLog: ((String) -> Unit)? = null

    fun prepareOutboundCall(wantVideo: Boolean, peerKnownSupportsVideo: Boolean) {
        synchronized(lock) {
            pendingOutboundVideoRequest = wantVideo; peerKnownVideoCapable = peerKnownSupportsVideo
            isCallActive = false; offerSentForLink = false; ringingEarlyLink = null; pendingEarlyControl = null
            _snapshot.value = VideoCallSnapshot(peerSupportsVideo = peerKnownSupportsVideo, localVideoEnabled = wantVideo, hasHadVideoInSession = wantVideo)
        }
    }

    fun prepareIncomingCall(peerKnownSupportsVideo: Boolean) {
        synchronized(lock) {
            pendingOutboundVideoRequest = false; peerKnownVideoCapable = peerKnownSupportsVideo
            isCallActive = false; offerSentForLink = false; ringingEarlyLink = null; pendingEarlyControl = null
            _snapshot.value = VideoCallSnapshot(peerSupportsVideo = peerKnownSupportsVideo)
        }
    }

    fun onLinkAttached(link: RnsLink, isIncoming: Boolean) {
        val sched = PriorityCallTxScheduler(link, parentScope = scope)
        val wantOffer: Boolean
        val earlyCtrl: VideoControlMessage?
        val sendEarlyOffer = synchronized(lock) {
            if (activeLink === link) return
            teardownMediaLocked()
            activeLink = link; isIncomingLink = isIncoming; offerSentForLink = false; txScheduler = sched
            earlyCtrl = pendingEarlyControl?.takeIf { it.first === link }?.second
            pendingEarlyControl = null
            val matchedEarly = !isIncoming && ringingEarlyLink === link && (pendingOutboundVideoRequest || peerKnownVideoCapable)
            ringingEarlyLink = null
            if (matchedEarly) offerSentForLink = true
            matchedEarly
        }
        wantOffer = pendingOutboundVideoRequest
        if (sendEarlyOffer) scope.launch { sendOffer(link, wantOffer) }
        if (earlyCtrl != null) scope.launch { handleControlMessage(link, earlyCtrl) }
    }

    fun onOutboundRemoteRinging(link: RnsLink) {
        val wantOffer: Boolean
        val shouldSend = synchronized(lock) {
            if (activeLink !== link) {
                ringingEarlyLink = link; false
            } else if (isIncomingLink || offerSentForLink) {
                false
            } else if (pendingOutboundVideoRequest || peerKnownVideoCapable) {
                offerSentForLink = true; true
            } else false
        }
        wantOffer = pendingOutboundVideoRequest
        if (shouldSend) scope.launch { sendOffer(link, wantOffer) }
    }

    fun onCallStateChanged(state: LxstCallEngine.CallState) {
        val linkToOffer: RnsLink?
        val wantOffer: Boolean
        synchronized(lock) {
            val prevState = lastCallState
            lastCallState = state
            isCallActive = state == LxstCallEngine.CallState.ACTIVE
            when (state) {
                LxstCallEngine.CallState.INCOMING_RINGING,
                LxstCallEngine.CallState.OUTGOING_RINGING -> {
                    linkToOffer = null
                    wantOffer = false
                }
                LxstCallEngine.CallState.ACTIVE -> {
                    val l = activeLink
                    val shouldProbe = l != null && !offerSentForLink &&
                        (pendingOutboundVideoRequest || _snapshot.value.localVideoEnabled || peerKnownVideoCapable)
                    if (shouldProbe) offerSentForLink = true
                    linkToOffer = if (shouldProbe) l else null
                    wantOffer = pendingOutboundVideoRequest || _snapshot.value.localVideoEnabled
                }
                LxstCallEngine.CallState.IDLE,
                LxstCallEngine.CallState.ENDED -> {
                    val wasInCall = prevState != LxstCallEngine.CallState.IDLE &&
                        prevState != LxstCallEngine.CallState.ENDED
                    if (wasInCall || activeLink != null) {
                        teardownMediaLocked()
                        activeLink = null
                        ringingEarlyLink = null
                        pendingEarlyControl = null
                        pendingOutboundVideoRequest = false
                        _snapshot.value = VideoCallSnapshot()
                    }
                    return
                }
            }
        }
        if (linkToOffer != null) {
            scope.launch { sendOffer(linkToOffer, wantOffer) }
        }
    }

    fun onLinkDetached(link: RnsLink) {
        synchronized(lock) {
            if (ringingEarlyLink === link) ringingEarlyLink = null
            if (pendingEarlyControl?.first === link) pendingEarlyControl = null
            if (activeLink !== link) return
            teardownMediaLocked()
            activeLink = null
            isCallActive = false
            lastCallState = LxstCallEngine.CallState.IDLE
            pendingOutboundVideoRequest = false
            _snapshot.value = VideoCallSnapshot()
        }
    }

    fun enqueueAudio(wireBytes: ByteArray): Boolean =
        txScheduler?.enqueueAudio(wireBytes) ?: false

    fun answerWithVideo(withVideo: Boolean, rotationDeg: Int? = null) {
        val link: RnsLink?; val codec: VideoCodec?; val profile: VideoCallProfile; val remoteOffered: Boolean
        synchronized(lock) {
            if (rotationDeg != null) localRotationDeg = ((rotationDeg % 360) + 360) % 360
            isCallActive = true
            _snapshot.update { cur ->
                cur.copy(localVideoEnabled = withVideo && cur.videoBlockedReason.isEmpty(), hasHadVideoInSession = cur.hasHadVideoInSession || withVideo)
            }
            link = activeLink; codec = _snapshot.value.negotiatedCodec
            profile = _snapshot.value.activeProfile; remoteOffered = _snapshot.value.peerSupportsVideo
        }
        if (withVideo) onSessionMarkedVideo?.invoke()
        if (link != null && remoteOffered && codec != null) {
            ensureMediaTransportStarted(link, codec)
            scope.launch {
                sendControl(link, VideoControlMessage.Answer(codec, VideoTransportKind.RNS_LINK_RTP, withVideo, profile.id))
                sendState(link)
            }
        } else if (link != null && withVideo && !offerSentForLink) {
            offerSentForLink = true
            scope.launch { sendOffer(link, initialVideoRequested = true) }
        }
    }

    fun setLocalVideoEnabled(enabled: Boolean, rotationDeg: Int = localRotationDeg) {
        val link: RnsLink?; val needOffer: Boolean; val codec: VideoCodec?
        synchronized(lock) {
            localRotationDeg = rotationDeg
            val blocked = _snapshot.value.videoBlockedReason.isNotEmpty()
            val effective = enabled && !blocked && !_snapshot.value.isAudioFallbackActive
            _snapshot.update { it.copy(localVideoEnabled = effective, hasHadVideoInSession = it.hasHadVideoInSession || effective) }
            link = activeLink; codec = _snapshot.value.negotiatedCodec
            needOffer = effective && link != null && codec == null && !offerSentForLink
            if (needOffer) offerSentForLink = true
        }
        if (enabled) onSessionMarkedVideo?.invoke()
        val l = link ?: return
        if (needOffer) scope.launch { sendOffer(l, initialVideoRequested = true) }
        else if (codec != null) {
            if (enabled) ensureMediaTransportStarted(l, codec)
            scope.launch { sendState(l) }
        }
    }

    fun updateActiveProfile(profile: VideoCallProfile, blockedReason: String = "", audioFallback: Boolean = false) {
        val link: RnsLink?; val changed: Boolean
        synchronized(lock) {
            val prev = _snapshot.value
            val forcedOff = blockedReason.isNotEmpty() || audioFallback
            val nextLocal = if (forcedOff) false else prev.localVideoEnabled
            changed = prev.activeProfile != profile || prev.videoBlockedReason != blockedReason ||
                prev.isAudioFallbackActive != audioFallback || prev.localVideoEnabled != nextLocal
            _snapshot.value = prev.copy(activeProfile = profile, videoBlockedReason = blockedReason, isAudioFallbackActive = audioFallback, localVideoEnabled = nextLocal)
            link = activeLink
        }
        if (changed && link != null && isCallActive && _snapshot.value.negotiatedCodec != null) {
            scope.launch { sendState(link) }
        }
    }

    fun updateLocalVideoGeometry(width: Int, height: Int, rotationDeg: Int) {
        val normRot = ((rotationDeg % 360) + 360) % 360
        val link: RnsLink?
        val rotChanged: Boolean
        synchronized(lock) {
            rotChanged = localRotationDeg != normRot
            localRotationDeg = normRot
            _snapshot.update { it.copy(localVideoWidth = width.coerceAtLeast(0), localVideoHeight = height.coerceAtLeast(0)) }
            link = activeLink
        }
        if (rotChanged && link != null && isCallActive && _snapshot.value.negotiatedCodec != null && _snapshot.value.localVideoEnabled) {
            scope.launch { sendState(link) }
        }
    }

    fun updateRemoteVideoSize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        _snapshot.update { cur ->
            if (cur.remoteVideoWidth == width && cur.remoteVideoHeight == height) cur
            else cur.copy(remoteVideoWidth = width, remoteVideoHeight = height)
        }
    }

    fun liveLinkRttMs(): Long? =
        activeLink?.rttSeconds?.takeIf { it > 0.0 }?.let { (it * 1000.0).toLong().coerceIn(1L, 60_000L) }

    fun sendEncodedVideoFrame(frame: EncodedVideoFrame): Boolean {
        val snap = _snapshot.value
        if (!isCallActive || !snap.localVideoEnabled || snap.isAudioFallbackActive) return false
        val negotiated = snap.negotiatedCodec ?: return false
        if (frame.codec != negotiated) return false
        val transport = mediaTransport ?: return false
        return transport.sendFrame(frame)
    }

    fun requestRemoteKeyframe() {
        val link = activeLink ?: return
        val transport = mediaTransport ?: return
        val rttMs = ((link.rttSeconds) * 1000.0).toInt().coerceIn(0, 60_000)
        transport.sendFeedback(VideoFeedbackReport(requestKeyFrame = true, lossPermille = _snapshot.value.lossPermille, receiverRttMs = rttMs, suggestedBitrateKbps = _snapshot.value.activeProfile.bitrateBps / 1000, lastAudioTsMs = 0L))
    }

    suspend fun handleChannelMessage(link: RnsLink, msg: RnsLink.ChannelMessage) {
        val currentActive = activeLink
        if (currentActive !== link) {
            if (currentActive == null && msg.msgType == VideoProtocolConstants.MSG_VIDEO_CONTROL) {
                VideoControlCodec.decodeControl(msg.payload)?.let { pendingEarlyControl = link to it }
            }
            return
        }
        when (msg.msgType) {
            VideoProtocolConstants.MSG_VIDEO_CONTROL -> {
                val ctrl = VideoControlCodec.decodeControl(msg.payload) ?: return
                handleControlMessage(link, ctrl)
            }
            VideoProtocolConstants.MSG_VIDEO_RTP,
            VideoProtocolConstants.MSG_VIDEO_FEEDBACK -> {
                mediaTransport?.onInboundChannelMessage(msg)
            }
        }
    }

    private suspend fun handleControlMessage(link: RnsLink, msg: VideoControlMessage) {
        when (msg) {
            is VideoControlMessage.Offer -> {
                val chosen = selectCommonCodec(localCodecsProvider(), msg.codecs)
                val maxPay = minOf(msg.maxPayloadBytes, RnsLinkRtpVideoTransport.computeMaxRtpPacketBytes(link))
                synchronized(lock) {
                    remoteMaxPayloadBytes = maxPay
                    _snapshot.update { it.copy(peerSupportsVideo = chosen != null, negotiatedCodec = chosen, remoteRequestedVideoOnRing = msg.initialVideoRequested, hasHadVideoInSession = it.hasHadVideoInSession || msg.initialVideoRequested) }
                }
                if (msg.initialVideoRequested) onSessionMarkedVideo?.invoke()
                onLog?.invoke("RX VIDEO_OFFER codecs=${msg.codecs.map { it.label }} req=${msg.initialVideoRequested} -> selected=${chosen?.label}")
                if (chosen != null) {
                    ensureMediaTransportStarted(link, chosen)
                    if (isCallActive) sendControl(link, VideoControlMessage.Answer(chosen, VideoTransportKind.RNS_LINK_RTP, _snapshot.value.localVideoEnabled, _snapshot.value.activeProfile.id))
                }
            }
            is VideoControlMessage.Answer -> {
                val validCodec = msg.selectedCodec?.takeIf { it in localCodecsProvider() }
                synchronized(lock) {
                    _snapshot.update { it.copy(peerSupportsVideo = validCodec != null, negotiatedCodec = validCodec, remoteVideoEnabled = msg.videoAccepted && validCodec != null, hasHadVideoInSession = it.hasHadVideoInSession || msg.videoAccepted) }
                }
                if (msg.videoAccepted) onSessionMarkedVideo?.invoke()
                onLog?.invoke("RX VIDEO_ANSWER codec=${validCodec?.label} accepted=${msg.videoAccepted}")
                if (validCodec != null) {
                    ensureMediaTransportStarted(link, validCodec)
                    if (isCallActive && _snapshot.value.localVideoEnabled) { sendState(link); onLocalKeyframeRequested?.invoke() }
                }
            }
            is VideoControlMessage.State -> {
                synchronized(lock) {
                    _snapshot.update { it.copy(remoteVideoEnabled = msg.sendingVideo && !msg.cameraMuted, remoteRotationDeg = msg.rotationDeg, hasHadVideoInSession = it.hasHadVideoInSession || msg.sendingVideo) }
                }
                if (msg.sendingVideo) onSessionMarkedVideo?.invoke()
            }
            is VideoControlMessage.TransportSignal -> Unit
        }
    }

    private fun ensureMediaTransportStarted(link: RnsLink, codec: VideoCodec) {
        val sched = txScheduler ?: return
        if (mediaTransport != null) return
        val maxPay = minOf(remoteMaxPayloadBytes, RnsLinkRtpVideoTransport.computeMaxRtpPacketBytes(link))
        val t = transportFactory().apply {
            onFrameReceived = { frame -> onRemoteVideoFrame?.invoke(frame) }
            onFeedbackReceived = { report ->
                _snapshot.update { it.copy(lossPermille = report.lossPermille) }
                if (report.requestKeyFrame) onLocalKeyframeRequested?.invoke()
                onFeedbackReceived?.invoke(report)
            }
            onTxCongestionChanged = { congested, avgMs -> onTxCongestionChanged?.invoke(congested, avgMs) }
            if (this is RnsLinkRtpVideoTransport) {
                onLocalKeyframeNeeded = { onLocalKeyframeRequested?.invoke() }
            }
            start(link, codec, maxPay, sched)
        }
        mediaTransport = t
    }

    private suspend fun sendOffer(link: RnsLink, initialVideoRequested: Boolean) {
        val maxPay = RnsLinkRtpVideoTransport.computeMaxRtpPacketBytes(link)
        sendControl(link, VideoControlMessage.Offer(localCodecsProvider(), listOf(VideoTransportKind.RNS_LINK_RTP), initialVideoRequested, _snapshot.value.activeProfile.id, maxPay))
    }

    private suspend fun sendState(link: RnsLink) {
        val snap = _snapshot.value
        sendControl(link, VideoControlMessage.State(snap.localVideoEnabled && isCallActive, !snap.localVideoEnabled, localRotationDeg, snap.activeProfile.id))
    }

    private suspend fun sendControl(link: RnsLink, msg: VideoControlMessage): Boolean {
        if (link.state != RnsLink.State.ACTIVE) return false
        return link.sendChannelMessage(VideoProtocolConstants.MSG_VIDEO_CONTROL, VideoControlCodec.encodeControl(msg))
    }

    private fun teardownMediaLocked() {
        mediaTransport?.stop()
        mediaTransport = null
        txScheduler?.stop()
        txScheduler = null
    }

    companion object {
        fun selectCommonCodec(local: List<VideoCodec>, remote: List<VideoCodec>): VideoCodec? {
            if (VideoCodec.H264 in local && VideoCodec.H264 in remote) return VideoCodec.H264
            if (VideoCodec.VP8 in local && VideoCodec.VP8 in remote) return VideoCodec.VP8
            return null
        }
    }
}
