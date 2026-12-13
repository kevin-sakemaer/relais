package fr.sakemaer.relais.shared.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.shared.core.SharedConnectivityBadge
import fr.sakemaer.relais.shared.core.SharedConversationItem
import fr.sakemaer.relais.shared.core.SharedGroup
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.core.SharedTypingActivity
import fr.sakemaer.relais.shared.ui.components.SharedConnectivityStatusPill
import fr.sakemaer.relais.shared.ui.components.SharedRelaisAvatar
import fr.sakemaer.relais.shared.ui.components.SharedSelfNoteAvatar
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.components.onSecondaryClick
import fr.sakemaer.relais.shared.ui.theme.tr
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val COMBINING_MARKS = Regex("\\p{InCombiningDiacriticalMarks}+")

internal fun normalizeSharedSearch(raw: String): String =
    COMBINING_MARKS.replace(Normalizer.normalize(raw.trim(), Normalizer.Form.NFD), "").lowercase(Locale.ROOT)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedChatsListPane(
    items: List<SharedConversationItem>,
    connectivityBadge: SharedConnectivityBadge,
    pendingRequestsCount: Int,
    pendingGroupInvites: List<SharedGroup>,
    archivedCount: Int,
    archivedUnreadCount: Int,
    selectedConversationId: String?,
    onOpenSearch: () -> Unit,
    onNewChat: () -> Unit,
    onOpenConversation: (id: String, isGroup: Boolean) -> Unit,
    onTogglePin: (SharedConversationItem) -> Unit,
    onToggleMute: (SharedConversationItem) -> Unit,
    onToggleArchive: (SharedConversationItem) -> Unit,
    onDeleteConversation: (SharedConversationItem) -> Unit,
    onOpenArchived: () -> Unit,
    onOpenRequests: () -> Unit,
    onAcceptGroupInvite: (groupId: String) -> Unit,
    onDeclineGroupInvite: (groupId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(tr("tab_messages"))
                        SharedConnectivityStatusPill(badge = connectivityBadge)
                    }
                },
                actions = {
                    IconButton(onClick = onOpenSearch, modifier = Modifier.handCursor()) {
                        Icon(Icons.Default.Search, contentDescription = tr("action_search"))
                    }
                    IconButton(onClick = onNewChat, modifier = Modifier.handCursor()) {
                        Icon(Icons.Default.Add, contentDescription = tr("contacts_new_chat"))
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            if (pendingRequestsCount > 0) {
                Card(
                    onClick = onOpenRequests,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).handCursor(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Default.MarkEmailUnread, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(
                            text = "${tr("message_requests_banner_title")} · ${tr("message_requests_banner_count", pendingRequestsCount)}",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            for (invite in pendingGroupInvites) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(tr("group_invite_title", invite.name), style = MaterialTheme.typography.titleSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { onDeclineGroupInvite(invite.groupId) }, modifier = Modifier.weight(1f).handCursor()) {
                                Text(tr("action_delete"))
                            }
                            Button(onClick = { onAcceptGroupInvite(invite.groupId) }, modifier = Modifier.weight(1f).handCursor()) {
                                Text(tr("action_accept"))
                            }
                        }
                    }
                }
            }

            if (items.isEmpty() && archivedCount == 0) {
                Box(modifier = Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = tr("empty_chats_title"),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 4.dp)) {
                    items(items, key = { it.id }) { item ->
                        SharedConversationRow(
                            item = item,
                            isSelected = selectedConversationId != null && selectedConversationId.equals(item.id, ignoreCase = true),
                            onClick = { onOpenConversation(item.id, item.isGroup) },
                            onTogglePin = { onTogglePin(item) },
                            onToggleMute = { onToggleMute(item) },
                            onToggleArchive = { onToggleArchive(item) },
                            onDelete = { onDeleteConversation(item) },
                        )
                    }
                    if (archivedCount > 0) {
                        item(key = "archived_entry") {
                            ListItem(
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                headlineContent = { Text(tr("archived_chats_title"), fontWeight = FontWeight.Medium) },
                                leadingContent = { Icon(Icons.Default.Archive, contentDescription = null) },
                                trailingContent = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text("$archivedCount", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        if (archivedUnreadCount > 0) Badge { Text("$archivedUnreadCount") }
                                    }
                                },
                                modifier = Modifier
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .handCursor()
                                    .combinedClickable(onClick = onOpenArchived),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SharedConversationRow(
    item: SharedConversationItem,
    isSelected: Boolean = false,
    onClick: () -> Unit,
    onTogglePin: () -> Unit = {},
    onToggleMute: () -> Unit = {},
    onToggleArchive: () -> Unit = {},
    onDelete: () -> Unit = {},
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val preview = if (item.typingSummary != null) {
        if (item.typingSummary.primaryActivity == SharedTypingActivity.VOICE) tr("typing_voice_direct") else tr("typing_single_direct")
    } else {
        formatSharedLastMessagePreview(item.lastMessage)
    }
    val timeLabel = if (item.sortTimestampMs > 0L) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(item.sortTimestampMs))
    } else ""

    Box {
        ListItem(
            colors = ListItemDefaults.colors(
                containerColor = if (isSelected) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f) else Color.Transparent,
            ),
            headlineContent = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (item.isGroup) Icon(Icons.Default.Group, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    if (item.isSharingLiveLocation) Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(15.dp), tint = Color(0xFF22A06B))
                    if (item.isPinned) Icon(Icons.Default.PushPin, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                    if (item.isMuted) Icon(Icons.Default.NotificationsOff, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            supportingContent = {
                if (item.typingSummary != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (item.typingSummary.primaryActivity == SharedTypingActivity.VOICE) {
                            Icon(Icons.Default.Mic, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
                        }
                        Text(preview, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.primary, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Medium)
                    }
                } else {
                    Text(preview, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            leadingContent = {
                if (item.isSelfNote) SharedSelfNoteAvatar(size = 44.dp) else SharedRelaisAvatar(name = item.title, idHint = item.id)
            },
            trailingContent = {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (timeLabel.isNotEmpty()) Text(timeLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (item.unreadCount > 0) {
                        Badge(containerColor = if (item.isMuted) MaterialTheme.colorScheme.outlineVariant else MaterialTheme.colorScheme.primary) {
                            Text("${item.unreadCount}")
                        }
                    }
                }
            },
            modifier = Modifier
                .padding(horizontal = 8.dp, vertical = 2.dp)
                .clip(RoundedCornerShape(14.dp))
                .handCursor()
                .onSecondaryClick { menuExpanded = true }
                .combinedClickable(onClick = onClick, onLongClick = { menuExpanded = true }),
        )
        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
            DropdownMenuItem(text = { Text(tr(if (item.isPinned) "conv_action_unpin" else "conv_action_pin")) }, onClick = { menuExpanded = false; onTogglePin() }, modifier = Modifier.handCursor())
            DropdownMenuItem(text = { Text(tr(if (item.isMuted) "conv_action_unmute" else "conv_action_mute")) }, onClick = { menuExpanded = false; onToggleMute() }, modifier = Modifier.handCursor())
            if (!item.isSelfNote) {
                DropdownMenuItem(text = { Text(tr(if (item.isArchived) "conv_action_unarchive" else "conv_action_archive")) }, onClick = { menuExpanded = false; onToggleArchive() }, modifier = Modifier.handCursor())
                DropdownMenuItem(text = { Text(tr("action_delete")) }, onClick = { menuExpanded = false; onDelete() }, modifier = Modifier.handCursor())
            }
        }
    }
}

@Composable
private fun formatSharedLastMessagePreview(msg: SharedMessage?): String = when {
    msg == null -> ""
    msg.kind == SharedMessageKind.IMAGE -> tr("msg_info_type_image")
    msg.kind == SharedMessageKind.VIDEO -> tr("bubble_video")
    msg.kind == SharedMessageKind.AUDIO -> tr("bubble_voice_note")
    msg.kind == SharedMessageKind.FILE -> "${tr("bubble_file")} · ${msg.attachmentName.ifBlank { "file" }}"
    msg.kind == SharedMessageKind.LOCATION -> tr("bubble_location")
    msg.kind == SharedMessageKind.CONTACT_CARD -> msg.body.ifBlank { tr("bubble_contact_card") }
    else -> msg.body
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedChatsSearchPane(
    items: List<SharedConversationItem>,
    onSelectConversation: (id: String, isGroup: Boolean) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var query by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val filtered = remember(items, query) {
        val q = normalizeSharedSearch(query)
        if (q.isEmpty()) items else items.filter {
            normalizeSharedSearch(it.title).contains(q) ||
                normalizeSharedSearch(it.id).contains(q) ||
                normalizeSharedSearch(it.lastMessage?.body.orEmpty()).contains(q) ||
                normalizeSharedSearch(it.lastMessage?.attachmentName.orEmpty()).contains(q)
        }
    }

    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        if (query.isEmpty()) {
                            Text(tr("search_chats_hint"), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onClose, modifier = Modifier.handCursor()) {
                        Icon(Icons.Default.Close, contentDescription = tr("action_close"))
                    }
                },
            )
        },
    ) { innerPadding ->
        if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().padding(innerPadding).padding(32.dp), contentAlignment = Alignment.Center) {
                Text(tr(if (query.isBlank()) "contacts_empty" else "search_no_results"), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize().padding(innerPadding), contentPadding = PaddingValues(vertical = 8.dp)) {
                items(filtered, key = { it.id }) { item ->
                    SharedConversationRow(item = item, onClick = { onSelectConversation(item.id, item.isGroup) })
                }
            }
        }
    }
}
