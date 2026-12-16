package fr.sakemaer.relais.shared.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.features.media.domain.MediaQualityMode
import fr.sakemaer.relais.shared.core.SharedAppSettings
import fr.sakemaer.relais.shared.core.SharedConstants
import fr.sakemaer.relais.shared.core.SharedContact
import fr.sakemaer.relais.shared.core.SharedOpenSourceNotices
import fr.sakemaer.relais.shared.ui.components.SharedActionRow
import fr.sakemaer.relais.shared.ui.components.SharedFilterChip
import fr.sakemaer.relais.shared.ui.components.SharedHighQualityBlockedByLoraDialog
import fr.sakemaer.relais.shared.ui.components.SharedMediaQualityPickerDialog
import fr.sakemaer.relais.shared.ui.components.SharedRelaisAvatar
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.components.mediaQualityLabelKey
import fr.sakemaer.relais.shared.ui.components.mediaQualitySubKey
import fr.sakemaer.relais.shared.ui.shell.SharedSettingsSubRoute
import fr.sakemaer.relais.shared.ui.theme.SharedThemeMode
import fr.sakemaer.relais.shared.ui.theme.tr

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedSettingsWorkspace(
    subRoute: SharedSettingsSubRoute,
    settings: SharedAppSettings,
    hasEnabledLoraInterface: Boolean = false,
    lxmfDestHex: String,
    blockedContacts: List<SharedContact>,
    onNavigateSub: (SharedSettingsSubRoute) -> Unit,
    onSaveDisplayName: (String) -> Unit,
    onCopyAddress: (String) -> Unit,
    onOpenMyQr: () -> Unit,
    onChangeTheme: (SharedThemeMode) -> Unit,
    onSelectMediaQuality: (MediaQualityMode, Boolean) -> Unit = { _, _ -> },
    onToggleUnknownMessages: (Boolean) -> Unit,
    onToggleUnknownCalls: (Boolean) -> Unit,
    onToggleTyping: (Boolean) -> Unit,
    onUnblockContact: (String) -> Unit,
    onExportBackup: (String) -> Unit,
    onImportBackup: (String) -> Unit,
    onOpenAdvanced: () -> Unit,
) {
    when (subRoute) {
        SharedSettingsSubRoute.BACKGROUND,
        SharedSettingsSubRoute.MAIN -> SettingsMainPane(
            settings = settings,
            hasEnabledLoraInterface = hasEnabledLoraInterface,
            lxmfDestHex = lxmfDestHex,
            onSaveDisplayName = onSaveDisplayName,
            onCopyAddress = onCopyAddress,
            onOpenMyQr = onOpenMyQr,
            onChangeTheme = onChangeTheme,
            onSelectMediaQuality = onSelectMediaQuality,
            onOpenPrivacy = { onNavigateSub(SharedSettingsSubRoute.PRIVACY) },
            onOpenBackup = { onNavigateSub(SharedSettingsSubRoute.BACKUP) },
            onOpenAdvanced = onOpenAdvanced,
            onOpenLicenses = { onNavigateSub(SharedSettingsSubRoute.LICENSES) },
            onOpenChangelog = { onNavigateSub(SharedSettingsSubRoute.CHANGELOG) },
        )
        SharedSettingsSubRoute.PRIVACY -> SharedPrivacySettingsScreen(
            settings = settings.privacy,
            blockedContacts = blockedContacts,
            onToggleAllowUnknownMessages = onToggleUnknownMessages,
            onToggleAllowUnknownCalls = onToggleUnknownCalls,
            onToggleTypingIndicators = onToggleTyping,
            onUnblockContact = onUnblockContact,
            onBack = { onNavigateSub(SharedSettingsSubRoute.MAIN) },
        )
        SharedSettingsSubRoute.BACKUP -> SharedBackupScreen(
            onExportBackup = { pass, _ -> onExportBackup(pass) },
            onImportBackup = { pass, _ -> onImportBackup(pass) },
            onBack = { onNavigateSub(SharedSettingsSubRoute.MAIN) },
        )
        SharedSettingsSubRoute.LICENSES -> SharedOpenSourceLicensesScreen(
            libraries = SharedOpenSourceNotices.desktopLibraries,
            onBack = { onNavigateSub(SharedSettingsSubRoute.MAIN) },
        )
        SharedSettingsSubRoute.CHANGELOG -> SharedChangelogScreen(
            onBack = { onNavigateSub(SharedSettingsSubRoute.MAIN) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsMainPane(
    settings: SharedAppSettings,
    hasEnabledLoraInterface: Boolean,
    lxmfDestHex: String,
    onSaveDisplayName: (String) -> Unit,
    onCopyAddress: (String) -> Unit,
    onOpenMyQr: () -> Unit,
    onChangeTheme: (SharedThemeMode) -> Unit,
    onSelectMediaQuality: (MediaQualityMode, Boolean) -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenAdvanced: () -> Unit,
    onOpenLicenses: () -> Unit,
    onOpenChangelog: () -> Unit,
) {
    var nameDraft by remember(settings.displayName) { mutableStateOf(settings.displayName) }
    var showMediaQualityDialog by remember { mutableStateOf(false) }
    var showHighQualityLoraConfirm by remember { mutableStateOf(false) }
    val currentTheme = SharedThemeMode.fromCode(settings.themeModeCode)

    Scaffold(topBar = { TopAppBar(title = { Text(tr("settings_title")) }) }) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SharedRelaisAvatar(name = settings.displayName.ifBlank { "R" }, idHint = lxmfDestHex, size = 56.dp)
                OutlinedTextField(
                    value = nameDraft,
                    onValueChange = { nameDraft = it },
                    label = { Text(tr("onboarding_name_label")) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    enabled = nameDraft.isNotBlank() && nameDraft.trim() != settings.displayName,
                    onClick = { onSaveDisplayName(nameDraft.trim()) },
                    modifier = Modifier.handCursor(nameDraft.isNotBlank() && nameDraft.trim() != settings.displayName),
                ) {
                    Text(tr("action_save"))
                }
            }
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(tr("adv_id_lxmf"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text(lxmfDestHex, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick = { onCopyAddress(lxmfDestHex) }, modifier = Modifier.handCursor()) { Icon(Icons.Default.ContentCopy, tr("action_copy")) }
                    IconButton(onClick = onOpenMyQr, modifier = Modifier.handCursor()) { Icon(Icons.Default.QrCode2, tr("contacts_my_qr")) }
                }
            }
            Text(tr("settings_appearance"), style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SharedThemeMode.entries.forEach { mode ->
                    val labelKey = when (mode) {
                        SharedThemeMode.SYSTEM -> "theme_system"
                        SharedThemeMode.LIGHT -> "theme_light"
                        SharedThemeMode.DARK -> "theme_dark"
                    }
                    SharedFilterChip(
                        selected = currentTheme == mode,
                        onClick = { onChangeTheme(mode) },
                        label = { Text(tr(labelKey)) },
                        leadingIcon = if (mode == SharedThemeMode.DARK) { { Icon(Icons.Default.DarkMode, null, Modifier.size(16.dp)) } } else null,
                    )
                }
            }
            HorizontalDivider()
            SharedActionRow(
                headlineContent = { Text(tr("settings_media_quality")) },
                supportingContent = {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(tr("settings_media_quality_sub", tr(mediaQualityLabelKey(settings.mediaQualityMode))))
                        Text(
                            text = tr(mediaQualitySubKey(settings.mediaQualityMode)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                leadingContent = { Icon(Icons.Default.Tune, null) },
                onClick = { showMediaQualityDialog = true },
            )
            SharedActionRow(headlineContent = { Text(tr("settings_privacy")) }, leadingContent = { Icon(Icons.Default.Security, null) }, onClick = onOpenPrivacy)
            SharedActionRow(headlineContent = { Text(tr("settings_backup")) }, leadingContent = { Icon(Icons.Default.Save, null) }, onClick = onOpenBackup)
            SharedActionRow(headlineContent = { Text(tr("settings_advanced")) }, leadingContent = { Icon(Icons.Default.Build, null) }, onClick = onOpenAdvanced)
            SharedActionRow(headlineContent = { Text(tr("settings_licenses")) }, leadingContent = { Icon(Icons.Default.Info, null) }, onClick = onOpenLicenses)
            SharedActionRow(headlineContent = { Text(tr("settings_changelog")) }, supportingContent = { Text("v${SharedConstants.APP_VERSION}") }, leadingContent = { Icon(Icons.Default.History, null) }, onClick = onOpenChangelog)
        }
    }
    if (showMediaQualityDialog) {
        SharedMediaQualityPickerDialog(
            currentMode = settings.mediaQualityMode,
            onSelect = { mode ->
                showMediaQualityDialog = false
                if (mode == MediaQualityMode.HIGH_ORIGINAL && hasEnabledLoraInterface) {
                    showHighQualityLoraConfirm = true
                } else {
                    onSelectMediaQuality(mode, false)
                }
            },
            onDismiss = { showMediaQualityDialog = false },
        )
    }
    if (showHighQualityLoraConfirm) {
        SharedHighQualityBlockedByLoraDialog(
            onDisableLoraAndSwitch = {
                showHighQualityLoraConfirm = false
                onSelectMediaQuality(MediaQualityMode.HIGH_ORIGINAL, true)
            },
            onKeepAuto = {
                showHighQualityLoraConfirm = false
                onSelectMediaQuality(MediaQualityMode.AUTO, false)
            },
        )
    }
}
