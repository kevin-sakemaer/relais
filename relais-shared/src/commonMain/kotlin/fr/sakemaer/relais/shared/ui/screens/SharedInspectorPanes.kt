package fr.sakemaer.relais.shared.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.PermMedia
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.features.media.domain.EffectiveMediaProfile
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.shared.core.SharedContact
import fr.sakemaer.relais.shared.core.SharedGroup
import fr.sakemaer.relais.shared.core.SharedGroupMember
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.core.formatAttachmentSize
import fr.sakemaer.relais.shared.ui.components.SharedActionRow
import fr.sakemaer.relais.shared.ui.components.SharedContactMediaQualityCard
import fr.sakemaer.relais.shared.ui.components.SharedFilterChip
import fr.sakemaer.relais.shared.ui.components.SharedLoraMediaConstraintsDialog
import fr.sakemaer.relais.shared.ui.components.SharedOverlayTopBar
import fr.sakemaer.relais.shared.ui.components.SharedRelaisAvatar
import fr.sakemaer.relais.shared.ui.components.SharedSectionDivider
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.theme.tr

@Composable
fun SharedContactProfilePane(
    contact: SharedContact,
    trustedContacts: List<SharedContact>,
    useTrailingCloseButton: Boolean,
    onRename: (String) -> Unit,
    onCopyHash: () -> Unit,
    onStartCall: () -> Unit,
    onSeeTelemetry: () -> Unit,
    onOpenSharedMedia: () -> Unit,
    onIntroducePeer: (SharedContact) -> Unit,
    onBlockContact: () -> Unit,
    onDeleteContact: () -> Unit,
    onClose: () -> Unit,
    mediaProfile: EffectiveMediaProfile? = null,
    onAddToContacts: (() -> Unit)? = null,
) {
    var showRename by remember { mutableStateOf(false) }
    var showIntroduce by remember { mutableStateOf(false) }
    var showLoraHelp by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            SharedOverlayTopBar(title = tr("contact_profile_title"), useTrailingCloseButton = useTrailingCloseButton, onCloseOrBack = onClose)
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(innerPadding).verticalScroll(rememberScrollState()).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SharedRelaisAvatar(name = contact.displayName, idHint = contact.destHash, size = 72.dp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(contact.displayName, style = MaterialTheme.typography.headlineSmall)
                IconButton(onClick = { showRename = true }, modifier = Modifier.handCursor()) {
                    Icon(Icons.Default.Edit, contentDescription = tr("contact_rename"), modifier = Modifier.size(18.dp))
                }
            }
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(tr("adv_id_lxmf"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text(LxmaUriCodec.formatShortHash(contact.destHash), fontFamily = FontFamily.Monospace)
                    }
                    IconButton(onClick = onCopyHash, modifier = Modifier.handCursor()) { Icon(Icons.Default.ContentCopy, contentDescription = tr("action_copy")) }
                }
            }
            if (mediaProfile != null) {
                SharedContactMediaQualityCard(profile = mediaProfile, onClickLoraHelp = { showLoraHelp = true })
            }

            SharedActionRow(headlineContent = { Text(tr("calls_new_call")) }, leadingContent = { Icon(Icons.Default.Call, null) }, onClick = onStartCall)
            SharedActionRow(headlineContent = { Text(tr("contact_view_telemetry")) }, leadingContent = { Icon(Icons.Default.LocationOn, null) }, onClick = onSeeTelemetry)
            SharedActionRow(headlineContent = { Text(tr("shared_media_title")) }, leadingContent = { Icon(Icons.Default.PermMedia, null) }, onClick = onOpenSharedMedia)
            val otherContacts = remember(trustedContacts, contact.destHash) {
                trustedContacts.filter { !it.destHash.equals(contact.destHash, ignoreCase = true) }
            }
            if (otherContacts.isNotEmpty()) {
                SharedActionRow(headlineContent = { Text(tr("contact_introduce_to")) }, leadingContent = { Icon(Icons.Default.Share, null) }, onClick = { showIntroduce = true })
            }
            HorizontalDivider()
            if (!contact.isTrusted && onAddToContacts != null) {
                SharedActionRow(headlineContent = { Text(tr("contact_add_to_contacts")) }, leadingContent = { Icon(Icons.Default.PersonAdd, null, tint = MaterialTheme.colorScheme.primary) }, onClick = onAddToContacts)
            }
            SharedActionRow(
                headlineContent = { Text(tr("action_block"), color = MaterialTheme.colorScheme.error) },
                leadingContent = { Icon(Icons.Default.Block, null, tint = MaterialTheme.colorScheme.error) },
                onClick = onBlockContact,
            )
            SharedActionRow(
                headlineContent = { Text(tr("action_delete"), color = MaterialTheme.colorScheme.error) },
                leadingContent = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) },
                onClick = onDeleteContact,
            )
        }
    }

    if (showRename) {
        var newName by remember(contact.displayName) { mutableStateOf(contact.customName.ifBlank { contact.displayName }) }
        AlertDialog(
            onDismissRequest = { showRename = false },
            title = { Text(tr("contact_rename")) },
            text = { OutlinedTextField(value = newName, onValueChange = { newName = it }, singleLine = true) },
            confirmButton = {
                Button(enabled = newName.isNotBlank(), onClick = { showRename = false; onRename(newName.trim()) }, modifier = Modifier.handCursor(newName.isNotBlank())) {
                    Text(tr("action_save"))
                }
            },
            dismissButton = { TextButton(onClick = { showRename = false }, modifier = Modifier.handCursor()) { Text(tr("action_cancel")) } },
        )
    }

    if (showIntroduce) {
        val candidates = trustedContacts.filter { !it.destHash.equals(contact.destHash, ignoreCase = true) }
        AlertDialog(
            onDismissRequest = { showIntroduce = false },
            title = { Text(tr("contact_introduce_to")) },
            text = {
                LazyColumn(modifier = Modifier.fillMaxWidth()) {
                    items(candidates, key = { it.destHash }) { target ->
                        SharedActionRow(
                            headlineContent = { Text(target.displayName) },
                            leadingContent = { SharedRelaisAvatar(name = target.displayName, idHint = target.destHash, size = 34.dp) },
                            onClick = { showIntroduce = false; onIntroducePeer(target) },
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showIntroduce = false }, modifier = Modifier.handCursor()) { Text(tr("action_cancel")) } },
        )
    }

    if (showLoraHelp && mediaProfile != null) {
        SharedLoraMediaConstraintsDialog(mediaProfile.fallbackReason) { showLoraHelp = false }
    }
}

