package fr.sakemaer.relais.shared.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.features.messaging.domain.ConversationTimelineEntry
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.ui.components.SharedConversationDateDividerRow
import fr.sakemaer.relais.shared.ui.components.SharedEmptyState
import fr.sakemaer.relais.shared.ui.components.formatConversationDateLabel
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.components.sharedReplyPreviewText
import fr.sakemaer.relais.shared.ui.theme.tr

@Composable
internal fun SharedConversationSearchList(
    listState: LazyListState,
    entries: List<ConversationTimelineEntry<SharedMessage>>,
    searchQuery: String,
    isGroup: Boolean,
    myDestHash: String,
    messagesByHash: Map<String, SharedMessage>,
    senderNameResolver: (String) -> String,
    imageLoader: (String) -> ImageBitmap?,
    videoThumbLoader: ((String) -> ImageBitmap?)?,
    cachedVideoThumbLoader: ((String) -> ImageBitmap?)?,
    currentTodayDay: fr.sakemaer.relais.features.messaging.domain.LocalCalendarDay,
    todayLabel: String,
    yesterdayLabel: String,
    onSelectMessage: (SharedMessage) -> Unit,
) {
    if (entries.isEmpty()) {
        SharedEmptyState(
            title = tr(if (searchQuery.isBlank()) "empty_chats_title" else "search_conversation_no_results"),
            modifier = Modifier.handCursor(enabled = false),
        )
        return
    }
    LazyColumn(
        state = listState,
        reverseLayout = true,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 10.dp),
    ) {
        items(entries, key = { "search_${it.itemKey}" }) { entry ->
            when (entry) {
                is ConversationTimelineEntry.DateDivider -> SharedConversationDateDividerRow(
                    label = formatConversationDateLabel(entry.day, currentTodayDay, todayLabel, yesterdayLabel),
                )
                is ConversationTimelineEntry.Call -> Unit
                is ConversationTimelineEntry.Message -> {
                    val msg = entry.message
                    val senderLabel = if (isGroup && !msg.outgoing) senderNameResolver(msg.senderDestHash) else null
                    val quotedMsg = msg.replyToHash.trim().lowercase().takeIf { it.isNotEmpty() }?.let { messagesByHash[it] }
                    val resolvedReplyQuote = when {
                        msg.replyQuote.isNotBlank() -> msg.replyQuote
                        quotedMsg != null -> sharedReplyPreviewText(quotedMsg.kind.name, quotedMsg.body, quotedMsg.attachmentName)
                        msg.replyToHash.isNotBlank() -> tr("action_reply")
                        else -> ""
                    }
                    SharedMessageBubble(
                        message = msg,
                        senderLabel = senderLabel,
                        isPlayingVoice = false,
                        imageLoader = imageLoader,
                        videoThumbLoader = videoThumbLoader,
                        cachedVideoThumbLoader = cachedVideoThumbLoader,
                        displayReplyQuote = resolvedReplyQuote,
                        quotedMessage = quotedMsg,
                        myDestHash = myDestHash,
                        onToggleVoicePlay = {},
                        onOpenImage = {},
                        onOpenAttachment = {},
                        onSaveAttachment = {},
                        onOpenLocation = {},
                        onAddSharedContact = {},
                        onReply = {},
                        onReact = {},
                        onCopyText = {},
                        onDelete = {},
                        searchQuery = searchQuery,
                        onSearchResultClick = { onSelectMessage(msg) },
                    )
                }
            }
        }
    }
}
