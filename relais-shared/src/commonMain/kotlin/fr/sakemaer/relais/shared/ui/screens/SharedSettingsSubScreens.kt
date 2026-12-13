package fr.sakemaer.relais.shared.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.shared.core.SharedChangelog
import fr.sakemaer.relais.shared.core.SharedContact
import fr.sakemaer.relais.shared.core.SharedOpenSourceLibrary
import fr.sakemaer.relais.shared.ui.components.SharedActionRow
import fr.sakemaer.relais.shared.ui.components.SharedRelaisAvatar
import fr.sakemaer.relais.shared.ui.components.SharedSectionDivider
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.theme.LocalSharedLanguageTag
import fr.sakemaer.relais.shared.ui.theme.tr

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedChangelogScreen(
    onBack: () -> Unit,
) {
    val language = LocalSharedLanguageTag.current
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr("settings_changelog")) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.handCursor()) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("action_close"))
                    }
                },
            )
        },
    ) { pad ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "intro") {
                Text(
                    text = tr("settings_changelog_intro"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            itemsIndexed(SharedChangelog.releases, key = { _, rel -> rel.version }) { index, rel ->
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(999.dp)) {
                                    Text(
                                        text = "v${rel.version}",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                                if (index == 0) {
                                    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(999.dp)) {
                                        Text(
                                            text = tr("settings_changelog_latest"),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        )
                                    }
                                }
                            }
                            Text(rel.date, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(rel.title.resolve(language), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            rel.items.forEach { item ->
                                Text(
                                    text = "• ${item.resolve(language)}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedOpenSourceLicensesScreen(
    libraries: List<SharedOpenSourceLibrary>,
    onBack: () -> Unit,
) {
    var selectedLibrary by remember { mutableStateOf<SharedOpenSourceLibrary?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr("settings_licenses")) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.handCursor()) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("action_close"))
                    }
                },
            )
        },
    ) { pad ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(pad)) {
            item(key = "intro") {
                Text(
                    text = tr("settings_licenses_intro"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
                SharedSectionDivider(verticalPadding = 6.dp)
            }
            items(libraries, key = { it.name }) { lib ->
                SharedActionRow(
                    headlineContent = { Text("${lib.name} · ${lib.version}", fontWeight = FontWeight.Medium) },
                    supportingContent = { Text("${lib.author} — ${lib.description}") },
                    trailingContent = {
                        Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(999.dp)) {
                            Text(
                                text = lib.license.spdxLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    },
                    onClick = { selectedLibrary = lib },
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
            }
        }
    }

    selectedLibrary?.let { lib ->
        AlertDialog(
            onDismissRequest = { selectedLibrary = null },
            title = { Text("${lib.name} · ${lib.version}") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("${lib.author} · ${lib.license.spdxLabel}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text(lib.url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    HorizontalDivider()
                    Text(lib.license.noticeSummary, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedLibrary = null }, modifier = Modifier.handCursor()) {
                    Text(tr("action_close"))
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedPrivacySettingsScreen(
    settings: PrivacySettings,
    blockedContacts: List<SharedContact>,
    onToggleAllowUnknownMessages: (Boolean) -> Unit,
    onToggleAllowUnknownCalls: (Boolean) -> Unit,
    onToggleTypingIndicators: (Boolean) -> Unit,
    onUnblockContact: (destHash: String) -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr("settings_privacy")) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.handCursor()) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("action_close"))
                    }
                },
            )
        },
    ) { pad ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(pad)) {
            item {
                ListItem(
                    headlineContent = { Text(tr("privacy_unknown_messages")) },
                    supportingContent = { Text(tr("privacy_unknown_messages_sub")) },
                    trailingContent = {
                        Switch(checked = settings.allowUnknownMessages, onCheckedChange = onToggleAllowUnknownMessages, modifier = Modifier.handCursor())
                    },
                )
            }
            item {
                ListItem(
                    headlineContent = { Text(tr("privacy_unknown_calls")) },
                    supportingContent = { Text(tr("privacy_unknown_calls_sub")) },
                    trailingContent = {
                        Switch(checked = settings.allowUnknownCalls, onCheckedChange = onToggleAllowUnknownCalls, modifier = Modifier.handCursor())
                    },
                )
            }
            item {
                ListItem(
                    headlineContent = { Text(tr("privacy_typing_indicators")) },
                    supportingContent = { Text(tr("privacy_typing_indicators_sub")) },
                    trailingContent = {
                        Switch(checked = settings.typingIndicatorsEnabled, onCheckedChange = onToggleTypingIndicators, modifier = Modifier.handCursor())
                    },
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                Text(
                    text = tr("privacy_blocked_title"),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            if (blockedContacts.isEmpty()) {
                item {
                    Text(
                        text = tr("privacy_blocked_empty"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            } else {
                items(blockedContacts, key = { it.destHash }) { c ->
                    ListItem(
                        leadingContent = { SharedRelaisAvatar(name = c.displayName, idHint = c.destHash, size = 40.dp) },
                        headlineContent = { Text(c.displayName) },
                        supportingContent = { Text(c.destHash.take(12)) },
                        trailingContent = {
                            TextButton(onClick = { onUnblockContact(c.destHash) }, modifier = Modifier.handCursor()) {
                                Text(tr("privacy_unblock"))
                            }
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedBackupScreen(
    onExportBackup: (passphrase: String, onResult: (Boolean) -> Unit) -> Unit,
    onImportBackup: (passphrase: String, onResult: (Boolean) -> Unit) -> Unit,
    onBack: () -> Unit,
) {
    var passphrase by remember { mutableStateOf("") }
    var statusKey by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr("settings_backup")) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.handCursor()) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("action_close"))
                    }
                },
            )
        },
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .consumeWindowInsets(pad)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(tr("settings_backup_sub"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                value = passphrase,
                onValueChange = { passphrase = it },
                label = { Text(tr("backup_passphrase")) },
                placeholder = { Text(tr("backup_passphrase_hint")) },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            val canRun = passphrase.length >= 4
            Button(
                onClick = {
                    onExportBackup(passphrase) { ok ->
                        statusKey = if (ok) "backup_export_ok" else "backup_import_fail"
                    }
                },
                enabled = canRun,
                modifier = Modifier.fillMaxWidth().handCursor(canRun),
            ) {
                Text(tr("backup_export"))
            }
            OutlinedButton(
                onClick = {
                    onImportBackup(passphrase) { ok ->
                        statusKey = if (ok) "backup_import_ok" else "backup_import_fail"
                    }
                },
                enabled = canRun,
                modifier = Modifier.fillMaxWidth().handCursor(canRun),
            ) {
                Text(tr("backup_import"))
            }
            statusKey?.let { key ->
                Text(
                    text = tr(key),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (key == "backup_import_fail") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}
