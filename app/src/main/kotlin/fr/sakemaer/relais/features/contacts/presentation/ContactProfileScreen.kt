package fr.sakemaer.relais.features.contacts.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.features.location.domain.model.LiveLocationSession
import fr.sakemaer.relais.features.location.presentation.OutboundLiveLocationCard
import fr.sakemaer.relais.features.media.domain.EffectiveMediaProfile
import fr.sakemaer.relais.shared.ui.components.SharedActionRow
import fr.sakemaer.relais.shared.ui.components.SharedContactMediaQualityCard
import fr.sakemaer.relais.shared.ui.components.SharedDestructiveConfirmDialog
import fr.sakemaer.relais.shared.ui.components.SharedLoraMediaConstraintsDialog
import fr.sakemaer.relais.shared.ui.components.SharedSectionDivider
import fr.sakemaer.relais.ui.components.RelaisAvatar
import fr.sakemaer.relais.ui.navigation.relaisSharedAvatar
import fr.sakemaer.relais.ui.navigation.relaisSharedTitle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactProfileScreen(
    contact: ContactModel,
    otherTrustedContacts: List<ContactModel>,
    hasTelemetry: Boolean = false,
    isTelemetryLiveNow: Boolean = false,
    activeOutboundLiveSession: LiveLocationSession? = null,
    announcedNameOverride: String? = null,
    sharedMediaCount: Int = 0,
    onCall: () -> Unit,
    onRename: (String) -> Unit = {},
    onClearCustomName: () -> Unit = {},
    onShareLocation: () -> Unit,
    onStopLiveLocation: () -> Unit = {},
    onViewTelemetry: () -> Unit = {},
    onOpenSharedMedia: () -> Unit = {},
    onIntroduceTo: (otherDestHash: String, note: String) -> Unit,
    onBlock: () -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit,
    onAcceptContact: (() -> Unit)? = null,
    useTrailingCloseButton: Boolean = false,
    effectiveMediaProfile: EffectiveMediaProfile? = null,
) {
    var showIntroduceDialog by remember { mutableStateOf(false) }
    var showSecurityCode by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var showLoraMediaHelp by remember { mutableStateOf(false) }
    val emittedName = announcedNameOverride?.takeIf { it.isNotBlank() } ?: contact.announcedName

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.contact_profile_title)) },
                navigationIcon = {
                    if (!useTrailingCloseButton) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_close))
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { showRenameDialog = true }) {
                        Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.contact_rename))
                    }
                    if (useTrailingCloseButton) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_close))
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
            RelaisAvatar(
                name = contact.displayName,
                idHint = contact.destHash,
                size = 80.dp,
                modifier = Modifier.relaisSharedAvatar(contact.destHash),
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = contact.displayName,
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.relaisSharedTitle(contact.destHash),
            )
            if (contact.customName.isNotBlank() &&
                emittedName.isNotBlank() &&
                !emittedName.equals(contact.customName, ignoreCase = true)
            ) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.contact_announced_name_sub, emittedName),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(16.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    FilledTonalIconButton(onClick = onCall) {
                        Icon(Icons.Default.Call, contentDescription = stringResource(R.string.contact_call))
                    }
                    Text(
                        stringResource(R.string.contact_call),
                        style = MaterialTheme.typography.labelMedium,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val isSharingOutbound = activeOutboundLiveSession != null
                    FilledTonalIconButton(
                        onClick = onShareLocation,
                        colors = if (isSharingOutbound) {
                            IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = Color(0xFF22A06B).copy(alpha = 0.18f),
                                contentColor = Color(0xFF22A06B),
                            )
                        } else {
                            IconButtonDefaults.filledTonalIconButtonColors()
                        },
                    ) {
                        Icon(Icons.Default.MyLocation, contentDescription = stringResource(R.string.contact_share_location))
                    }
                    Text(
                        stringResource(R.string.contact_share_location),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isSharingOutbound) Color(0xFF22A06B) else MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (isTelemetryLiveNow) {
                        FilledIconButton(onClick = onViewTelemetry) {
                            Icon(Icons.Default.Sensors, contentDescription = stringResource(R.string.contact_view_telemetry))
                        }
                    } else {
                        FilledTonalIconButton(onClick = onViewTelemetry) {
                            Icon(Icons.Default.Sensors, contentDescription = stringResource(R.string.contact_view_telemetry))
                        }
                    }
                    Text(
                        stringResource(R.string.contact_view_telemetry),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (hasTelemetry && isTelemetryLiveNow) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                    )
                }
            }

            if (activeOutboundLiveSession != null) {
                Spacer(Modifier.height(16.dp))
                OutboundLiveLocationCard(
                    session = activeOutboundLiveSession,
                    onStop = onStopLiveLocation,
                    onClick = onShareLocation,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }

            Spacer(Modifier.height(12.dp))
            if (effectiveMediaProfile != null) {
                SharedContactMediaQualityCard(
                    profile = effectiveMediaProfile,
                    onClickLoraHelp = { showLoraMediaHelp = true },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
            SharedSectionDivider()

            val rowMod = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
            SharedActionRow(
                headlineContent = { Text(stringResource(R.string.contact_shared_media)) },
                supportingContent = {
                    Text(
                        if (sharedMediaCount > 0) {
                            stringResource(R.string.contact_shared_media_count, sharedMediaCount)
                        } else {
                            stringResource(R.string.contact_shared_media_empty)
                        },
                    )
                },
                leadingContent = { Icon(Icons.Default.PhotoLibrary, contentDescription = null) },
                trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
                onClick = onOpenSharedMedia,
                modifier = rowMod,
            )
            if (otherTrustedContacts.isNotEmpty()) {
                SharedActionRow(
                    headlineContent = { Text(stringResource(R.string.contact_introduce_to)) },
                    supportingContent = { Text(stringResource(R.string.contact_introduce_subtitle)) },
                    leadingContent = { Icon(Icons.Default.People, contentDescription = null) },
                    onClick = { showIntroduceDialog = true },
                    modifier = rowMod,
                )
            }
            SharedActionRow(
                headlineContent = { Text(stringResource(R.string.contact_security_code)) },
                leadingContent = { Icon(Icons.Default.VerifiedUser, contentDescription = null) },
                onClick = { showSecurityCode = !showSecurityCode },
                modifier = rowMod,
            )
            if (showSecurityCode) {
                val grouped = remember(contact.destHash) {
                    contact.destHash.uppercase().chunked(4).joinToString(" ")
                }
                Text(
                    text = grouped,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
            }

            SharedSectionDivider()

            if (contact.trustLevel != fr.sakemaer.relais.features.contacts.domain.model.ContactTrustLevel.TRUSTED && onAcceptContact != null) {
                SharedActionRow(
                    headlineContent = { Text(stringResource(R.string.contact_add_to_contacts)) },
                    leadingContent = { Icon(Icons.Default.PersonAdd, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                    onClick = onAcceptContact,
                    modifier = rowMod,
                )
            }
            SharedActionRow(
                headlineContent = {
                    Text(stringResource(R.string.action_block), color = MaterialTheme.colorScheme.error)
                },
                leadingContent = {
                    Icon(Icons.Default.Block, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                },
                onClick = onBlock,
                modifier = rowMod,
            )
            SharedActionRow(
                headlineContent = {
                    Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
                },
                leadingContent = {
                    Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                },
                onClick = { showDeleteConfirm = true },
                modifier = rowMod,
            )
        }
    }

    if (showIntroduceDialog) {
        IntroducePickDialog(
            targetName = contact.displayName,
            candidates = otherTrustedContacts,
            onConfirm = { otherDest, note ->
                showIntroduceDialog = false
                onIntroduceTo(otherDest, note)
            },
            onDismiss = { showIntroduceDialog = false },
        )
    }

    if (showRenameDialog) {
        RenameContactDialog(
            currentCustomName = contact.customName,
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
            title = stringResource(R.string.action_delete),
            body = stringResource(R.string.contact_delete_confirm),
            confirmLabel = stringResource(R.string.action_delete),
            cancelLabel = stringResource(R.string.action_cancel),
            onConfirm = {
                showDeleteConfirm = false
                onDelete()
            },
            onDismiss = { showDeleteConfirm = false },
        )
    }

    if (showLoraMediaHelp && effectiveMediaProfile != null) {
        SharedLoraMediaConstraintsDialog(effectiveMediaProfile.fallbackReason) { showLoraMediaHelp = false }
    }
}
