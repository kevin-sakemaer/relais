package fr.sakemaer.relais.features.groups.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.features.contacts.domain.model.ContactTrustLevel
import fr.sakemaer.relais.features.contacts.domain.usecase.AddOrUpdateContactUseCase
import fr.sakemaer.relais.features.groups.domain.model.GroupMemberModel
import fr.sakemaer.relais.features.groups.domain.model.GroupModel
import fr.sakemaer.relais.features.groups.domain.usecase.ManageGroupMembersUseCase
import fr.sakemaer.relais.features.location.domain.model.LiveLocationSession
import fr.sakemaer.relais.features.messaging.domain.repository.MessagingQueryPort
import fr.sakemaer.relais.features.settings.domain.repository.ProfileNetworkQueryPort
import fr.sakemaer.relais.ui.navigation.RefCountedSelection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class GroupInfoUiState(
    val targetGroupId: String = "",
    val group: GroupModel? = null,
    val members: List<GroupMemberModel> = emptyList(),
    val trustedContacts: List<ContactModel> = emptyList(),
    val activeOutboundLiveSession: LiveLocationSession? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class GroupInfoViewModel(
    private val messagingRepo: MessagingQueryPort,
    private val profileRepo: ProfileNetworkQueryPort,
    private val addContactUseCase: AddOrUpdateContactUseCase,
    private val manageGroupMembersUseCase: ManageGroupMembersUseCase,
) : ViewModel() {

    private val selection = RefCountedSelection<String>()

    val uiState: StateFlow<GroupInfoUiState> = selection.current.flatMapLatest { gid ->
        if (gid.isNullOrBlank()) {
            flowOf(GroupInfoUiState())
        } else {
            combine(
                messagingRepo.observeGroup(gid),
                messagingRepo.observeGroupMembers(gid, activeOnly = true).onStart { emit(emptyList()) },
                profileRepo.observeContactsByTrust(ContactTrustLevel.TRUSTED).onStart { emit(emptyList()) },
                profileRepo.observeActiveLiveLocationSessions().onStart { emit(emptyList()) },
            ) { group, members, trusted, liveSessions ->
                GroupInfoUiState(
                    targetGroupId = gid,
                    group = group,
                    members = members,
                    trustedContacts = trusted,
                    activeOutboundLiveSession = liveSessions.firstOrNull { it.conversationId.equals(gid, ignoreCase = true) },
                )
            }.onStart {
                emit(GroupInfoUiState(targetGroupId = gid))
            }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = GroupInfoUiState(),
    )

    fun select(groupId: String) {
        val clean = groupId.trim().lowercase()
        if (clean.isNotBlank()) {
            selection.acquire(clean)
        }
    }

    fun clearSelection() {
        selection.release()
    }

    fun addNonContactMemberToContacts(member: GroupMemberModel) {
        viewModelScope.launch(Dispatchers.IO) {
            addContactUseCase.executeDirect(member.memberDestHash, member.displayName, member.publicKeyHex)
        }
    }

    fun addContactToGroup(groupId: String, destHash: String) {
        viewModelScope.launch(Dispatchers.IO) {
            manageGroupMembersUseCase.addMember(groupId, destHash)
        }
    }

    fun renameGroup(groupId: String, newName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            manageGroupMembersUseCase.rename(groupId, newName)
        }
    }

    fun leaveGroup(groupId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            manageGroupMembersUseCase.leave(groupId)
        }
    }
}
