package fr.sakemaer.relais.features.calls.data

import fr.sakemaer.relais.data.db.IdentityAndSettingsDao
import fr.sakemaer.relais.features.calls.domain.repository.CallControlGateway
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.LxstCallMode
import fr.sakemaer.relais.reticulum.lxst.LxstCallProfile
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

    override fun readThemeModeCode(): String = identityDao.getThemeMode().code

    override fun isDynamicColorsEnabled(): Boolean = identityDao.isDynamicColorsEnabled()

    override fun answerCall() {
        callCoordinator.answerCall(engineCoordinator.serviceScope)
    }

    override fun hangupCall() {
        callCoordinator.hangupCall(engineCoordinator.serviceScope)
    }

    override fun setMuted(muted: Boolean) {
        callCoordinator.audioPipeline?.isMuted?.set(muted)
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
}
