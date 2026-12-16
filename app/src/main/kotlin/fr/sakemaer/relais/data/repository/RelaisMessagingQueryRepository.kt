package fr.sakemaer.relais.data.repository

import fr.sakemaer.relais.data.db.ContactTrustState
import fr.sakemaer.relais.data.db.ContactsAndGroupsDao
import fr.sakemaer.relais.data.db.ConversationPrefsAndMediaDao
import fr.sakemaer.relais.data.db.MessageKind
import fr.sakemaer.relais.data.db.MessagesAndQueueDao
import fr.sakemaer.relais.data.db.RelaisDatabase
import fr.sakemaer.relais.data.mapper.toDomain
import fr.sakemaer.relais.features.groups.domain.model.GroupMemberModel
import fr.sakemaer.relais.features.groups.domain.model.GroupModel
import fr.sakemaer.relais.features.messaging.domain.model.ConversationPreview
import fr.sakemaer.relais.features.messaging.domain.model.ConversationSettings
import fr.sakemaer.relais.features.messaging.domain.model.MessageModel
import fr.sakemaer.relais.features.messaging.domain.model.MessageReactionModel
import fr.sakemaer.relais.features.messaging.domain.model.MessageRequestPreview
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteClassifier
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo
import fr.sakemaer.relais.features.messaging.domain.model.PeerTypingState
import fr.sakemaer.relais.features.messaging.domain.model.TypingKind
import fr.sakemaer.relais.features.messaging.domain.repository.MessagingQueryPort
import fr.sakemaer.relais.service.RelaisMessageForwarder
import fr.sakemaer.relais.service.RelaisNotificationPresenter
import fr.sakemaer.relais.service.RelaisOutboundGateway
import fr.sakemaer.relais.service.RelaisRuntimeState
import fr.sakemaer.relais.service.RelaisTypingStateStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class RelaisMessagingQueryRepository(
    private val db: RelaisDatabase,
    private val contactsDao: ContactsAndGroupsDao,
    private val messagesDao: MessagesAndQueueDao,
    private val prefsDao: ConversationPrefsAndMediaDao,
    private val notificationPresenter: RelaisNotificationPresenter,
    private val outboundGateway: RelaisOutboundGateway,
) : MessagingQueryPort {

    override fun observeConversationPreviews(): Flow<Map<String, ConversationPreview>> =
        db.observeAreas("messages")
            .map { messagesDao.getConversationSummaries().mapValues { (_, v) -> v.toDomain() } }
            .flowOn(Dispatchers.IO)

    override fun observeConversationSettings(): Flow<Map<String, ConversationSettings>> =
        db.observeAreas("conversation_prefs")
            .map { prefsDao.getAllPrefs().mapValues { (_, v) -> v.toDomain() } }
            .flowOn(Dispatchers.IO)

    override fun observeGroups(): Flow<List<GroupModel>> =
        db.observeAreas("groups")
            .map { contactsDao.listGroups().map { it.toDomain() } }
            .flowOn(Dispatchers.IO)

    override fun observeGroup(groupId: String): Flow<GroupModel?> =
        db.observeAreas("groups")
            .map { contactsDao.getGroup(groupId)?.toDomain() }
            .flowOn(Dispatchers.IO)

    override fun observeGroupMembers(groupId: String, activeOnly: Boolean): Flow<List<GroupMemberModel>> =
        db.observeAreas("groups")
            .map { contactsDao.listGroupMembers(groupId, activeOnly).map { it.toDomain() } }
            .flowOn(Dispatchers.IO)

    override fun observeMessages(conversationId: String, limit: Int): Flow<List<MessageModel>> =
        db.observeAreas("messages")
            .map { messagesDao.listMessages(conversationId, limit).map { it.toDomain() } }
            .flowOn(Dispatchers.IO)

    override fun observeReactions(conversationId: String): Flow<Map<String, List<MessageReactionModel>>> =
        db.observeAreas("reactions", "messages")
            .map {
                messagesDao.listReactionsForConversation(conversationId)
                    .mapValues { (_, rows) -> rows.map { it.toDomain() } }
            }
            .flowOn(Dispatchers.IO)

    override fun observeUploadProgress(): Flow<Map<String, Float?>> = RelaisRuntimeState.uploadProgress

    override fun observePeerRoute(destHash: String): Flow<PeerRouteInfo?> {
        val key = destHash.trim().lowercase()
        return RelaisRuntimeState.peerRoutes
            .map { routes ->
                routes[key]?.let { PeerRouteClassifier.fromRoute(it.interfaceType, it.interfaceId, it.hops) }
            }
            .distinctUntilChanged()
    }

    override fun observePeerLinkMtuAndRtt(destHash: String): Flow<Pair<Int, Long>?> {
        val key = destHash.trim().lowercase()
        return RelaisRuntimeState.peerLinkMetrics
            .map { metrics -> metrics[key]?.let { it.negotiatedMtu to it.rttMs } }
            .distinctUntilChanged()
    }

    override fun requestPeerRouteIfMissing(destHash: String) {
        outboundGateway.requestPeerRouteIfMissing(destHash)
    }

    override fun observeTypingIndicators(): Flow<Map<String, List<PeerTypingState>>> =
        RelaisTypingStateStore.activeByConversation

    override fun notifyTypingActivity(conversationId: String, isGroup: Boolean, activity: TypingKind?) {
        outboundGateway.notifyTypingActivity(conversationId, isGroup, activity)
    }

    override fun observeSharedMedia(conversationId: String, limit: Int): Flow<List<MessageModel>> =
        db.observeAreas("messages")
            .map { prefsDao.listSharedMediaForConversation(conversationId, limit).map { it.toDomain() } }
            .flowOn(Dispatchers.IO)

    override fun observeSharedMediaCount(conversationId: String): Flow<Int> =
        db.observeAreas("messages")
            .map { prefsDao.countSharedMediaForConversation(conversationId) }
            .flowOn(Dispatchers.IO)

    override fun observePendingRequestPreviews(): Flow<List<MessageRequestPreview>> =
        db.observeAreas("contacts", "messages")
            .map {
                contactsDao.listContactsByTrust(ContactTrustState.REQUEST_PENDING).mapNotNull { c ->
                    val msgs = messagesDao.listMessages(c.destHash, 5)
                    if (msgs.isEmpty()) return@mapNotNull null
                    MessageRequestPreview(
                        contact = c.toDomain(),
                        previewText = msgs.firstOrNull()?.body.orEmpty(),
                        hadHiddenMedia = msgs.any { it.messageKind != MessageKind.TEXT && it.attachmentPath.isBlank() },
                    )
                }
            }
            .flowOn(Dispatchers.IO)

    override suspend fun setPinned(conversationId: String, pinned: Boolean) = withContext(Dispatchers.IO) {
        prefsDao.setPinned(conversationId, pinned)
    }

    override suspend fun setMuted(conversationId: String, muted: Boolean) = withContext(Dispatchers.IO) {
        prefsDao.setMuted(conversationId, muted)
    }

    override suspend fun setArchived(conversationId: String, archived: Boolean) = withContext(Dispatchers.IO) {
        prefsDao.setArchived(conversationId, archived)
    }

    override suspend fun markConversationReadOnly(conversationId: String) = withContext(Dispatchers.IO) {
        notificationPresenter.cancelMessageNotification(conversationId)
        messagesDao.markConversationRead(conversationId)
    }

    override suspend fun markConversationRead(
        conversationId: String,
        isGroup: Boolean,
        isSelfNote: Boolean,
    ) = withContext(Dispatchers.IO) {
        notificationPresenter.cancelMessageNotification(conversationId)
        val readAt = System.currentTimeMillis()
        val newlyRead = messagesDao.markConversationReadReturningHashes(conversationId, readAt)
        val peerSupports = !isGroup && !isSelfNote && (contactsDao.getContact(conversationId)?.supportsReadReceipts == true)
        if (peerSupports && newlyRead.isNotEmpty()) {
            outboundGateway.sendReadReceipt(conversationId, newlyRead, readAt)
        }
    }

    override suspend fun clearConversation(conversationId: String) = withContext(Dispatchers.IO) {
        notificationPresenter.cancelMessageNotification(conversationId)
        val paths = messagesDao.clearConversation(conversationId)
        paths.forEach { db.vault.attachments.deleteFile(it) }
        prefsDao.deletePrefs(conversationId)
    }

    override suspend fun deleteMessage(messageHash: String) = withContext(Dispatchers.IO) {
        outboundGateway.cancelOutboundUpload(messageHash)
        val deletedPath = messagesDao.deleteMessage(messageHash)
        if (deletedPath != null) {
            db.vault.attachments.deleteFile(deletedPath)
        }
    }

    override suspend fun sendText(
        conversationId: String,
        isGroup: Boolean,
        body: String,
        replyToHash: String,
        replyQuote: String,
    ) = withContext(Dispatchers.IO) {
        outboundGateway.sendTextMessage(conversationId, isGroup, body, replyToHash, replyQuote)
    }

    override suspend fun toggleReaction(
        conversationId: String,
        isGroup: Boolean,
        targetHash: String,
        emoji: String,
        currentlyMine: Boolean,
    ) = withContext(Dispatchers.IO) {
        outboundGateway.toggleReaction(conversationId, isGroup, targetHash, emoji, currentlyMine)
    }

    override suspend fun forwardMessage(sourceMessageHash: String, targets: List<Pair<String, Boolean>>): Int =
        withContext(Dispatchers.IO) {
            RelaisMessageForwarder.forwardMessage(db, messagesDao, outboundGateway, sourceMessageHash, targets)
        }
}
