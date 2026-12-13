package fr.sakemaer.relais.features.settings.presentation

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.ui.components.RelaisAvatar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivacySettingsScreen(
    settings: PrivacySettings,
    blockedContacts: List<ContactModel>,
    onToggleAllowUnknownMessages: (Boolean) -> Unit,
    onToggleAllowUnknownCalls: (Boolean) -> Unit,
    onToggleTypingIndicators: (Boolean) -> Unit,
    onUnblockContact: (destHash: String) -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_privacy)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_close))
                    }
                },
            )
        },
    ) { pad ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad),
        ) {
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.privacy_unknown_messages)) },
                    supportingContent = { Text(stringResource(R.string.privacy_unknown_messages_sub)) },
                    trailingContent = {
                        Switch(
                            checked = settings.allowUnknownMessages,
                            onCheckedChange = onToggleAllowUnknownMessages,
                        )
                    },
                )
            }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.privacy_unknown_calls)) },
                    supportingContent = { Text(stringResource(R.string.privacy_unknown_calls_sub)) },
                    trailingContent = {
                        Switch(
                            checked = settings.allowUnknownCalls,
                            onCheckedChange = onToggleAllowUnknownCalls,
                        )
                    },
                )
            }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.privacy_typing_indicators)) },
                    supportingContent = { Text(stringResource(R.string.privacy_typing_indicators_sub)) },
                    trailingContent = {
                        Switch(
                            checked = settings.typingIndicatorsEnabled,
                            onCheckedChange = onToggleTypingIndicators,
                        )
                    },
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                Text(
                    text = stringResource(R.string.privacy_blocked_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            if (blockedContacts.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.privacy_blocked_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            } else {
                items(blockedContacts, key = { it.destHash }) { c ->
                    ListItem(
                        leadingContent = { RelaisAvatar(name = c.displayName, idHint = c.destHash, size = 40.dp) },
                        headlineContent = { Text(c.displayName) },
                        supportingContent = { Text(c.destHash.take(12)) },
                        trailingContent = {
                            TextButton(onClick = { onUnblockContact(c.destHash) }) {
                                Text(stringResource(R.string.privacy_unblock))
                            }
                        },
                    )
                }
            }
        }
    }
}
