package fr.sakemaer.relais.features.calls.data

import android.view.Surface
import fr.sakemaer.relais.data.db.IdentityAndSettingsDao
import fr.sakemaer.relais.features.calls.domain.VideoCallQualityPolicy
import fr.sakemaer.relais.features.calls.domain.VideoQualityMode
import fr.sakemaer.relais.features.calls.domain.repository.CallControlGateway
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.LxstCallMode
import fr.sakemaer.relais.reticulum.lxst.LxstCallProfile
import fr.sakemaer.relais.reticulum.lxst.video.VideoCallSnapshot
import fr.sakemaer.relais.service.RelaisNodeEngineCoordinator
import fr.sakemaer.relais.service.RelaisRuntimeState
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class RelaisCallControlAdapter(
    private val callCoordinator: RelaisCallCoordinator,
    private val identityDao: IdentityAndSettingsDao,
    private val engineCoordinator: RelaisNodeEngineCoordinator,
) : CallControlGateway {

    override val callSnapshot: StateFlow<LxstCallEngine.CallSnapshot> =
        RelaisRuntimeState.snapshot
            .map { it.callSnapshot }
            .stateIn(
                scope = engineCoordinator.serviceScope,
                started = SharingStarted.Eagerly,
                initialValue = RelaisRuntimeState.snapshot.value.callSnapshot,
            )

    override val videoSnapshot: StateFlow<VideoCallSnapshot> =
        RelaisRuntimeState.snapshot
            .map { it.videoCallSnapshot }
            .stateIn(
                scope = engineCoordinator.serviceScope,
                started = SharingStarted.Eagerly,
                initialValue = RelaisRuntimeState.snapshot.value.videoCallSnapshot,
            )

    override fun readThemeModeCode(): String = identityDao.getThemeMode().code

    override fun isDynamicColorsEnabled(): Boolean = identityDao.isDynamicColorsEnabled()

    override fun answerCall(withVideo: Boolean) {
        callCoordinator.answerCall(engineCoordinator.serviceScope, withVideo = withVideo)
    }

    override fun hangupCall() {
        callCoordinator.hangupCall(engineCoordinator.serviceScope)
    }

    override fun setMuted(muted: Boolean) {
        callCoordinator.audioPipeline?.isMuted?.set(muted)
    }

    override fun setSpeakerphoneActive(active: Boolean) {
        callCoordinator.audioPipeline?.setSpeakerphoneActive(active)
    }

    override fun switchMode(mode: LxstCallMode) {
        engineCoordinator.serviceScope.launch {
            callCoordinator.callEngine?.switchMode(mode)
        }
    }

    override fun setPttTalking(pressed: Boolean) {
        callCoordinator.callEngine?.setPttTalking(pressed)
    }

    override fun switchProfile(profile: LxstCallProfile) {
        engineCoordinator.serviceScope.launch {
            callCoordinator.callEngine?.switchProfile(profile)
        }
    }

    override fun setLocalVideoEnabled(enabled: Boolean) {
        callCoordinator.videoBridge?.setLocalVideoEnabled(enabled)
    }

    override fun switchCamera() {
        callCoordinator.videoBridge?.switchCamera()
    }

    override fun selectVideoQualityMode(mode: VideoQualityMode) {
        callCoordinator.videoBridge?.selectVideoQualityMode(mode)
    }

    override fun readVideoQualityMode(): VideoQualityMode =
        VideoQualityMode.fromCode(identityDao.getSetting(VideoCallQualityPolicy.SETTING_KEY))

    override fun attachRemoteVideoSurface(surface: Any?) {
        callCoordinator.videoBridge?.attachRemoteSurface(surface as? Surface)
    }

    override fun attachLocalPreviewSurface(surface: Any?) {
        callCoordinator.videoBridge?.attachLocalPreviewSurface(surface as? Surface)
    }
}
