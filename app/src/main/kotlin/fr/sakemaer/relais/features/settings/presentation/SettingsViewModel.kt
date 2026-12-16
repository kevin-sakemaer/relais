package fr.sakemaer.relais.features.settings.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.features.contacts.domain.model.ContactTrustLevel
import fr.sakemaer.relais.features.location.domain.model.LiveLocationInterval
import fr.sakemaer.relais.features.media.domain.MediaQualityMode
import fr.sakemaer.relais.features.media.domain.MediaQualityPolicy
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.features.settings.domain.model.AppSettingsSnapshot
import fr.sakemaer.relais.features.settings.domain.repository.ApkShareGateway
import fr.sakemaer.relais.features.settings.domain.repository.ProfileNetworkQueryPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsViewModel(
    private val profileRepo: ProfileNetworkQueryPort,
    private val apkShareGateway: ApkShareGateway,
) : ViewModel() {

    val settings: StateFlow<AppSettingsSnapshot> = profileRepo.observeSettings()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = DEFAULT_SETTINGS,
        )

    val blockedContacts: StateFlow<List<ContactModel>> =
        profileRepo.observeContactsByTrust(ContactTrustLevel.BLOCKED)
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

    fun updateDisplayName(newName: String) {
        viewModelScope.launch { profileRepo.updateDisplayName(newName) }
    }

    fun setThemeMode(modeCode: String) {
        viewModelScope.launch { profileRepo.setThemeMode(modeCode) }
    }

    fun setDynamicColorsEnabled(enabled: Boolean) {
        viewModelScope.launch { profileRepo.setDynamicColorsEnabled(enabled) }
    }

    val hasEnabledLoraInterface: StateFlow<Boolean> = profileRepo.observeInterfaces()
        .map { list -> list.any { it.enabled && MediaQualityPolicy.isLoraInterfaceType(it.type, it.id) } }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = false,
        )

    fun setMediaQualityMode(mode: MediaQualityMode, disableLoraIfNeeded: Boolean = false) {
        viewModelScope.launch { profileRepo.setMediaQualityMode(mode, disableLoraIfNeeded) }
    }

    fun setLiveLocationInterval(interval: LiveLocationInterval) {
        viewModelScope.launch { profileRepo.setLiveLocationInterval(interval) }
    }

    fun setAllowUnknownMessages(allowed: Boolean) {
        viewModelScope.launch { profileRepo.setAllowUnknownMessages(allowed) }
    }

    fun setAllowUnknownCalls(allowed: Boolean) {
        viewModelScope.launch { profileRepo.setAllowUnknownCalls(allowed) }
    }

    fun setTypingIndicatorsEnabled(enabled: Boolean) {
        viewModelScope.launch { profileRepo.setTypingIndicatorsEnabled(enabled) }
    }

    fun setEcoEnergyMode(eco: Boolean) {
        viewModelScope.launch { profileRepo.setEcoEnergyMode(eco) }
    }

    fun unblockContact(destHash: String) {
        viewModelScope.launch { profileRepo.unblockContact(destHash) }
    }

    suspend fun shareInstalledApk(): Boolean = withContext(Dispatchers.IO) {
        apkShareGateway.shareInstalledApk()
    }

    suspend fun sendInstalledApkToContact(destHash: String): Boolean = withContext(Dispatchers.IO) {
        apkShareGateway.sendInstalledApkToContact(destHash)
    }

    companion object {
        private val DEFAULT_SETTINGS = AppSettingsSnapshot(
            displayName = "Relais",
            lxmfDestHash = "",
            identityHash = "",
            publicKeyHex = "",
            onboardingDone = true,
            themeModeCode = "system",
            dynamicColors = true,
            liveLocationInterval = LiveLocationInterval.ONE_MIN,
            mediaQualityMode = MediaQualityMode.AUTO,
            privacySettings = PrivacySettings(),
            ecoEnergyMode = false,
            propagationMode = "auto",
            propagationNode = "",
            callModeId = 0,
            callProfileId = 0,
        )
    }
}
