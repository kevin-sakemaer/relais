package fr.sakemaer.relais.features.calls.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import android.view.Surface
import fr.sakemaer.relais.data.db.IdentityAndSettingsDao
import fr.sakemaer.relais.features.calls.domain.VideoCallQualityPolicy
import fr.sakemaer.relais.features.calls.domain.VideoCallSessionPolicy
import fr.sakemaer.relais.features.calls.domain.VideoQualityMode
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteClassifier
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.video.LxstVideoSessionController
import fr.sakemaer.relais.reticulum.lxst.video.VideoCallProfile
import fr.sakemaer.relais.reticulum.lxst.video.VideoCallSnapshot
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import fr.sakemaer.relais.reticulum.video.AndroidLxstVideoPipeline
import fr.sakemaer.relais.service.RelaisRuntimeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Bridges [LxstVideoSessionController] with Android's [AndroidLxstVideoPipeline],
 * [VideoCallQualityPolicy] adaptive bitrate control, and `FOREGROUND_SERVICE_CAMERA`.
 */
class RelaisVideoCallBridge(
    private val appContext: Context,
    private val identityDao: IdentityAndSettingsDao,
    private val scope: CoroutineScope,
    private val onCameraNeedChanged: (Boolean) -> Unit,
) {
    private val pipeline: AndroidLxstVideoPipeline = AndroidLxstVideoPipeline(
        context = appContext,
        onEncodedFrame = { frame -> controller.sendEncodedVideoFrame(frame) },
        onRequestRemoteKeyframe = { controller.requestRemoteKeyframe() },
        onCameraError = { err ->
            Log.w(TAG, "Camera error: $err")
            setLocalVideoEnabled(false)
        },
        onLocalGeometryChanged = { w, h, rot -> controller.updateLocalVideoGeometry(w, h, rot) },
        onRemoteVideoSizeChanged = { w, h -> controller.updateRemoteVideoSize(w, h) },
    )

    val controller: LxstVideoSessionController = LxstVideoSessionController(
        localCodecsProvider = { pipeline.supportedCodecs() },
        scope = scope,
    ).apply {
        onLog = { msg -> Log.i(TAG, msg) }
        onRemoteVideoFrame = { frame -> pipeline.onRemoteFrame(frame) }
        onLocalKeyframeRequested = { pipeline.requestLocalKeyframe() }
        onTxCongestionChanged = { congested, _ -> txCongested = congested }
    }

    val snapshot: StateFlow<VideoCallSnapshot> = controller.snapshot

    @Volatile private var selectedMode: VideoQualityMode = VideoQualityMode.fromCode(
        identityDao.getSetting(VideoCallQualityPolicy.SETTING_KEY),
    )
    @Volatile private var activeTransport: RnsTransport? = null
    @Volatile private var activeCallDestHex: String = ""
    @Volatile private var txCongested: Boolean = false
    @Volatile private var lastSendActive: Boolean = false
    @Volatile private var lastCodecId: Int? = null
    @Volatile private var lastProfileSent: VideoCallProfile? = null

    private val pipelineLock = Any()
    private var stateCollectJob: Job? = null
    private var abrJob: Job? = null

    fun attachToEngine(
        engine: LxstCallEngine,
        transport: RnsTransport,
        destResolver: (identityHex: String) -> String = { it },
    ) {
        activeTransport = transport
        engine.onLinkAttached = { link, incoming ->
            if (incoming) {
                val peerHex = engine.snapshot.value.peerIdentityHex
                val destHex = destResolver(peerHex).trim().lowercase()
                activeCallDestHex = destHex
                controller.prepareIncomingCall(peerKnownSupportsVideo = false)
                applyInitialQualityPlan(destHex)
            }
            controller.onLinkAttached(link, incoming)
        }
        engine.onOutboundRemoteRinging = { link ->
            controller.onOutboundRemoteRinging(link)
        }
        engine.onLinkDetached = { link ->
            controller.onLinkDetached(link)
            stopAllMedia()
        }
        engine.onChannelMessage = { link, msg ->
            controller.handleChannelMessage(link, msg)
        }
        engine.audioFrameSender = { link, wire ->
            if (controller.enqueueAudio(wire)) true else link.sendEncrypted(RnsConstants.CONTEXT_NONE, wire)
        }
        controller.onSessionMarkedVideo = { engine.markSessionHadVideo() }

        stateCollectJob?.cancel()
        stateCollectJob = scope.launch {
            launch {
                engine.snapshot.collect { callSnap ->
                    controller.onCallStateChanged(callSnap.state)
                    if (callSnap.state == LxstCallEngine.CallState.IDLE ||
                        callSnap.state == LxstCallEngine.CallState.ENDED
                    ) {
                        stopAllMedia()
                    } else {
                        syncPipelineWithSnapshots(engine)
                    }
                }
            }
            launch {
                controller.snapshot.collect { vidSnap ->
                    RelaisRuntimeState.update { it.copy(videoCallSnapshot = vidSnap) }
                    syncPipelineWithSnapshots(engine)
                }
            }
        }
    }

    fun prepareOutboundCall(destHashHex: String, wantVideo: Boolean, peerSupportsVideo: Boolean) {
        activeCallDestHex = destHashHex.trim().lowercase()
        val hasCam = hasCameraPermission()
        controller.prepareOutboundCall(wantVideo = wantVideo && hasCam, peerKnownSupportsVideo = peerSupportsVideo)
        applyInitialQualityPlan(activeCallDestHex)
    }

    fun prepareIncomingCall(destHashHex: String, peerSupportsVideo: Boolean) {
        activeCallDestHex = destHashHex.trim().lowercase()
        controller.prepareIncomingCall(peerSupportsVideo)
        applyInitialQualityPlan(activeCallDestHex)
    }

    fun answerCall(withVideo: Boolean) {
        val blocked = VideoCallSessionPolicy.isHardVideoBlock(controller.snapshot.value.videoBlockedReason)
        val effective = VideoCallSessionPolicy.resolveAnswerWithVideo(
            userChoseVideo = withVideo,
            hasCameraPermission = hasCameraPermission(),
            isVideoBlocked = blocked,
        )
        controller.answerWithVideo(effective)
        startAbrLoop()
    }

    fun onOutboundCallActivated() {
        startAbrLoop()
    }

    fun setLocalVideoEnabled(enabled: Boolean) {
        val effective = enabled && hasCameraPermission()
        controller.setLocalVideoEnabled(effective)
    }

    fun switchCamera() {
        pipeline.switchCamera()
    }

    fun selectVideoQualityMode(mode: VideoQualityMode) {
        selectedMode = mode
        identityDao.putSetting(VideoCallQualityPolicy.SETTING_KEY, mode.code)
        applyInitialQualityPlan(activeCallDestHex)
    }

    fun attachRemoteSurface(surface: Surface?) {
        pipeline.attachRemoteSurface(surface)
    }

    fun attachLocalPreviewSurface(surface: Surface?) {
        pipeline.attachLocalPreviewSurface(surface)
    }

    fun stopImmediate() {
        stateCollectJob?.cancel()
        stateCollectJob = null
        stopAllMedia()
        RelaisRuntimeState.update { it.copy(videoCallSnapshot = VideoCallSnapshot()) }
    }

    private fun applyInitialQualityPlan(destHex: String) {
        val routeSnap = RelaisRuntimeState.peerRoutes.value[destHex]
        val route = routeSnap?.let { PeerRouteInfo(PeerRouteClassifier.classify(it.interfaceType, it.interfaceId), it.hops) }
        val onlineTypes = RelaisRuntimeState.snapshot.value.interfaceStatuses.filter { it.online }.map { it.type }
        val metric = RelaisRuntimeState.peerLinkMetrics.value[destHex] ?: activeTransport?.linkMetrics?.get(destHex)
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
                val rttMs = controller.liveLinkRttMs() ?: metric?.rttMs ?: 60L
                val dropPressured = controller.consumeTxDropPressure()
                val res = VideoCallQualityPolicy.stepAdaptivePlan(
                    mode = selectedMode,
                    currentProfile = snap.activeProfile,
                    lossPermille = snap.lossPermille,
                    rttMs = rttMs,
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

    private fun syncPipelineWithSnapshots(engine: LxstCallEngine) = synchronized(pipelineLock) {
        val isCallActive = engine.snapshot.value.state == LxstCallEngine.CallState.ACTIVE
        val vid = controller.snapshot.value
        val codec = vid.negotiatedCodec
        val shouldSend = VideoCallSessionPolicy.shouldTransmitCamera(
            isCallActive = isCallActive,
            peerSupportsVideo = vid.peerSupportsVideo && codec != null,
            localVideoEnabled = vid.localVideoEnabled,
            isAudioFallbackActive = vid.isAudioFallbackActive,
            hasCameraPermission = hasCameraPermission(),
        )
        if (shouldSend && codec != null) {
            if (!lastSendActive || lastCodecId != codec.id || lastProfileSent != vid.activeProfile) {
                onCameraNeedChanged(true)
                if (!lastSendActive || lastCodecId != codec.id) {
                    pipeline.startSending(codec, vid.activeProfile)
                } else {
                    pipeline.updateProfile(vid.activeProfile)
                }
                lastSendActive = true
                lastCodecId = codec.id
                lastProfileSent = vid.activeProfile
            }
        } else if (lastSendActive) {
            pipeline.stopSending()
            lastSendActive = false
            onCameraNeedChanged(false)
        }

        if (isCallActive && codec != null && vid.remoteVideoEnabled) {
            pipeline.startReceiving(codec)
        } else if (!isCallActive || !vid.remoteVideoEnabled) {
            pipeline.stopReceiving()
        }
    }

    private fun stopAllMedia() = synchronized(pipelineLock) {
        abrJob?.cancel()
        abrJob = null
        txCongested = false
        lastSendActive = false
        lastCodecId = null
        lastProfileSent = null
        pipeline.stopAll()
        onCameraNeedChanged(false)
    }

    private fun hasCameraPermission(): Boolean =
        appContext.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    companion object {
        private const val TAG = "RelaisVideoCall"
    }
}
