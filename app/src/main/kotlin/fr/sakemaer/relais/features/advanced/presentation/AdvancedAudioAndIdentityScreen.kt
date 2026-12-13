package fr.sakemaer.relais.features.advanced.presentation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxst.LxstCallMode
import fr.sakemaer.relais.reticulum.lxst.LxstCallProfile
import fr.sakemaer.relais.R
import fr.sakemaer.relais.shared.ui.components.SharedActionRow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdvancedCallAudioScreen(
    selectedMode: LxstCallMode,
    selectedProfile: LxstCallProfile,
    onSelectMode: (LxstCallMode) -> Unit,
    onSelectProfile: (LxstCallProfile) -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.adv_call_audio)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_close))
                    }
                },
            )
        },
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.adv_audio_mode_title), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            LxstCallMode.entries.forEach { mode ->
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { onSelectMode(mode) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = mode == selectedMode, onClick = { onSelectMode(mode) })
                    Text("${mode.displayName} (${mode.shortLabel})")
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            Text(stringResource(R.string.adv_audio_profile_title), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            LxstCallProfile.entries.forEach { prof ->
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { onSelectProfile(prof) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = prof == selectedProfile, onClick = { onSelectProfile(prof) })
                    Text("${prof.displayName} · ${prof.bitrateBps / 1000} kbps · ${prof.frameTimeMs} ms")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdvancedTechnicalIdentityScreen(
    displayName: String,
    lxmfDestHex: String,
    identityHashHex: String,
    publicKeyHex: String,
    onCopy: (String) -> Unit,
    onBack: () -> Unit,
) {
    val fullUri = LxmaUriCodec.formatUri(lxmfDestHex, displayName, publicKeyHex.takeIf { it.length == 128 })

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.adv_technical_id)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_close))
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
            CopyableHexRow(stringResource(R.string.adv_id_lxmf), lxmfDestHex, onCopy)
            CopyableHexRow(stringResource(R.string.adv_id_hash), identityHashHex, onCopy)
            CopyableHexRow(stringResource(R.string.adv_id_pubkey), publicKeyHex, onCopy)
            CopyableHexRow(stringResource(R.string.adv_id_uri), fullUri, onCopy)
        }
    }
}

@Composable
private fun CopyableHexRow(label: String, value: String, onCopy: (String) -> Unit) {
    SharedActionRow(
        headlineContent = { Text(label) },
        supportingContent = { Text(value, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) },
        trailingContent = {
            IconButton(onClick = { onCopy(value) }) {
                Icon(Icons.Default.ContentCopy, contentDescription = stringResource(R.string.action_copy))
            }
        },
        onClick = { onCopy(value) },
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 1.dp),
    )
}
