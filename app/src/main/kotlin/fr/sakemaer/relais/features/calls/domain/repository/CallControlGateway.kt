package fr.sakemaer.relais.features.calls.domain.repository

import fr.sakemaer.relais.features.calls.domain.VideoQualityMode
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.LxstCallMode
import fr.sakemaer.relais.reticulum.lxst.LxstCallProfile
import fr.sakemaer.relais.reticulum.lxst.video.VideoCallSnapshot
import kotlinx.coroutines.flow.StateFlow

interface CallControlGateway {
    val callSnapshot: StateFlow<LxstCallEngine.CallSnapshot>
    val videoSnapshot: StateFlow<VideoCallSnapshot>
    fun readThemeModeCode(): String
    fun isDynamicColorsEnabled(): Boolean
    fun answerCall(withVideo: Boolean)
    fun hangupCall()
    fun setMuted(muted: Boolean)
    fun setSpeakerphoneActive(active: Boolean)
    fun switchMode(mode: LxstCallMode)
    fun setPttTalking(pressed: Boolean)
    fun switchProfile(profile: LxstCallProfile)
    fun setLocalVideoEnabled(enabled: Boolean)
    fun switchCamera()
    fun selectVideoQualityMode(mode: VideoQualityMode)
    fun readVideoQualityMode(): VideoQualityMode
    fun attachRemoteVideoSurface(surface: Any?)
    fun attachLocalPreviewSurface(surface: Any?)
}
