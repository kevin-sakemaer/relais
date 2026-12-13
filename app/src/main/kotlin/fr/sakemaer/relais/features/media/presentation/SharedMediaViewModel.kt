package fr.sakemaer.relais.features.media.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.features.messaging.domain.model.MessageModel
import fr.sakemaer.relais.features.messaging.domain.model.SelfNoteConversation
import fr.sakemaer.relais.features.messaging.domain.repository.MessagingQueryPort
import fr.sakemaer.relais.features.settings.domain.repository.ProfileNetworkQueryPort
import fr.sakemaer.relais.ui.navigation.RefCountedSelection
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

data class SharedMediaUiState(
    val targetId: String = "",
    val contact: ContactModel? = null,
    val mediaMessages: List<MessageModel> = emptyList(),
)

@OptIn(ExperimentalCoroutinesApi::class)
class SharedMediaViewModel(
    private val messagingRepo: MessagingQueryPort,
    private val profileRepo: ProfileNetworkQueryPort,
) : ViewModel() {

    private val selection = RefCountedSelection<String>()

    val uiState: StateFlow<SharedMediaUiState> = selection.current.flatMapLatest { id ->
        if (id.isNullOrBlank()) {
            flowOf(SharedMediaUiState())
        } else {
            val isSelf = SelfNoteConversation.isSelfNote(id)
            val queryId = if (isSelf) SelfNoteConversation.CONVERSATION_ID else id
            combine(
                if (isSelf) flowOf(null) else profileRepo.observeContact(queryId),
                messagingRepo.observeSharedMedia(queryId, limit = 500).onStart { emit(emptyList()) },
            ) { contact, media ->
                SharedMediaUiState(
                    targetId = queryId,
                    contact = contact,
                    mediaMessages = media,
                )
            }.onStart {
                emit(SharedMediaUiState(targetId = queryId))
            }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SharedMediaUiState(),
    )

    fun select(conversationOrDestId: String) {
        val clean = conversationOrDestId.trim().lowercase()
        if (clean.isNotBlank()) {
            selection.acquire(clean)
        }
    }

    fun clearSelection() {
        selection.release()
    }
}
