package fr.sakemaer.relais.features.messaging.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.media.domain.repository.AttachmentContentReader
import fr.sakemaer.relais.features.messaging.domain.ConversationDateHeaderPolicy
import fr.sakemaer.relais.features.messaging.domain.ConversationMessageSearchPolicy
import fr.sakemaer.relais.features.messaging.domain.ConversationTimelineEntry
import fr.sakemaer.relais.features.messaging.domain.ConversationTimelinePolicy
import fr.sakemaer.relais.features.messaging.domain.LocalCalendarDay
import fr.sakemaer.relais.features.messaging.domain.model.MessageContentKind
import fr.sakemaer.relais.features.messaging.domain.model.MessageModel
import fr.sakemaer.relais.features.messaging.domain.model.MessageReactionModel
import fr.sakemaer.relais.shared.ui.components.SharedConversationDateDividerRow
import fr.sakemaer.relais.shared.ui.components.SharedEmptyState
import fr.sakemaer.relais.shared.ui.components.formatConversationDateLabel
import fr.sakemaer.relais.shared.ui.components.localCalendarDayOf
import org.json.JSONObject

internal fun extractContactCardName(msg: MessageModel): String? =
    if (msg.messageKind != MessageContentKind.CONTACT_CARD) null
    else runCatching { JSONObject(msg.metadataJson).optString("name", "").takeIf { it.isNotBlank() } }.getOrNull()

@Composable
internal fun ConversationSearchView(
    listState: LazyListState,
    messages: List<MessageModel>,
    searchQuery: String,
    isGroup: Boolean,
    title: String,
    myDestHash: String,
    senderNames: Map<String, String>,
    trustedDests: Set<String>,
    reactionsByMessage: Map<String, List<MessageReactionModel>>,
    messagesByHash: Map<String, MessageModel>,
    attachmentReader: AttachmentContentReader,
    currentTodayDay: LocalCalendarDay,
    todayLabel: String,
    yesterdayLabel: String,
    onSelectMessage: (MessageModel) -> Unit,
) {
    val entries = remember(messages, searchQuery, isGroup, senderNames) {
        val filtered = ConversationMessageSearchPolicy.filterMessages(
            messages = messages,
            rawQuery = searchQuery,
            bodyOf = { it.body },
            attachmentNameOf = { it.attachmentName },
            senderNameOf = { m -> if (isGroup && !m.outgoing) senderNames[m.senderDestHash.lowercase()] ?: m.senderDestHash.take(8) else null },
            contactCardNameOf = ::extractContactCardName,
        )
        ConversationDateHeaderPolicy.withDayDividers(
            ConversationTimelinePolicy.buildReversedTimeline(filtered, emptyList(), { it.messageHash }, { it.timestampMs }),
            ::localCalendarDayOf,
        )
    }

    if (entries.isEmpty()) {
        SharedEmptyState(
            title = stringResource(
                if (searchQuery.isBlank()) R.string.empty_chats_title else R.string.search_conversation_no_results,
            ),
        )
        return
    }

    LazyColumn(
        state = listState,
        reverseLayout = true,
        contentPadding = PaddingValues(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(entries, key = { "search_${it.itemKey}" }) { entry ->
            when (entry) {
                is ConversationTimelineEntry.DateDivider -> SharedConversationDateDividerRow(
                    label = formatConversationDateLabel(entry.day, currentTodayDay, todayLabel, yesterdayLabel),
                )
                is ConversationTimelineEntry.Call -> Unit
                is ConversationTimelineEntry.Message -> {
                    val msg = entry.message
                    val senderKey = msg.senderDestHash.lowercase()
                    val senderName = if (isGroup && !msg.outgoing) senderNames[senderKey] ?: senderKey.take(8) else null
                    val isUnknownMember = isGroup && !msg.outgoing && senderKey !in trustedDests
                    val quotedMsg = msg.replyToHash.trim().lowercase().takeIf { it.isNotEmpty() }?.let { messagesByHash[it] }
                    MessageBubble(
                        message = msg,
                        peerLabel = title,
                        senderDisplayName = senderName,
                        isUnknownGroupMember = isUnknownMember,
                        myDestHash = myDestHash,
                        reactions = reactionsByMessage[msg.messageHash].orEmpty(),
                        attachmentReader = attachmentReader,
                        isPlayingAudio = false,
                        isContactAlreadyAdded = { dest -> dest.lowercase() in trustedDests },
                        onLongPress = {},
                        onToggleReaction = { _, _, _ -> },
                        onOpenImage = {},
                        onOpenVideo = {},
                        onToggleVoicePlay = {},
                        onSaveOrOpenFile = {},
                        onOpenLocation = { _, _, _ -> },
                        onAddSharedContact = { _, _, _ -> },
                        quotedMessage = quotedMsg,
                        searchQuery = searchQuery,
                        onSearchResultClick = { onSelectMessage(msg) },
                    )
                }
            }
        }
    }
}
