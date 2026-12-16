package fr.sakemaer.relais.features.advanced.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.sakemaer.relais.features.advanced.domain.model.AnnounceModel
import fr.sakemaer.relais.features.advanced.domain.model.InterfaceConfigModel
import fr.sakemaer.relais.features.advanced.domain.model.InterfaceStatusModel
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.features.contacts.domain.model.ContactTrustLevel
import fr.sakemaer.relais.features.contacts.domain.usecase.AddOrUpdateContactUseCase
import fr.sakemaer.relais.features.location.domain.model.LiveLocationInterval
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.features.settings.domain.model.AppSettingsSnapshot
import fr.sakemaer.relais.features.settings.domain.repository.ProfileNetworkQueryPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class NomadBrowserUiState(
    val address: String = "",
    val currentNode: String = "",
    val markup: String = "",
    val errorMsg: String? = null,
    val loading: Boolean = false,
    val isCachedView: Boolean = false,
    val cachedPages: Map<String, String> = emptyMap(),
)

class AdvancedNetworkViewModel(
    private val profileRepo: ProfileNetworkQueryPort,
    private val addContactUseCase: AddOrUpdateContactUseCase,
) : ViewModel() {

    val interfaces: StateFlow<List<InterfaceConfigModel>> = profileRepo.observeInterfaces()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val interfaceStatuses: StateFlow<List<InterfaceStatusModel>> = profileRepo.observeInterfaceStatuses()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val announces: StateFlow<List<AnnounceModel>> = profileRepo.observeAnnounces(200)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val trustedContacts: StateFlow<List<ContactModel>> =
        profileRepo.observeContactsByTrust(ContactTrustLevel.TRUSTED)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val settings: StateFlow<AppSettingsSnapshot> = profileRepo.observeSettings()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = AppSettingsSnapshot(
                displayName = "Relais",
                lxmfDestHash = "",
                identityHash = "",
                publicKeyHex = "",
                onboardingDone = true,
                themeModeCode = "system",
                dynamicColors = true,
                liveLocationInterval = LiveLocationInterval.ONE_MIN,
                privacySettings = PrivacySettings(),
                ecoEnergyMode = false,
                propagationMode = "auto",
                propagationNode = "",
                callModeId = 0,
                callProfileId = 0,
            ),
        )

    private val _nomadState = MutableStateFlow(NomadBrowserUiState())
    val nomadState: StateFlow<NomadBrowserUiState> = _nomadState.asStateFlow()

    fun upsertInterface(config: InterfaceConfigModel) {
        viewModelScope.launch { profileRepo.upsertInterface(config) }
    }

    fun deleteInterface(id: String) {
        viewModelScope.launch { profileRepo.deleteInterface(id) }
    }

    fun setPropagationConfig(mode: String, nodeHex: String) {
        viewModelScope.launch { profileRepo.setPropagationConfig(mode, nodeHex) }
    }

    fun selectManualPropagationNode(nodeHex: String) {
        viewModelScope.launch { profileRepo.selectManualPropagationNode(nodeHex) }
    }

    fun syncPropagationNow() {
        viewModelScope.launch { profileRepo.syncPropagationNow() }
    }

    fun announceNow() {
        viewModelScope.launch { profileRepo.announceNow() }
    }

    fun setCallMode(modeId: Int) {
        viewModelScope.launch { profileRepo.setCallMode(modeId) }
    }

    fun setCallProfile(profileId: Int) {
        viewModelScope.launch { profileRepo.setCallProfile(profileId) }
    }

    fun setMediaQualityMode(
        mode: fr.sakemaer.relais.features.media.domain.MediaQualityMode,
        disableLoraIfNeeded: Boolean = false,
    ) {
        viewModelScope.launch { profileRepo.setMediaQualityMode(mode, disableLoraIfNeeded) }
    }

    suspend fun addAnnounceAsContact(announce: AnnounceModel): Boolean = withContext(Dispatchers.IO) {
        addContactUseCase.executeDirect(
            announce.destHash,
            announce.displayName,
            announce.publicKeyHex,
            announce.identityHash,
        ) != null
    }

    fun setNomadAddressInput(address: String) {
        _nomadState.update { it.copy(address = address) }
    }

    fun loadNomadPage(rawAddress: String, formValues: Map<String, String> = emptyMap()) {
        val current = _nomadState.value
        _nomadState.update { it.copy(loading = true, errorMsg = null, isCachedView = false) }
        viewModelScope.launch {
            val res = profileRepo.fetchNomadPage(rawAddress, current.currentNode, formValues)
            if (res.fullKey.isEmpty()) {
                _nomadState.update { it.copy(loading = false) }
                return@launch
            }
            _nomadState.update { st ->
                if (res.ok) {
                    val nextCache = st.cachedPages + (res.fullKey to res.markup)
                    st.copy(
                        address = res.fullKey,
                        currentNode = res.nodeHashHex,
                        markup = res.markup,
                        errorMsg = null,
                        loading = false,
                        isCachedView = false,
                        cachedPages = nextCache,
                    )
                } else {
                    val cached = st.cachedPages[res.fullKey]
                    st.copy(
                        address = res.fullKey,
                        currentNode = res.nodeHashHex,
                        markup = cached ?: st.markup,
                        isCachedView = cached != null,
                        errorMsg = res.error,
                        loading = false,
                    )
                }
            }
        }
    }
}