@Composable
fun SharedGroupInfoPane(
    group: SharedGroup,
    members: List<SharedGroupMember>,
    myDestHex: String,
    trustedContacts: List<SharedContact>,
    useTrailingCloseButton: Boolean,
    onRenameGroup: (String) -> Unit,
    onAddContactToGroup: (String) -> Unit,
    onAddMemberToContacts: (SharedGroupMember) -> Unit,
    onLeaveGroup: () -> Unit,
    onClose: () -> Unit,
) {
    var showRename by remember { mutableStateOf(false) }
    var showAddMember by remember { mutableStateOf(false) }
    val memberSet = remember(members) { members.map { it.memberDestHash.lowercase() }.toSet() }
    val trustedSet = remember(trustedContacts) { trustedContacts.map { it.destHash.lowercase() }.toSet() }
    val available = remember(trustedContacts, memberSet) { trustedContacts.filter { it.destHash.lowercase() !in memberSet } }

    Scaffold(
        topBar = {
            SharedOverlayTopBar(title = tr("group_info_title"), useTrailingCloseButton = useTrailingCloseButton, onCloseOrBack = onClose)
        },
    ) { innerPadding ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(innerPadding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item(key = "header") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SharedRelaisAvatar(name = group.name, idHint = group.groupId, size = 56.dp)
                    Text(group.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    IconButton(onClick = { showRename = true }, modifier = Modifier.handCursor()) { Icon(Icons.Default.Edit, contentDescription = tr("group_rename")) }
                }
            }
            if (available.isNotEmpty()) {
                item(key = "add_btn") {
                    SharedActionRow(
                        headlineContent = { Text(tr("group_add_member")) },
                        leadingContent = { Icon(Icons.Default.GroupAdd, null) },
                        onClick = { showAddMember = true },
                    )
                }
            }
            items(members, key = { it.memberDestHash }) { m ->
                val isSelf = m.memberDestHash.equals(myDestHex, ignoreCase = true)
                val isKnown = m.memberDestHash.lowercase() in trustedSet
                ListItem(
                    headlineContent = { Text(m.displayName.ifBlank { m.memberDestHash.take(10) }) },
                    supportingContent = { Text(LxmaUriCodec.formatShortHash(m.memberDestHash), fontFamily = FontFamily.Monospace) },
                    leadingContent = { SharedRelaisAvatar(name = m.displayName.ifBlank { m.memberDestHash }, idHint = m.memberDestHash, size = 38.dp) },
                    trailingContent = {
                        if (!isSelf && !isKnown) {
                            IconButton(onClick = { onAddMemberToContacts(m) }, modifier = Modifier.handCursor()) {
                                Icon(Icons.Default.PersonAdd, contentDescription = tr("action_add_contact"))
                            }
                        }
                    },
                )
            }
            item(key = "leave") {
                SharedSectionDivider()
                SharedActionRow(
                    headlineContent = { Text(tr("group_leave"), color = MaterialTheme.colorScheme.error) },
                    leadingContent = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) },
                    onClick = onLeaveGroup,
                )
            }
        }
    }

    if (showRename) {
        var name by remember(group.name) { mutableStateOf(group.name) }
        AlertDialog(
            onDismissRequest = { showRename = false },
            title = { Text(tr("group_rename")) },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true) },
            confirmButton = { Button(enabled = name.isNotBlank(), onClick = { showRename = false; onRenameGroup(name.trim()) }, modifier = Modifier.handCursor(name.isNotBlank())) { Text(tr("action_save")) } },
            dismissButton = { TextButton(onClick = { showRename = false }, modifier = Modifier.handCursor()) { Text(tr("action_cancel")) } },
        )
    }

    if (showAddMember) {
        AlertDialog(
            onDismissRequest = { showAddMember = false },
            title = { Text(tr("group_add_member")) },
            text = {
                LazyColumn(modifier = Modifier.fillMaxWidth()) {
                    items(available, key = { it.destHash }) { c ->
                        SharedActionRow(
                            headlineContent = { Text(c.displayName) },
                            leadingContent = { SharedRelaisAvatar(name = c.displayName, idHint = c.destHash, size = 34.dp) },
                            onClick = { showAddMember = false; onAddContactToGroup(c.destHash) },
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showAddMember = false }, modifier = Modifier.handCursor()) { Text(tr("action_cancel")) } },
        )
    }
}

