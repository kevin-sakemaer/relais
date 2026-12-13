package fr.sakemaer.relais.features.calls.domain.repository

import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.LxstCallMode
import fr.sakemaer.relais.reticulum.lxst.LxstCallProfile
import kotlinx.coroutines.flow.StateFlow

interface CallControlGateway {
    val callSnapshot: StateFlow<LxstCallEngine.CallSnapshot>
    fun readThemeModeCode(): String
    fun isDynamicColorsEnabled(): Boolean
    fun answerCall()
    fun hangupCall()
    fun setMuted(muted: Boolean)
    fun switchMode(mode: LxstCallMode)
    fun setPttTalking(pressed: Boolean)
    fun switchProfile(profile: LxstCallProfile)
}
