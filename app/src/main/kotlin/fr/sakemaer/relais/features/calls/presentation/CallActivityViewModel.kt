package fr.sakemaer.relais.features.calls.presentation

import androidx.lifecycle.ViewModel
import fr.sakemaer.relais.features.calls.domain.VideoQualityMode
import fr.sakemaer.relais.features.calls.domain.repository.CallControlGateway
import fr.sakemaer.relais.features.onboarding.domain.repository.PermissionStatusReader
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.LxstCallMode
import fr.sakemaer.relais.reticulum.lxst.LxstCallProfile
import fr.sakemaer.relais.reticulum.lxst.video.VideoCallSnapshot
import kotlinx.coroutines.flow.StateFlow

class CallActivityViewModel(
    private val callGateway: CallControlGateway,
    private val permissionStatusReader: PermissionStatusReader,
) : ViewModel() {

    val callSnapshot: StateFlow<LxstCallEngine.CallSnapshot> = callGateway.callSnapshot
    val videoSnapshot: StateFlow<VideoCallSnapshot> = callGateway.videoSnapshot

    fun themeModeCode(): String = callGateway.readThemeModeCode()

    fun isDynamicColorsEnabled(): Boolean = callGateway.isDynamicColorsEnabled()

    fun hasBluetoothConnectPermission(): Boolean = permissionStatusReader.hasBluetoothConnectPermission()

    fun answerCall(withVideo: Boolean = false) = callGateway.answerCall(withVideo)

    fun hangupCall() = callGateway.hangupCall()

    fun setMuted(muted: Boolean) = callGateway.setMuted(muted)

    fun setSpeakerphoneActive(active: Boolean) = callGateway.setSpeakerphoneActive(active)

    fun switchMode(mode: LxstCallMode) = callGateway.switchMode(mode)

    fun setPttTalking(pressed: Boolean) = callGateway.setPttTalking(pressed)

    fun switchProfile(profile: LxstCallProfile) = callGateway.switchProfile(profile)

    fun setLocalVideoEnabled(enabled: Boolean) = callGateway.setLocalVideoEnabled(enabled)

    fun switchCamera() = callGateway.switchCamera()

    fun selectVideoQualityMode(mode: VideoQualityMode) = callGateway.selectVideoQualityMode(mode)

    fun readVideoQualityMode(): VideoQualityMode = callGateway.readVideoQualityMode()

    fun attachRemoteVideoSurface(surface: Any?) = callGateway.attachRemoteVideoSurface(surface)

    fun attachLocalPreviewSurface(surface: Any?) = callGateway.attachLocalPreviewSurface(surface)
}