private enum class SharedMediaTab { ALL, IMAGES, FILES, AUDIO }

@Composable
fun SharedMediaGalleryPane(
    contactName: String,
    messages: List<SharedMessage>,
    isSelfNote: Boolean,
    imageLoader: (String) -> ImageBitmap?,
    onOpenImage: (SharedMessage) -> Unit,
    onSaveAttachment: (SharedMessage) -> Unit,
    onBackToProfile: () -> Unit,
    onClosePanel: (() -> Unit)?,
    onOpenAttachment: (SharedMessage) -> Unit = {},
) {
    var selectedFilter by remember { mutableStateOf(SharedMediaTab.ALL) }
    val filtered = remember(messages, selectedFilter) {
        messages.filter { m ->
            when (selectedFilter) {
                SharedMediaTab.ALL -> m.kind == SharedMessageKind.IMAGE || m.kind == SharedMessageKind.VIDEO || m.kind == SharedMessageKind.FILE || m.kind == SharedMessageKind.AUDIO
                SharedMediaTab.IMAGES -> m.kind == SharedMessageKind.IMAGE || m.kind == SharedMessageKind.VIDEO
                SharedMediaTab.FILES -> m.kind == SharedMessageKind.FILE
                SharedMediaTab.AUDIO -> m.kind == SharedMessageKind.AUDIO
            }
        }
    }

    Scaffold(
        topBar = {
            SharedOverlayTopBar(
                title = tr("shared_media_title"),
                subtitle = contactName,
                useTrailingCloseButton = isSelfNote && onClosePanel != null,
                onCloseOrBack = if (isSelfNote && onClosePanel != null) onClosePanel else onBackToProfile,
                onClosePanel = if (!isSelfNote) onClosePanel else null,
            )
        },
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(SharedMediaTab.entries, key = { it.name }) { tab ->
                    SharedFilterChip(
                        selected = selectedFilter == tab,
                        onClick = { selectedFilter = tab },
                        label = {
                            val key = when (tab) {
                                SharedMediaTab.ALL -> "shared_media_filter_all"
                                SharedMediaTab.IMAGES -> "shared_media_filter_photos"
                                SharedMediaTab.FILES -> "shared_media_filter_files"
                                SharedMediaTab.AUDIO -> "shared_media_filter_voice"
                            }
                            Text(tr(key))
                        },
                    )
                }
            }
            if (filtered.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text(tr("contact_shared_media_empty"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(filtered, key = { it.messageHash }) { m ->
                        if (m.kind == SharedMessageKind.IMAGE) {
                            val bmp = remember(m.attachmentPath) { imageLoader(m.attachmentPath) }
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp,
                                    contentDescription = m.attachmentName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).handCursor().clickable { onOpenImage(m) },
                                )
                            }
                        } else {
                            val openable = m.kind == SharedMessageKind.VIDEO || m.kind == SharedMessageKind.FILE
                            ListItem(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .handCursor(openable)
                                    .clickable(enabled = openable) { onOpenAttachment(m) },
                                headlineContent = { Text(m.attachmentName.ifBlank { m.kind.name }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                supportingContent = { Text(formatAttachmentSize(m.attachmentSizeBytes)) },
                                leadingContent = {
                                    Icon(
                                        when (m.kind) {
                                            SharedMessageKind.VIDEO -> Icons.Default.Videocam
                                            SharedMessageKind.AUDIO -> Icons.Default.PlayArrow
                                            else -> Icons.Default.AttachFile
                                        },
                                        contentDescription = null,
                                    )
                                },
                                trailingContent = {
                                    IconButton(onClick = { onSaveAttachment(m) }, modifier = Modifier.handCursor()) { Icon(Icons.Default.Download, contentDescription = tr("action_download")) }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
