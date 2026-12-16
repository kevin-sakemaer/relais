package fr.sakemaer.relais.features.messaging.domain.repository

import fr.sakemaer.relais.features.groups.domain.model.GroupMemberModel
import fr.sakemaer.relais.features.groups.domain.model.GroupModel
import fr.sakemaer.relais.features.messaging.domain.model.ConversationPreview
import fr.sakemaer.relais.features.messaging.domain.model.ConversationSettings
import fr.sakemaer.relais.features.messaging.domain.model.MessageModel
import fr.sakemaer.relais.features.messaging.domain.model.MessageReactionModel
import fr.sakemaer.relais.features.messaging.domain.model.MessageRequestPreview
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo
import fr.sakemaer.relais.features.messaging.domain.model.PeerTypingState
import fr.sakemaer.relais.features.messaging.domain.model.TypingKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

interface MessagingQueryPort {
    fun observeConversationPreviews(): Flow<Map<String, ConversationPreview>>
    fun observeConversationSettings(): Flow<Map<String, ConversationSettings>>
    fun observeGroups(): Flow<List<GroupModel>>
    fun observeGroup(groupId: String): Flow<GroupModel?>
    fun observeGroupMembers(groupId: String, activeOnly: Boolean): Flow<List<GroupMemberModel>>
    fun observeMessages(conversationId: String, limit: Int): Flow<List<MessageModel>>
    fun observeReactions(conversationId: String): Flow<Map<String, List<MessageReactionModel>>>
    fun observeUploadProgress(): Flow<Map<String, Float?>>
    fun observePeerRoute(destHash: String): Flow<PeerRouteInfo?>
    fun observePeerLinkMtuAndRtt(destHash: String): Flow<Pair<Int, Long>?> = flowOf(null)
    fun requestPeerRouteIfMissing(destHash: String)
    fun observeTypingIndicators(): Flow<Map<String, List<PeerTypingState>>>
    fun notifyTypingActivity(conversationId: String, isGroup: Boolean, activity: TypingKind?)
    fun observeSharedMedia(conversationId: String, limit: Int): Flow<List<MessageModel>>
    fun observeSharedMediaCount(conversationId: String): Flow<Int>
    fun observePendingRequestPreviews(): Flow<List<MessageRequestPreview>>
    suspend fun setPinned(conversationId: String, pinned: Boolean)
    suspend fun setMuted(conversationId: String, muted: Boolean)
    suspend fun setArchived(conversationId: String, archived: Boolean)
    suspend fun markConversationReadOnly(conversationId: String)
    suspend fun markConversationRead(
        conversationId: String,
        isGroup: Boolean,
        isSelfNote: Boolean,
    )
    suspend fun clearConversation(conversationId: String)
    suspend fun deleteMessage(messageHash: String)
    suspend fun sendText(
        conversationId: String,
        isGroup: Boolean,
        body: String,
        replyToHash: String,
        replyQuote: String,
    )
    suspend fun toggleReaction(
        conversationId: String,
        isGroup: Boolean,
        targetHash: String,
        emoji: String,
        currentlyMine: Boolean,
    )
    suspend fun forwardMessage(sourceMessageHash: String, targets: List<Pair<String, Boolean>>): Int = 0
}
