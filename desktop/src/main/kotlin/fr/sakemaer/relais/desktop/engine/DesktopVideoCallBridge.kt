package fr.sakemaer.relais.desktop.engine

import androidx.compose.ui.graphics.ImageBitmap
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.video.DesktopVideoPipeline
import fr.sakemaer.relais.desktop.video.DesktopVpxJni
import fr.sakemaer.relais.desktop.video.DesktopWebcamDevice
import fr.sakemaer.relais.features.calls.domain.VideoCallQualityPolicy
import fr.sakemaer.relais.features.calls.domain.VideoCallSessionPolicy
import fr.sakemaer.relais.features.calls.domain.VideoQualityMode
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.video.LxstVideoSessionController
import fr.sakemaer.relais.reticulum.lxst.video.VideoCallProfile
import fr.sakemaer.relais.reticulum.lxst.video.VideoCallSnapshot
import fr.sakemaer.relais.reticulum.lxst.video.VideoCodec
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import fr.sakemaer.relais.shared.core.SharedInterfaceConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Coordinates [LxstVideoSessionController], [DesktopVideoPipeline], and adaptive
 * bitrate control ([VideoCallQualityPolicy]) for Desktop 1-to-1 video calls.
 */
class DesktopVideoCallBridge(
    private val identityDao: DesktopIdentityNetworkDao,
    private val contactsDao: DesktopContactsGroupsDao,
    private val scope: CoroutineScope,
    private val routeResolver: (String) -> PeerRouteInfo?,
    private val onlineIfacesProvider: () -> List<SharedInterfaceConfig>,
) {
    private val pipeline = DesktopVideoPipeline(
        onEncodedFrame = { frame -> controller.sendEncodedVideoFrame(frame) },
        onRequestRemoteKeyframe = { controller.requestRemoteKeyframe() },
        onCaptureError = { controller.setLocalVideoEnabled(false) },
    )

    val controller: LxstVideoSessionController = LxstVideoSessionController(
        localCodecsProvider = { if (DesktopVpxJni.isAvailable) listOf(VideoCodec.VP8) else emptyList() },
        scope = scope,
    ).apply {
        onRemoteVideoFrame = { frame -> pipeline.onRemoteFrame(frame) }
        onLocalKeyframeRequested = { pipeline.requestLocalKeyframe() }
        onTxCongestionChanged = { congested, _ -> txCongested = congested }
    }

    val snapshot: StateFlow<VideoCallSnapshot> = controller.snapshot
    val localFrame: StateFlow<ImageBitmap?> = pipeline.localPreview
    val remoteFrame: StateFlow<ImageBitmap?> = pipeline.remoteFrame
    val availableWebcams: StateFlow<List<DesktopWebcamDevice>> = pipeline.availableWebcams
    val selectedWebcamId: StateFlow<String?> = pipeline.selectedWebcamId

    @Volatile var selectedMode: VideoQualityMode = VideoQualityMode.fromCode(
        identityDao.getSetting(VideoCallQualityPolicy.SETTING_KEY),
    )
        private set

    @Volatile private var activeTransport: RnsTransport? = null
    @Volatile private var activeCallDestHex: String = ""
    @Volatile private var txCongested: Boolean = false
    @Volatile private var lastSendActive: Boolean = false
    @Volatile private var lastProfileSent: VideoCallProfile? = null

    private val pipelineLock = Any()
    private var stateJob: Job? = null
    private var abrJob: Job? = null

    fun attachToEngine(engine: LxstCallEngine, transport: RnsTransport?) {
        activeTransport = transport
        engine.onLinkAttached = { link, incoming ->
            if (incoming) {
                val destHex = contactsDao.findDestByIdentity(engine.snapshot.value.peerIdentityHex).orEmpty().trim().lowercase()
                activeCallDestHex = destHex
                controller.prepareIncomingCall(peerKnownSupportsVideo = false)
                applyInitialPlan(destHex)
            }
            controller.onLinkAttached(link, incoming)
        }
        engine.onOutboundRemoteRinging = { link -> controller.onOutboundRemoteRinging(link) }
        engine.onLinkDetached = { link ->
            controller.onLinkDetached(link)
            stopAllMedia()
        }
        engine.onChannelMessage = { link, msg -> controller.handleChannelMessage(link, msg) }
        engine.audioFrameSender = { link, wire ->
            if (controller.enqueueAudio(wire)) true else link.sendEncrypted(RnsConstants.CONTEXT_NONE, wire)
        }
        controller.onSessionMarkedVideo = { engine.markSessionHadVideo() }

        stateJob?.cancel()
        stateJob = scope.launch {
            launch {
                engine.snapshot.collect { callSnap ->
                    controller.onCallStateChanged(callSnap.state)
                    if (callSnap.state == LxstCallEngine.CallState.IDLE ||
                        callSnap.state == LxstCallEngine.CallState.ENDED
                    ) {
                        stopAllMedia()
                    } else {
                        syncPipeline(engine)
                    }
                }
            }
            launch {
                controller.snapshot.collect { vidSnap ->
                    pipeline.updateRemoteRotation(vidSnap.remoteRotationDeg)
                    syncPipeline(engine)
                }
            }
        }
    }

    fun prepareOutboundCall(destHashHex: String, wantVideo: Boolean, peerSupportsVideo: Boolean) {
        activeCallDestHex = destHashHex.trim().lowercase()
        pipeline.refreshWebcams()
        controller.prepareOutboundCall(wantVideo = wantVideo && DesktopVpxJni.isAvailable, peerKnownSupportsVideo = peerSupportsVideo)
        applyInitialPlan(activeCallDestHex)
    }

    fun answerCall(withVideo: Boolean) {
        val blocked = VideoCallSessionPolicy.isHardVideoBlock(controller.snapshot.value.videoBlockedReason)
        val effective = VideoCallSessionPolicy.resolveAnswerWithVideo(
            userChoseVideo = withVideo,
            hasCameraPermission = DesktopVpxJni.isAvailable,
            isVideoBlocked = blocked,
        )
        if (effective) pipeline.refreshWebcams()
        controller.answerWithVideo(effective)
        startAbrLoop()
    }

    fun onOutboundCallActivated() {
        startAbrLoop()
    }

    fun toggleLocalVideo() {
        val next = !controller.snapshot.value.localVideoEnabled
        if (next) pipeline.refreshWebcams()
        controller.setLocalVideoEnabled(next && DesktopVpxJni.isAvailable)
    }

    fun selectWebcam(deviceId: String) {
        pipeline.selectWebcam(deviceId)
    }

    fun selectQualityMode(mode: VideoQualityMode) {
        selectedMode = mode
        identityDao.putSetting(VideoCallQualityPolicy.SETTING_KEY, mode.code)
        applyInitialPlan(activeCallDestHex)
    }

    fun stopImmediate() {
        stateJob?.cancel()
        stateJob = null
        stopAllMedia()
    }

    private fun applyInitialPlan(destHex: String) {
        val route = destHex.takeIf { it.isNotBlank() }?.let(routeResolver)
        val onlineTypes = onlineIfacesProvider().filter { it.isOnline }.map { it.type }
        val metric = destHex.takeIf { it.isNotBlank() }?.let { activeTransport?.linkMetrics?.get(it) }
        val plan = VideoCallQualityPolicy.resolveInitialPlan(
            mode = selectedMode,
            peerRoute = route,
            onlineInterfaceTypes = onlineTypes,
            linkMtu = metric?.negotiatedMtu,
            linkRttMs = metric?.rttMs,
        )
        controller.updateActiveProfile(
            profile = plan.profile,
            blockedReason = if (plan.videoAllowed) "" else plan.blockReason.code,
            audioFallback = false,
        )
    }

    private fun startAbrLoop() {
        abrJob?.cancel()
        abrJob = scope.launch(Dispatchers.IO) {
            var stableWin = 0
            var congWin = 0
            while (isActive) {
                delay(1_000L)
                val snap = controller.snapshot.value
                if (snap.negotiatedCodec == null || VideoCallSessionPolicy.isHardVideoBlock(snap.videoBlockedReason)) continue
                val metric = activeTransport?.linkMetrics?.get(activeCallDestHex)
                val dropPressured = controller.consumeTxDropPressure()
                val res = VideoCallQualityPolicy.stepAdaptivePlan(
                    mode = selectedMode,
                    currentProfile = snap.activeProfile,
                    lossPermille = snap.lossPermille,
                    rttMs = controller.liveLinkRttMs() ?: metric?.rttMs ?: 60L,
                    txCongested = txCongested || dropPressured,
                    consecutiveStableWindows = stableWin,
                    consecutiveCongestedWindows = congWin,
                )
                stableWin = res.nextStableWindows
                congWin = res.nextCongestedWindows
                val blockedReason = if (VideoCallSessionPolicy.isHardVideoBlock(snap.videoBlockedReason)) snap.videoBlockedReason else ""
                controller.updateActiveProfile(res.profile, blockedReason, res.audioFallbackActive)
            }
        }
    }

    private fun syncPipeline(engine: LxstCallEngine) = synchronized(pipelineLock) {
        val isCallActive = engine.snapshot.value.state == LxstCallEngine.CallState.ACTIVE
        val vid = controller.snapshot.value
        val codec = vid.negotiatedCodec
        val shouldSend = VideoCallSessionPolicy.shouldTransmitCamera(
            isCallActive = isCallActive,
            peerSupportsVideo = vid.peerSupportsVideo && codec != null,
            localVideoEnabled = vid.localVideoEnabled,
            isAudioFallbackActive = vid.isAudioFallbackActive,
            hasCameraPermission = DesktopVpxJni.isAvailable,
        )
        if (shouldSend && codec != null) {
            if (!lastSendActive || lastProfileSent != vid.activeProfile) {
                if (!lastSendActive) pipeline.startSending(vid.activeProfile) else pipeline.updateProfile(vid.activeProfile)
                lastSendActive = true
                lastProfileSent = vid.activeProfile
            }
        } else if (lastSendActive) {
            pipeline.stopSending()
            lastSendActive = false
        }

        if (!isCallActive || !vid.remoteVideoEnabled) {
            pipeline.stopReceiving()
        }
    }

    private fun stopAllMedia() = synchronized(pipelineLock) {
        abrJob?.cancel()
        abrJob = null
        txCongested = false
        lastSendActive = false
        lastProfileSent = null
        pipeline.stopAll()
    }
}
