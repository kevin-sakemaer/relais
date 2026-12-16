package fr.sakemaer.relais.shared.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.features.media.domain.EffectiveMediaProfile
import fr.sakemaer.relais.shared.core.SharedContact
import fr.sakemaer.relais.shared.ui.components.SharedActionRow
import fr.sakemaer.relais.shared.ui.components.SharedContactMediaQualityCard
import fr.sakemaer.relais.shared.ui.components.SharedDestructiveConfirmDialog
import fr.sakemaer.relais.shared.ui.components.SharedRelaisAvatar
import fr.sakemaer.relais.shared.ui.components.SharedSectionDivider
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.theme.tr

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedContactProfileScreen(
    destHash: String,
    displayName: String,
    customName: String,
    announcedName: String,
    isTrusted: Boolean,
    otherTrustedContacts: List<SharedContact>,
    hasTelemetry: Boolean = false,
    isTelemetryLiveNow: Boolean = false,
    isSharingOutboundLiveLocation: Boolean = false,
    announcedNameOverride: String? = null,
    sharedMediaCount: Int = 0,
    onCall: () -> Unit,
    onCopyAddress: () -> Unit = {},
    onRename: (String) -> Unit = {},
    onClearCustomName: () -> Unit = {},
    onShareLocation: (() -> Unit)? = null,
    onViewTelemetry: () -> Unit = {},
    onOpenSharedMedia: () -> Unit = {},
    onIntroduceTo: (otherDestHash: String, note: String) -> Unit = { _, _ -> },
    onBlock: () -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit,
    onAcceptContact: (() -> Unit)? = null,
    useTrailingCloseButton: Boolean = false,
    effectiveMediaProfile: EffectiveMediaProfile? = null,
    avatarModifier: Modifier = Modifier,
    titleModifier: Modifier = Modifier,
    outboundLiveLocationSlot: (@Composable () -> Unit)? = null,
) {
    var showIntroduceDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    val emittedName = announcedNameOverride?.takeIf { it.isNotBlank() } ?: announcedName

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr("contact_profile_title")) },
                navigationIcon = {
                    if (!useTrailingCloseButton) {
                        IconButton(onClick = onBack, modifier = Modifier.handCursor()) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("action_close"))
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { showRenameDialog = true }, modifier = Modifier.handCursor()) {
                        Icon(Icons.Default.Edit, contentDescription = tr("contact_rename"))
                    }
                    if (useTrailingCloseButton) {
                        IconButton(onClick = onBack, modifier = Modifier.handCursor()) {
                            Icon(Icons.Default.Close, contentDescription = tr("action_close"))
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SharedRelaisAvatar(name = displayName, idHint = destHash, size = 80.dp, modifier = avatarModifier)
            Spacer(Modifier.height(12.dp))
            Text(
                text = displayName,
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
                modifier = titleModifier.padding(horizontal = 24.dp),
            )
            if (customName.isNotBlank() &&
                emittedName.isNotBlank() &&
                !emittedName.equals(customName, ignoreCase = true)
            ) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = tr("contact_announced_name_sub", emittedName),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
            }
            Spacer(Modifier.height(6.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier
                    .padding(horizontal = 24.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onCopyAddress)
                    .handCursor(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = destHash,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = tr("action_copy"),
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(16.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ProfileQuickActionButton(
                    icon = Icons.Default.Call,
                    label = tr("contact_call"),
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    onClick = onCall,
                    modifier = Modifier.weight(1f),
                )
                if (onShareLocation != null) {
                    val liveColor = Color(0xFF22A06B)
                    ProfileQuickActionButton(
                        icon = Icons.Default.MyLocation,
                        label = tr("contact_share_location"),
                        containerColor = if (isSharingOutboundLiveLocation) liveColor.copy(alpha = 0.18f) else MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = if (isSharingOutboundLiveLocation) liveColor else MaterialTheme.colorScheme.onSecondaryContainer,
                        labelColor = if (isSharingOutboundLiveLocation) liveColor else MaterialTheme.colorScheme.onSurface,
                        onClick = onShareLocation,
                        modifier = Modifier.weight(1f),
                    )
                }
                ProfileQuickActionButton(
                    icon = Icons.Default.Sensors,
                    label = tr("contact_view_telemetry"),
                    containerColor = if (isTelemetryLiveNow) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = if (isTelemetryLiveNow) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer,
                    labelColor = if (hasTelemetry && isTelemetryLiveNow) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    onClick = onViewTelemetry,
                    modifier = Modifier.weight(1f),
                )
            }

            if (outboundLiveLocationSlot != null) {
                Spacer(Modifier.height(16.dp))
                outboundLiveLocationSlot()
            }

            Spacer(Modifier.height(12.dp))
            if (effectiveMediaProfile != null) {
                SharedContactMediaQualityCard(
                    profile = effectiveMediaProfile,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
            SharedSectionDivider()

            val rowMod = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
            SharedActionRow(
                headlineContent = { Text(tr("contact_shared_media")) },
                supportingContent = {
                    Text(if (sharedMediaCount > 0) tr("contact_shared_media_count", sharedMediaCount) else tr("contact_shared_media_empty"))
                },
                leadingContent = { Icon(Icons.Default.PhotoLibrary, contentDescription = null) },
                trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
                onClick = onOpenSharedMedia,
                modifier = rowMod,
            )
            if (otherTrustedContacts.isNotEmpty()) {
                SharedActionRow(
                    headlineContent = { Text(tr("contact_introduce_to")) },
                    supportingContent = { Text(tr("contact_introduce_subtitle")) },
                    leadingContent = { Icon(Icons.Default.People, contentDescription = null) },
                    onClick = { showIntroduceDialog = true },
                    modifier = rowMod,
                )
            }

            SharedSectionDivider()

            if (!isTrusted && onAcceptContact != null) {
                SharedActionRow(
                    headlineContent = { Text(tr("contact_add_to_contacts")) },
                    leadingContent = { Icon(Icons.Default.PersonAdd, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                    onClick = onAcceptContact,
                    modifier = rowMod,
                )
            }
            SharedActionRow(
                headlineContent = { Text(tr("action_block"), color = MaterialTheme.colorScheme.error) },
                leadingContent = { Icon(Icons.Default.Block, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                onClick = onBlock,
                modifier = rowMod,
            )
            SharedActionRow(
                headlineContent = { Text(tr("action_delete"), color = MaterialTheme.colorScheme.error) },
                leadingContent = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                onClick = { showDeleteConfirm = true },
                modifier = rowMod,
            )
        }
    }

    if (showIntroduceDialog) {
        SharedIntroduceContactDialog(
            targetName = displayName,
            candidates = otherTrustedContacts,
            onConfirm = { otherDest, note ->
                showIntroduceDialog = false
                onIntroduceTo(otherDest, note)
            },
            onDismiss = { showIntroduceDialog = false },
        )
    }

    if (showRenameDialog) {
        SharedRenameContactDialog(
            currentCustomName = customName,
            announcedName = emittedName,
            onConfirm = { newName ->
                showRenameDialog = false
                onRename(newName)
            },
            onClearCustomName = {
                showRenameDialog = false
                onClearCustomName()
            },
            onDismiss = { showRenameDialog = false },
        )
    }

    if (showDeleteConfirm) {
        SharedDestructiveConfirmDialog(
            title = tr("action_delete"),
            body = tr("contact_delete_confirm"),
            confirmLabel = tr("action_delete"),
            cancelLabel = tr("action_cancel"),
            onConfirm = {
                showDeleteConfirm = false
                onDelete()
            },
            onDismiss = { showDeleteConfirm = false },
        )
    }
}

@Composable
private fun ProfileQuickActionButton(
    icon: ImageVector,
    label: String,
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    labelColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .handCursor()
            .padding(vertical = 8.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Surface(
            modifier = Modifier.size(40.dp),
            shape = CircleShape,
            color = containerColor,
            contentColor = contentColor,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(imageVector = icon, contentDescription = label, modifier = Modifier.size(22.dp))
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = labelColor,
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
    }
}
