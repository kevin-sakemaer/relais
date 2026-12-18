package fr.sakemaer.relais.features.messaging.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.features.contacts.domain.model.ContactTrustLevel
import fr.sakemaer.relais.features.groups.domain.model.GroupMemberModel
import fr.sakemaer.relais.features.groups.domain.model.GroupModel
import fr.sakemaer.relais.features.location.domain.model.LiveLocationInterval
import fr.sakemaer.relais.features.location.domain.model.LiveLocationSession
import fr.sakemaer.relais.features.media.domain.EffectiveMediaProfile
import fr.sakemaer.relais.features.media.domain.MediaQualityMode
import fr.sakemaer.relais.features.media.domain.MediaQualityPolicy
import fr.sakemaer.relais.features.messaging.domain.ConversationCallEvent
import fr.sakemaer.relais.features.messaging.domain.ConversationLoadPolicy
import fr.sakemaer.relais.features.messaging.domain.ConversationTimelinePolicy
import fr.sakemaer.relais.features.messaging.domain.model.MessageModel
import fr.sakemaer.relais.features.messaging.domain.model.MessageReactionModel
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo
import fr.sakemaer.relais.features.messaging.domain.model.PeerTypingState
import fr.sakemaer.relais.features.messaging.domain.model.SelfNoteConversation
import fr.sakemaer.relais.features.messaging.domain.model.TypingKind
import fr.sakemaer.relais.features.messaging.domain.repository.MessagingQueryPort
import fr.sakemaer.relais.features.settings.domain.repository.ProfileNetworkQueryPort
import fr.sakemaer.relais.ui.navigation.RefCountedSelection
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ConversationUiState(
    val conversationId: String = "",
    val isGroup: Boolean = false,
    val myDestHash: String = "",
    val trustedContacts: List<ContactModel> = emptyList(),
    val directContact: ContactModel? = null,
    val group: GroupModel? = null,
    val groupMembers: List<GroupMemberModel> = emptyList(),
    val messages: List<MessageModel> = emptyList(),
    val callEvents: List<ConversationCallEvent> = emptyList(),
    val reactionsByMessage: Map<String, List<MessageReactionModel>> = emptyMap(),
    val uploadProgressByMessage: Map<String, Float?> = emptyMap(),
    val activeLiveSession: LiveLocationSession? = null,
    val liveLocationInterval: LiveLocationInterval = LiveLocationInterval.ONE_MIN,
    val peerRoute: PeerRouteInfo? = null,
    val activeTypers: List<PeerTypingState> = emptyList(),
    val typingIndicatorsEnabled: Boolean = true,
    val draft: String = "",
    val effectiveMediaProfile: EffectiveMediaProfile = MediaQualityPolicy.resolveProfile(MediaQualityMode.AUTO, null, emptyList()),
)

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationViewModel(
    private val messagingRepo: MessagingQueryPort,
    private val profileRepo: ProfileNetworkQueryPort,
) : ViewModel() {

    private val activeSelection = RefCountedSelection<Pair<String, Boolean>>()
    private val draftsByConversation = MutableStateFlow<Map<String, String>>(emptyMap())
    private val cacheLock = Any()
    private val cachedStates = object : LinkedHashMap<String, ConversationUiState>(
        ConversationLoadPolicy.MAX_CACHED_CONVERSATIONS,
        0.75f,
        true,
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ConversationUiState>?): Boolean =
            size > ConversationLoadPolicy.MAX_CACHED_CONVERSATIONS
    }

    val groups: StateFlow<List<GroupModel>> = messagingRepo.observeGroups()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun updateDraft(conversationId: String, text: String) {
        val key = conversationId.lowercase()
        draftsByConversation.update { cur ->
            val next = cur.toMutableMap()
            if (text.isEmpty()) next.remove(key) else next[key] = text
            next
        }
    }

    init {
        viewModelScope.launch {
            combine(
                activeSelection.current,
                profileRepo.observeInterfaceStatuses()
                    .map { statuses -> statuses.asSequence().filter { it.online }.map { it.id }.toSet() }
                    .distinctUntilChanged(),
            ) { sel, onlineIds ->
                if (sel != null && onlineIds.isNotEmpty()) sel to onlineIds else null
            }
                .distinctUntilChanged()
                .collect { pair ->
                    val sel = pair?.first ?: return@collect
                    if (!sel.second && !SelfNoteConversation.isSelfNote(sel.first)) {
                        messagingRepo.requestPeerRouteIfMissing(sel.first)
                    }
                }
        }
    }

    val uiState: StateFlow<ConversationUiState> = activeSelection.current.flatMapLatest { sel ->
        if (sel == null) {
            flowOf(ConversationUiState())
        } else {
            val (convId, isGroup) = sel
            val convKey = convId.lowercase()
            val stateCacheKey = ConversationLoadPolicy.cacheKey(convId, isGroup)
            val cached = synchronized(cacheLock) { cachedStates[stateCacheKey] }
            val pageLimits = ConversationLoadPolicy.resolvePageLimits(cached?.messages?.size ?: 0)
            val messagesFlow = flow {
                emit(pageLimits.first())
                if (pageLimits.size > 1) {
                    delay(ConversationLoadPolicy.FULL_HISTORY_DELAY_MS)
                    emit(pageLimits.last())
                }
            }.flatMapLatest { limit -> messagingRepo.observeMessages(convId, limit = limit) }

            val staticFlow = combine(
                profileRepo.observeSettings(),
                profileRepo.observeContactsByTrust(ContactTrustLevel.TRUSTED),
                profileRepo.observeContact(convId),
                if (isGroup) messagingRepo.observeGroup(convId) else flowOf(null),
                if (isGroup) messagingRepo.observeGroupMembers(convId, activeOnly = false) else flowOf(emptyList()),
            ) { settings, trusted, contact, group, members ->
                ConvMeta(
                    myDestHash = settings.lxmfDestHash.lowercase(),
                    trusted = trusted,
                    contact = contact,
                    group = group,
                    members = members,
                    interval = settings.liveLocationInterval,
                    mediaQualityMode = settings.mediaQualityMode,
                    typingIndicatorsEnabled = settings.privacySettings.typingIndicatorsEnabled,
                )
            }
            val dynamicFlow = combine(
                messagesFlow,
                messagingRepo.observeReactions(convId),
                profileRepo.observeActiveLiveLocationSessions(),
                messagingRepo.observeUploadProgress(),
                if (!isGroup && !SelfNoteConversation.isSelfNote(convId)) messagingRepo.observePeerRoute(convId) else flowOf(null),
            ) { messages, reactions, liveSessions, uploadProgress, peerRoute ->
                ConvDyn(
                    messages = messages,
                    reactions = reactions,
                    liveSession = liveSessions.firstOrNull { it.conversationId.equals(convId, ignoreCase = true) },
                    uploadProgress = uploadProgress,
                    peerRoute = peerRoute,
                )
            }
            val typingFlow = if (!isGroup && SelfNoteConversation.isSelfNote(convId)) {
                flowOf(emptyList())
            } else {
                messagingRepo.observeTypingIndicators()
                    .map { it[convKey].orEmpty() }
                    .distinctUntilChanged()
            }
            val draftFlow = draftsByConversation.map { it[convKey].orEmpty() }.distinctUntilChanged()
            val isSelfNote = !isGroup && SelfNoteConversation.isSelfNote(convId)
            val callsFlow = if (!isGroup && !isSelfNote) profileRepo.observeCallHistory(limit = 200) else flowOf(emptyList())
            val auxFlow = combine(typingFlow, draftFlow, callsFlow) { typers, draft, calls -> Triple(typers, draft, calls) }
            val groupRoutesFlow = if (isGroup) {
                messagingRepo.observeGroupMembers(convId, activeOnly = true)
                    .flatMapLatest { members ->
                        val others = members.map { it.memberDestHash.trim().lowercase() }.distinct()
                        if (others.isEmpty()) flowOf(emptyList())
                        else combine(others.map { d ->
                            combine(messagingRepo.observePeerRoute(d), messagingRepo.observePeerLinkMtuAndRtt(d)) { r, m -> r to m }
                        }) { arr -> arr.toList() }
                    }
            } else {
                flowOf(emptyList())
            }
            val mediaEnvFlow = combine(
                profileRepo.observeInterfaceStatuses()
                    .map { statuses -> statuses.filter { it.online }.map { it.type } }
                    .distinctUntilChanged(),
                if (!isGroup && !isSelfNote) messagingRepo.observePeerLinkMtuAndRtt(convId) else flowOf(null),
                groupRoutesFlow,
            ) { onlineTypes, linkMetric, groupEnvs -> Triple(onlineTypes, linkMetric, groupEnvs) }
            combine(staticFlow, dynamicFlow, auxFlow, mediaEnvFlow) { meta, dyn, aux, mediaEnv ->
                val (typers, draft, rawCalls) = aux
                val (onlineTypes, linkMetric, groupEnvs) = mediaEnv
                val convCalls = if (!isGroup && !isSelfNote) {
                    val idHash = meta.contact?.identityHash.orEmpty()
                    rawCalls.filter {
                        ConversationTimelinePolicy.matchesConversation(
                            convId, isGroup, isSelfNote, idHash, it.peerDestHash, it.peerIdentityHash,
                        )
                    }.map { ConversationCallEvent(it.id, it.direction, it.startedAtMs, it.durationSec, it.hasVideo) }
                } else {
                    emptyList()
                }
                val resolvedProfile = if (isGroup) {
                    val memberProfiles = groupEnvs.map { (route, metric) ->
                        MediaQualityPolicy.resolveProfile(
                            mode = meta.mediaQualityMode, peerRoute = route,
                            onlineInterfaceTypes = onlineTypes, lastLinkMtu = metric?.first, lastLinkRttMs = metric?.second,
                        )
                    }
                    MediaQualityPolicy.resolveHighestGroupProfile(meta.mediaQualityMode, memberProfiles, onlineTypes)
                } else {
                    MediaQualityPolicy.resolveProfile(
                        mode = meta.mediaQualityMode, peerRoute = dyn.peerRoute,
                        onlineInterfaceTypes = onlineTypes, lastLinkMtu = linkMetric?.first,
                        lastLinkRttMs = linkMetric?.second, isSelfNote = isSelfNote,
                    )
                }
                val nextState = ConversationUiState(
                    conversationId = convId, isGroup = isGroup, myDestHash = meta.myDestHash,
                    trustedContacts = meta.trusted, directContact = meta.contact, group = meta.group,
                    groupMembers = meta.members, messages = dyn.messages, callEvents = convCalls, reactionsByMessage = dyn.reactions,
                    uploadProgressByMessage = dyn.uploadProgress, activeLiveSession = dyn.liveSession,
                    liveLocationInterval = meta.interval, peerRoute = dyn.peerRoute,
                    activeTypers = typers, typingIndicatorsEnabled = meta.typingIndicatorsEnabled,
                    draft = draft, effectiveMediaProfile = resolvedProfile,
                )
                synchronized(cacheLock) { cachedStates[stateCacheKey] = nextState }
                nextState
            }.onStart {
                val frameZero = cached?.copy(draft = draftsByConversation.value[convKey].orEmpty())
                    ?: ConversationUiState(conversationId = convId, isGroup = isGroup)
                emit(frameZero)
            }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ConversationUiState(),
    )

    fun select(conversationId: String, isGroup: Boolean) {
        val clean = conversationId.trim()
        if (clean.isNotBlank()) {
            activeSelection.acquire(clean to isGroup)
        }
    }

    fun clearSelection() {
        activeSelection.release()
    }

    fun markConversationRead(
        conversationId: String,
        isGroup: Boolean,
        isSelfNote: Boolean,
    ) {
        viewModelScope.launch {
            messagingRepo.markConversationRead(conversationId, isGroup, isSelfNote)
        }
    }

    fun sendText(
        conversationId: String,
        isGroup: Boolean,
        body: String,
        replyToHash: String,
        replyQuote: String,
    ) {
        viewModelScope.launch {
            messagingRepo.sendText(conversationId, isGroup, body, replyToHash, replyQuote)
        }
    }

    fun toggleReaction(
        conversationId: String,
        isGroup: Boolean,
        targetHash: String,
        emoji: String,
        currentlyMine: Boolean,
    ) {
        viewModelScope.launch {
            messagingRepo.toggleReaction(conversationId, isGroup, targetHash, emoji, currentlyMine)
        }
    }

    fun deleteMessage(messageHash: String) {
        viewModelScope.launch {
            messagingRepo.deleteMessage(messageHash)
        }
    }

    fun notifyTypingActivity(conversationId: String, isGroup: Boolean, activity: TypingKind?) {
        messagingRepo.notifyTypingActivity(conversationId, isGroup, activity)
    }

    fun forwardMessage(
        sourceMessageHash: String,
        targets: List<Pair<String, Boolean>>,
        onComplete: (Int) -> Unit = {},
    ) {
        viewModelScope.launch {
            val count = messagingRepo.forwardMessage(sourceMessageHash, targets)
            onComplete(count)
        }
    }

    private data class ConvMeta(
        val myDestHash: String,
        val trusted: List<ContactModel>,
        val contact: ContactModel?,
        val group: GroupModel?,
        val members: List<GroupMemberModel>,
        val interval: LiveLocationInterval,
        val mediaQualityMode: MediaQualityMode,
        val typingIndicatorsEnabled: Boolean,
    )

    private data class ConvDyn(
        val messages: List<MessageModel>,
        val reactions: Map<String, List<MessageReactionModel>>,
        val liveSession: LiveLocationSession?,
        val uploadProgress: Map<String, Float?>,
        val peerRoute: PeerRouteInfo?,
    )
}
