package fr.sakemaer.relais.shared.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.shared.core.SharedAppSettings
import fr.sakemaer.relais.shared.core.SharedChangelog
import fr.sakemaer.relais.shared.core.SharedConstants
import fr.sakemaer.relais.shared.core.SharedContact
import fr.sakemaer.relais.shared.core.SharedOpenSourceNotices
import fr.sakemaer.relais.shared.ui.components.SharedActionRow
import fr.sakemaer.relais.shared.ui.components.SharedFilterChip
import fr.sakemaer.relais.shared.ui.components.SharedRelaisAvatar
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.shell.SharedSettingsSubRoute
import fr.sakemaer.relais.shared.ui.theme.LocalSharedLanguageTag
import fr.sakemaer.relais.shared.ui.theme.SharedThemeMode
import fr.sakemaer.relais.shared.ui.theme.tr

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedSettingsWorkspace(
    subRoute: SharedSettingsSubRoute,
    settings: SharedAppSettings,
    lxmfDestHex: String,
    blockedContacts: List<SharedContact>,
    onNavigateSub: (SharedSettingsSubRoute) -> Unit,
    onSaveDisplayName: (String) -> Unit,
    onCopyAddress: (String) -> Unit,
    onOpenMyQr: () -> Unit,
    onChangeTheme: (SharedThemeMode) -> Unit,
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
            lxmfDestHex = lxmfDestHex,
            onSaveDisplayName = onSaveDisplayName,
            onCopyAddress = onCopyAddress,
            onOpenMyQr = onOpenMyQr,
            onChangeTheme = onChangeTheme,
            onOpenPrivacy = { onNavigateSub(SharedSettingsSubRoute.PRIVACY) },
            onOpenBackup = { onNavigateSub(SharedSettingsSubRoute.BACKUP) },
            onOpenAdvanced = onOpenAdvanced,
            onOpenLicenses = { onNavigateSub(SharedSettingsSubRoute.LICENSES) },
            onOpenChangelog = { onNavigateSub(SharedSettingsSubRoute.CHANGELOG) },
        )
        SharedSettingsSubRoute.PRIVACY -> SettingsSubScaffold(tr("settings_privacy"), { onNavigateSub(SharedSettingsSubRoute.MAIN) }) {
            ListItem(
                headlineContent = { Text(tr("privacy_unknown_messages")) },
                supportingContent = { Text(tr("privacy_unknown_messages_sub")) },
                trailingContent = { Switch(checked = settings.privacy.allowUnknownMessages, onCheckedChange = onToggleUnknownMessages, modifier = Modifier.handCursor()) },
            )
            ListItem(
                headlineContent = { Text(tr("privacy_unknown_calls")) },
                supportingContent = { Text(tr("privacy_unknown_calls_sub")) },
                trailingContent = { Switch(checked = settings.privacy.allowUnknownCalls, onCheckedChange = onToggleUnknownCalls, modifier = Modifier.handCursor()) },
            )
            ListItem(
                headlineContent = { Text(tr("privacy_typing_indicators")) },
                supportingContent = { Text(tr("privacy_typing_indicators_sub")) },
                trailingContent = { Switch(checked = settings.privacy.typingIndicatorsEnabled, onCheckedChange = onToggleTyping, modifier = Modifier.handCursor()) },
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            Text(tr("privacy_blocked_title"), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            if (blockedContacts.isEmpty()) {
                Text(tr("privacy_blocked_empty"), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
            } else {
                blockedContacts.forEach { c ->
                    ListItem(
                        headlineContent = { Text(c.displayName) },
                        trailingContent = { TextButton(onClick = { onUnblockContact(c.destHash) }, modifier = Modifier.handCursor()) { Text(tr("privacy_unblock")) } },
                    )
                }
            }
        }
        SharedSettingsSubRoute.BACKUP -> BackupSubPane(
            onBack = { onNavigateSub(SharedSettingsSubRoute.MAIN) },
            onExportBackup = onExportBackup,
            onImportBackup = onImportBackup,
        )
        SharedSettingsSubRoute.LICENSES -> SettingsSubScaffold(tr("settings_licenses"), { onNavigateSub(SharedSettingsSubRoute.MAIN) }) {
            SharedOpenSourceNotices.desktopLibraries.forEach { lib ->
                Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${lib.name} (${lib.version})", style = MaterialTheme.typography.titleSmall)
                        Text("${lib.author} · ${lib.license.spdxLabel}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text(lib.description, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        SharedSettingsSubRoute.CHANGELOG -> SettingsSubScaffold(tr("settings_changelog"), { onNavigateSub(SharedSettingsSubRoute.MAIN) }) {
            val lang = LocalSharedLanguageTag.current
            SharedChangelog.releases.forEach { rel ->
                Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("v${rel.version} · ${rel.date}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text(rel.title.resolve(lang), style = MaterialTheme.typography.titleMedium)
                        rel.items.forEach { item -> Text("• ${item.resolve(lang)}", style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsMainPane(
    settings: SharedAppSettings,
    lxmfDestHex: String,
    onSaveDisplayName: (String) -> Unit,
    onCopyAddress: (String) -> Unit,
    onOpenMyQr: () -> Unit,
    onChangeTheme: (SharedThemeMode) -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenAdvanced: () -> Unit,
    onOpenLicenses: () -> Unit,
    onOpenChangelog: () -> Unit,
) {
    var nameDraft by remember(settings.displayName) { mutableStateOf(settings.displayName) }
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
            SharedActionRow(headlineContent = { Text(tr("settings_privacy")) }, leadingContent = { Icon(Icons.Default.Security, null) }, onClick = onOpenPrivacy)
            SharedActionRow(headlineContent = { Text(tr("settings_backup")) }, leadingContent = { Icon(Icons.Default.Save, null) }, onClick = onOpenBackup)
            SharedActionRow(headlineContent = { Text(tr("settings_advanced")) }, leadingContent = { Icon(Icons.Default.Build, null) }, onClick = onOpenAdvanced)
            SharedActionRow(headlineContent = { Text(tr("settings_licenses")) }, leadingContent = { Icon(Icons.Default.Info, null) }, onClick = onOpenLicenses)
            SharedActionRow(headlineContent = { Text(tr("settings_changelog")) }, supportingContent = { Text("v${SharedConstants.APP_VERSION}") }, leadingContent = { Icon(Icons.Default.History, null) }, onClick = onOpenChangelog)
        }
    }
}

@Composable
private fun BackupSubPane(
    onBack: () -> Unit,
    onExportBackup: (String) -> Unit,
    onImportBackup: (String) -> Unit,
) {
    var askExportPass by remember { mutableStateOf(false) }
    var askImportPass by remember { mutableStateOf(false) }

    SettingsSubScaffold(tr("settings_backup"), onBack) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(tr("settings_backup_sub"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = { askExportPass = true }, modifier = Modifier.fillMaxWidth().handCursor()) {
                Icon(Icons.Default.Download, null, Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text(tr("backup_export"))
            }
            OutlinedButton(onClick = { askImportPass = true }, modifier = Modifier.fillMaxWidth().handCursor()) {
                Icon(Icons.Default.UploadFile, null, Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text(tr("backup_import"))
            }
        }
    }

    if (askExportPass || askImportPass) {
        var pass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { askExportPass = false; askImportPass = false },
            title = { Text(tr("backup_passphrase")) },
            text = {
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    label = { Text(tr("backup_passphrase_hint")) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                )
            },
            confirmButton = {
                Button(
                    enabled = pass.length >= 4,
                    onClick = {
                        val isExport = askExportPass
                        askExportPass = false; askImportPass = false
                        if (isExport) onExportBackup(pass) else onImportBackup(pass)
                    },
                    modifier = Modifier.handCursor(pass.length >= 4),
                ) { Text(tr("action_continue")) }
            },
            dismissButton = { TextButton(onClick = { askExportPass = false; askImportPass = false }, modifier = Modifier.handCursor()) { Text(tr("action_cancel")) } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSubScaffold(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { IconButton(onClick = onBack, modifier = Modifier.handCursor()) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("action_close")) } },
            )
        },
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding).verticalScroll(rememberScrollState())) {
            content()
        }
    }
}
