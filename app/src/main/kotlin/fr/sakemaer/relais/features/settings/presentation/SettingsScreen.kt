package fr.sakemaer.relais.features.settings.presentation

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.features.onboarding.domain.model.RandomDisplayNameGenerator
import fr.sakemaer.relais.features.location.domain.model.LiveLocationInterval
import fr.sakemaer.relais.features.settings.domain.model.formatAppVersionDisplay
import fr.sakemaer.relais.features.settings.domain.repository.ApkShareGateway
import fr.sakemaer.relais.ui.components.RelaisAvatar
import fr.sakemaer.relais.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    displayName: String,
    lxmfDestHex: String,
    themeMode: ThemeMode,
    dynamicColors: Boolean,
    liveLocationInterval: LiveLocationInterval = LiveLocationInterval.DEFAULT,
    onChangeLiveLocationInterval: (LiveLocationInterval) -> Unit = {},
    trustedContacts: List<ContactModel> = emptyList(),
    onOpenConversationAfterApkSend: (String) -> Unit = {},
    onSaveDisplayName: (String) -> Unit,
    onOpenMyQr: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenBackground: () -> Unit,
    onChangeThemeMode: (ThemeMode) -> Unit,
    onToggleDynamicColors: (Boolean) -> Unit,
    onOpenBackup: () -> Unit,
    onOpenAdvanced: () -> Unit,
    onOpenLicenses: () -> Unit = {},
    onOpenChangelog: () -> Unit = {},
    onBack: () -> Unit,
    showBackButton: Boolean = true,
    apkShareGateway: ApkShareGateway = koinInject(),
    onSendApkToContact: suspend (ContactModel) -> Boolean = { contact ->
        withContext(Dispatchers.IO) { apkShareGateway.sendInstalledApkToContact(contact.destHash) }
    },
    onShareApkOther: suspend () -> Boolean = {
        withContext(Dispatchers.IO) { apkShareGateway.shareInstalledApk() }
    },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showEditName by remember { mutableStateOf(false) }
    var showAppearance by remember { mutableStateOf(false) }
    var showLocationInterval by remember { mutableStateOf(false) }
    var showShareApkSheet by remember { mutableStateOf(false) }
    var isExportingApk by remember { mutableStateOf(false) }
    val intervalLabel = intervalLabelFor(liveLocationInterval)
    val appVersion = remember(context) {
        val raw = runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()
        formatAppVersionDisplay(raw)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    if (showBackButton) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_close))
                        }
                    }
                },
            )
        },
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .verticalScroll(rememberScrollState()),
        ) {
            ListItem(
                leadingContent = {
                    RelaisAvatar(name = displayName.ifBlank { "R" }, idHint = lxmfDestHex.ifBlank { "local" }, size = 48.dp)
                },
                headlineContent = { Text(displayName.ifBlank { "Relais" }, style = MaterialTheme.typography.titleMedium) },
                supportingContent = { Text(stringResource(R.string.settings_profile)) },
                trailingContent = {
                    Row {
                        IconButton(onClick = { showEditName = true }) {
                            Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.settings_display_name))
                        }
                        IconButton(onClick = onOpenMyQr) {
                            Icon(Icons.Default.QrCode2, contentDescription = stringResource(R.string.qr_my_tab))
                        }
                    }
                },
                modifier = Modifier.clickable(onClick = onOpenMyQr),
            )
            HorizontalDivider()

            ListItem(
                leadingContent = { Icon(Icons.Default.Shield, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_privacy)) },
                supportingContent = { Text(stringResource(R.string.settings_privacy_sub)) },
                modifier = Modifier.clickable(onClick = onOpenPrivacy),
            )
            ListItem(
                leadingContent = { Icon(Icons.Default.BatteryChargingFull, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_background)) },
                supportingContent = { Text(stringResource(R.string.settings_background_sub)) },
                modifier = Modifier.clickable(onClick = onOpenBackground),
            )
            ListItem(
                leadingContent = { Icon(Icons.Default.LocationOn, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_live_location_interval)) },
                supportingContent = { Text(stringResource(R.string.settings_live_location_interval_sub, intervalLabel)) },
                modifier = Modifier.clickable { showLocationInterval = true },
            )
            ListItem(
                leadingContent = { Icon(Icons.Default.Palette, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_appearance)) },
                supportingContent = { Text(stringResource(R.string.settings_appearance_sub)) },
                modifier = Modifier.clickable { showAppearance = true },
            )
            ListItem(
                leadingContent = { Icon(Icons.Default.CloudUpload, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_backup)) },
                supportingContent = { Text(stringResource(R.string.settings_backup_sub)) },
                modifier = Modifier.clickable(onClick = onOpenBackup),
            )
            ListItem(
                leadingContent = { Icon(Icons.Default.Share, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_share_apk)) },
                supportingContent = { Text(stringResource(R.string.settings_share_apk_sub)) },
                trailingContent = {
                    if (isExportingApk) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                },
                modifier = Modifier.clickable(enabled = !isExportingApk) {
                    showShareApkSheet = true
                },
            )

            Spacer(Modifier.height(12.dp))
            HorizontalDivider()
            ListItem(
                leadingContent = { Icon(Icons.Default.Hub, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                headlineContent = { Text(stringResource(R.string.settings_advanced), color = MaterialTheme.colorScheme.primary) },
                supportingContent = { Text(stringResource(R.string.settings_advanced_sub)) },
                modifier = Modifier.clickable(onClick = onOpenAdvanced),
            )
            HorizontalDivider()
            ListItem(
                leadingContent = { Icon(Icons.Default.NewReleases, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_changelog)) },
                supportingContent = { Text(stringResource(R.string.settings_changelog_sub)) },
                modifier = Modifier.clickable(onClick = onOpenChangelog),
            )
            ListItem(
                leadingContent = { Icon(Icons.Default.Description, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_licenses)) },
                supportingContent = { Text(stringResource(R.string.settings_licenses_sub)) },
                modifier = Modifier.clickable(onClick = onOpenLicenses),
            )
            Text(
                text = stringResource(R.string.settings_version_footer, appVersion),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenChangelog)
                    .padding(horizontal = 16.dp, vertical = 20.dp),
            )
        }
    }

    if (showEditName) {
        var draft by remember(displayName) { mutableStateOf(displayName) }
        AlertDialog(
            onDismissRequest = { showEditName = false },
            title = { Text(stringResource(R.string.settings_display_name)) },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it.take(40) },
                    trailingIcon = {
                        IconButton(onClick = { draft = RandomDisplayNameGenerator.generate(exclude = draft) }) {
                            Icon(
                                Icons.Default.Casino,
                                contentDescription = stringResource(R.string.action_generate_random_name),
                            )
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (draft.trim().isNotEmpty()) {
                            onSaveDisplayName(draft.trim())
                        }
                        showEditName = false
                    },
                ) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditName = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    if (showAppearance) {
        AlertDialog(
            onDismissRequest = { showAppearance = false },
            title = { Text(stringResource(R.string.settings_appearance)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeOptionRow(stringResource(R.string.theme_system), themeMode == ThemeMode.SYSTEM) {
                        onChangeThemeMode(ThemeMode.SYSTEM)
                    }
                    ThemeOptionRow(stringResource(R.string.theme_light), themeMode == ThemeMode.LIGHT) {
                        onChangeThemeMode(ThemeMode.LIGHT)
                    }
                    ThemeOptionRow(stringResource(R.string.theme_dark), themeMode == ThemeMode.DARK) {
                        onChangeThemeMode(ThemeMode.DARK)
                    }
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.theme_dynamic_colors),
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                        Switch(checked = dynamicColors, onCheckedChange = onToggleDynamicColors)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAppearance = false }) {
                    Text(stringResource(R.string.action_close))
                }
            },
        )
    }

    if (showLocationInterval) {
        AlertDialog(
            onDismissRequest = { showLocationInterval = false },
            title = { Text(stringResource(R.string.settings_live_location_interval)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LiveLocationInterval.entries.forEach { option ->
                        ThemeOptionRow(
                            label = intervalLabelFor(option),
                            selected = liveLocationInterval == option,
                            onClick = {
                                onChangeLiveLocationInterval(option)
                                showLocationInterval = false
                            },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLocationInterval = false }) {
                    Text(stringResource(R.string.action_close))
                }
            },
        )
    }

    if (showShareApkSheet) {
        ShareApkSheet(
            contacts = trustedContacts,
            isBusy = isExportingApk,
            onSelectContact = { contact ->
                isExportingApk = true
                scope.launch {
                    val ok = onSendApkToContact(contact)
                    isExportingApk = false
                    showShareApkSheet = false
                    val msg = if (ok) {
                        context.getString(R.string.settings_share_apk_sent, contact.displayName)
                    } else {
                        context.getString(R.string.settings_share_apk_error)
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    if (ok) onOpenConversationAfterApkSend(contact.destHash)
                }
            },
            onShareOther = {
                isExportingApk = true
                scope.launch {
                    val ok = onShareApkOther()
                    isExportingApk = false
                    showShareApkSheet = false
                    if (!ok) {
                        Toast.makeText(context, context.getString(R.string.settings_share_apk_error), Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onDismiss = { showShareApkSheet = false },
        )
    }
}

@Composable
private fun intervalLabelFor(interval: LiveLocationInterval): String = stringResource(
    when (interval) {
        LiveLocationInterval.THIRTY_SEC -> R.string.location_interval_30s
        LiveLocationInterval.ONE_MIN -> R.string.location_interval_1m
        LiveLocationInterval.FIVE_MIN -> R.string.location_interval_5m
        LiveLocationInterval.FIFTEEN_MIN -> R.string.location_interval_15m
        LiveLocationInterval.THIRTY_MIN -> R.string.location_interval_30m
    },
)

@Composable
private fun ThemeOptionRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label)
    }
}
