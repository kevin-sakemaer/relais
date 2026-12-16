package fr.sakemaer.relais.features.contacts.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.features.contacts.domain.model.ContactTrustLevel
import fr.sakemaer.relais.features.contacts.domain.usecase.RenameContactUseCase
import fr.sakemaer.relais.features.location.domain.model.ContactLocationTrack
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryOverview
import fr.sakemaer.relais.features.location.domain.model.LiveLocationInterval
import fr.sakemaer.relais.features.location.domain.model.LiveLocationSession
import fr.sakemaer.relais.features.media.domain.EffectiveMediaProfile
import fr.sakemaer.relais.features.media.domain.MediaQualityMode
import fr.sakemaer.relais.features.media.domain.MediaQualityPolicy
import fr.sakemaer.relais.features.messaging.domain.repository.MessagingQueryPort
import fr.sakemaer.relais.features.settings.domain.repository.ProfileNetworkQueryPort
import fr.sakemaer.relais.ui.navigation.RefCountedSelection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ContactProfileUiState(
    val targetDestHash: String = "",
    val contact: ContactModel? = null,
    val contactLoaded: Boolean = false,
    val trustedContacts: List<ContactModel> = emptyList(),
    val contactTrack: ContactLocationTrack = ContactLocationTrack(emptyList()),
    val contactTelemetry: ContactTelemetryOverview = ContactTelemetryOverview(),
    val telemetryLoaded: Boolean = false,
    val activeOutboundLiveSession: LiveLocationSession? = null,
    val sharedMediaCount: Int = 0,
    val latestAnnouncedName: String? = null,
    val liveLocationInterval: LiveLocationInterval = LiveLocationInterval.ONE_MIN,
    val effectiveMediaProfile: EffectiveMediaProfile = MediaQualityPolicy.resolveProfile(MediaQualityMode.AUTO, null, emptyList()),
)

class ContactProfileViewModel(
    private val messagingRepo: MessagingQueryPort,
    private val profileRepo: ProfileNetworkQueryPort,
    private val renameContactUseCase: RenameContactUseCase,
) : ViewModel() {

    private val selection = RefCountedSelection<String>()
    private val telemetryRefreshTrigger = MutableStateFlow(0L)

    val uiState: StateFlow<ContactProfileUiState> = buildContactProfileUiStateFlow(
        targetDestHash = selection.current,
        messagingRepo = messagingRepo,
        profileRepo = profileRepo,
        telemetryRefreshTrigger = telemetryRefreshTrigger,
    ).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ContactProfileUiState(),
    )

    fun select(destHash: String) {
        val clean = destHash.trim().lowercase()
        if (clean.isNotBlank()) {
            selection.acquire(clean)
            messagingRepo.requestPeerRouteIfMissing(clean)
        }
    }

    fun clearSelection() {
        selection.release()
    }

    fun refreshTelemetry() {
        telemetryRefreshTrigger.value += 1L
    }

    fun rename(destHash: String, newName: String) {
        viewModelScope.launch(Dispatchers.IO) { renameContactUseCase.execute(destHash, newName) }
    }

    fun clearCustomName(destHash: String) {
        viewModelScope.launch(Dispatchers.IO) { renameContactUseCase.clearCustomName(destHash) }
    }

    fun acceptContact(destHash: String) {
        viewModelScope.launch(Dispatchers.IO) { profileRepo.unblockContact(destHash) }
    }
}

private data class ProfileMeta(
    val trustedContacts: List<ContactModel> = emptyList(),
    val liveLocationInterval: LiveLocationInterval = LiveLocationInterval.ONE_MIN,
    val liveSession: LiveLocationSession? = null,
    val mediaCount: Int = 0,
    val announcedName: String? = null,
    val mediaQualityMode: MediaQualityMode = MediaQualityMode.AUTO,
)

@OptIn(ExperimentalCoroutinesApi::class)
internal fun buildContactProfileUiStateFlow(
    targetDestHash: Flow<String?>,
    messagingRepo: MessagingQueryPort,
    profileRepo: ProfileNetworkQueryPort,
    telemetryRefreshTrigger: Flow<Long> = flowOf(0L),
): Flow<ContactProfileUiState> = targetDestHash.flatMapLatest { dest ->
    if (dest.isNullOrBlank()) {
        flowOf(ContactProfileUiState())
    } else {
        val contactFlow = profileRepo.observeContact(dest)
        val metaFlow = combine(
            profileRepo.observeContactsByTrust(ContactTrustLevel.TRUSTED).onStart { emit(emptyList()) },
            profileRepo.observeSettings().onStart { emit(fr.sakemaer.relais.features.settings.domain.model.AppSettingsSnapshot("", "", "", "", true, "system", false, LiveLocationInterval.ONE_MIN, MediaQualityMode.AUTO, fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings(), false, "auto", "", 0, 0)) },
            profileRepo.observeActiveLiveLocationSessions().onStart { emit(emptyList()) },
            messagingRepo.observeSharedMediaCount(dest).onStart { emit(0) },
            profileRepo.observeLatestAnnouncedName(dest).onStart { emit(null) },
        ) { trusted, settingsSnap, liveSessions, mediaCount, announced ->
            ProfileMeta(
                trustedContacts = trusted,
                liveLocationInterval = settingsSnap.liveLocationInterval,
                liveSession = liveSessions.firstOrNull { it.conversationId.equals(dest, ignoreCase = true) },
                mediaCount = mediaCount,
                announcedName = announced,
                mediaQualityMode = settingsSnap.mediaQualityMode,
            )
        }.onStart { emit(ProfileMeta()) }
        val mediaEnvFlow = combine(
            profileRepo.observeInterfaceStatuses().map { s -> s.filter { it.online }.map { it.type } }.onStart { emit(emptyList()) },
            messagingRepo.observePeerRoute(dest).onStart { emit(null) },
            messagingRepo.observePeerLinkMtuAndRtt(dest).onStart { emit(null) },
        ) { onlineTypes, route, metric -> Triple(onlineTypes, route, metric) }
        val telemetryFlow: Flow<ContactTelemetryOverview?> = telemetryRefreshTrigger
            .flatMapLatest { profileRepo.observeContactTelemetry(dest) }
            .map<ContactTelemetryOverview, ContactTelemetryOverview?> { it }
            .onStart { emit(null) }
        combine(contactFlow, metaFlow, telemetryFlow, mediaEnvFlow) { contact, meta, telemetry, mediaEnv ->
            val (onlineTypes, route, metric) = mediaEnv
            val mediaProfile = MediaQualityPolicy.resolveProfile(
                mode = meta.mediaQualityMode, peerRoute = route, onlineInterfaceTypes = onlineTypes,
                lastLinkMtu = metric?.first, lastLinkRttMs = metric?.second,
            )
            ContactProfileUiState(
                targetDestHash = dest,
                contact = contact,
                contactLoaded = true,
                trustedContacts = meta.trustedContacts,
                contactTrack = telemetry?.track ?: ContactLocationTrack(emptyList()),
                contactTelemetry = telemetry ?: ContactTelemetryOverview(),
                telemetryLoaded = telemetry != null,
                activeOutboundLiveSession = meta.liveSession,
                sharedMediaCount = meta.mediaCount,
                latestAnnouncedName = meta.announcedName,
                liveLocationInterval = meta.liveLocationInterval,
                effectiveMediaProfile = mediaProfile,
            )
        }.onStart {
            emit(ContactProfileUiState(targetDestHash = dest))
        }
    }
}
