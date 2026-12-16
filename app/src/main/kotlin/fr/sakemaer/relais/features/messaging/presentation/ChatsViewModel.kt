package fr.sakemaer.relais.features.messaging.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.sakemaer.relais.features.calls.domain.model.CallHistoryModel
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.features.contacts.domain.model.ContactTrustLevel
import fr.sakemaer.relais.features.groups.domain.model.GroupMembershipStatus
import fr.sakemaer.relais.features.groups.domain.model.GroupModel
import fr.sakemaer.relais.features.groups.domain.usecase.RespondToGroupInviteUseCase
import fr.sakemaer.relais.features.messaging.domain.model.ConversationPreview
import fr.sakemaer.relais.features.messaging.domain.model.ConversationSettings
import fr.sakemaer.relais.features.messaging.domain.model.MessageRequestPreview
import fr.sakemaer.relais.features.messaging.domain.model.PeerTypingState
import fr.sakemaer.relais.features.messaging.domain.repository.MessagingQueryPort
import fr.sakemaer.relais.features.onboarding.domain.repository.PermissionStatusReader
import fr.sakemaer.relais.features.settings.domain.repository.ProfileNetworkQueryPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ChatsHomeUiState(
    val trustedContacts: List<ContactModel> = emptyList(),
    val pendingRequests: List<ContactModel> = emptyList(),
    val pendingRequestPreviews: List<MessageRequestPreview> = emptyList(),
    val groups: List<GroupModel> = emptyList(),
    val pendingGroupInvites: List<GroupModel> = emptyList(),
    val summaries: Map<String, ConversationPreview> = emptyMap(),
    val convPrefs: Map<String, ConversationSettings> = emptyMap(),
    val activeLiveIds: Set<String> = emptySet(),
    val callHistory: List<CallHistoryModel> = emptyList(),
    val missedCallsCount: Int = 0,
    val typingByConversation: Map<String, List<PeerTypingState>> = emptyMap(),
    val typingIndicatorsEnabled: Boolean = true,
    val allowUnknownMessages: Boolean = false,
)

class ChatsViewModel(
    private val messagingRepo: MessagingQueryPort,
    private val profileRepo: ProfileNetworkQueryPort,
    private val respondToGroupInvite: RespondToGroupInviteUseCase,
    private val permissionStatusReader: PermissionStatusReader,
) : ViewModel() {

    private val contactsPart = combine(
        profileRepo.observeContactsByTrust(ContactTrustLevel.TRUSTED),
        profileRepo.observeContactsByTrust(ContactTrustLevel.REQUEST_PENDING),
        messagingRepo.observePendingRequestPreviews(),
        messagingRepo.observeGroups(),
    ) { trusted, pending, previews, groups ->
        Quad(trusted, pending, previews, groups)
    }

    private val chatsPart = combine(
        messagingRepo.observeConversationPreviews(),
        messagingRepo.observeConversationSettings(),
        profileRepo.observeActiveLiveLocationSessions().map { sessions ->
            sessions.mapTo(HashSet()) { it.conversationId.lowercase() }
        },
        profileRepo.observeCallHistory(100),
        profileRepo.observeUnreadMissedCalls(),
    ) { summaries, prefs, liveIds, calls, missed ->
        ChatsMeta(summaries, prefs, liveIds, calls, missed)
    }

    val uiState: StateFlow<ChatsHomeUiState> = combine(
        contactsPart,
        chatsPart,
        messagingRepo.observeTypingIndicators(),
        profileRepo.observeSettings()
            .map { it.privacySettings.typingIndicatorsEnabled to it.privacySettings.allowUnknownMessages }
            .distinctUntilChanged(),
    ) { c, m, typing, privacyFlags ->
        ChatsHomeUiState(
            trustedContacts = c.first,
            pendingRequests = c.second,
            pendingRequestPreviews = c.third,
            groups = c.fourth,
            pendingGroupInvites = c.fourth.filter { it.membershipStatus == GroupMembershipStatus.INVITED },
            summaries = m.summaries,
            convPrefs = m.prefs,
            activeLiveIds = m.liveIds,
            callHistory = m.calls,
            missedCallsCount = m.missed,
            typingByConversation = typing,
            typingIndicatorsEnabled = privacyFlags.first,
            allowUnknownMessages = privacyFlags.second,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ChatsHomeUiState(),
    )

    fun hasNotificationPermission(): Boolean = permissionStatusReader.hasNotificationPermission()

    suspend fun isGroupConversation(conversationId: String): Boolean =
        messagingRepo.observeGroup(conversationId).first() != null

    fun setPinned(conversationId: String, pinned: Boolean) {
        viewModelScope.launch { messagingRepo.setPinned(conversationId, pinned) }
    }

    fun setMuted(conversationId: String, muted: Boolean) {
        viewModelScope.launch { messagingRepo.setMuted(conversationId, muted) }
    }

    fun setArchived(conversationId: String, archived: Boolean) {
        viewModelScope.launch { messagingRepo.setArchived(conversationId, archived) }
    }

    fun markAsRead(conversationId: String) {
        viewModelScope.launch { messagingRepo.markConversationReadOnly(conversationId) }
    }

    fun clearConversation(conversationId: String) {
        viewModelScope.launch { messagingRepo.clearConversation(conversationId) }
    }

    fun acceptGroupInvite(groupId: String) {
        viewModelScope.launch(Dispatchers.IO) { respondToGroupInvite.join(groupId) }
    }

    fun declineGroupInvite(groupId: String) {
        viewModelScope.launch(Dispatchers.IO) { respondToGroupInvite.decline(groupId) }
    }

    fun markMissedCallsRead() {
        viewModelScope.launch { profileRepo.markMissedCallsRead() }
    }

    fun enableBleInterface() {
        viewModelScope.launch { profileRepo.enableBleInterface() }
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    private data class ChatsMeta(
        val summaries: Map<String, ConversationPreview>,
        val prefs: Map<String, ConversationSettings>,
        val liveIds: Set<String>,
        val calls: List<CallHistoryModel>,
        val missed: Int,
    )
}
