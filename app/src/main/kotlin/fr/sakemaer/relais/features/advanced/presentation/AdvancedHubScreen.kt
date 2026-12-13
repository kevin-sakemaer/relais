package fr.sakemaer.relais.features.advanced.presentation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import fr.sakemaer.relais.R

enum class AdvancedSubRoute {
    NONE,
    HUB,
    INTERFACES,
    PROPAGATION,
    ANNOUNCES,
    CALL_AUDIO,
    NOMADNET,
    TECHNICAL_ID,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdvancedHubScreen(
    onNavigate: (AdvancedSubRoute) -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_advanced)) },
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
            ListItem(
                leadingContent = { Icon(Icons.Default.Router, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.adv_interfaces)) },
                supportingContent = { Text(stringResource(R.string.adv_interfaces_sub)) },
                modifier = Modifier.clickable { onNavigate(AdvancedSubRoute.INTERFACES) },
            )
            ListItem(
                leadingContent = { Icon(Icons.Default.CloudSync, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.adv_propagation)) },
                supportingContent = { Text(stringResource(R.string.adv_propagation_sub)) },
                modifier = Modifier.clickable { onNavigate(AdvancedSubRoute.PROPAGATION) },
            )
            ListItem(
                leadingContent = { Icon(Icons.Default.Sensors, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.adv_announces)) },
                supportingContent = { Text(stringResource(R.string.adv_announces_sub)) },
                modifier = Modifier.clickable { onNavigate(AdvancedSubRoute.ANNOUNCES) },
            )
            ListItem(
                leadingContent = { Icon(Icons.Default.GraphicEq, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.adv_call_audio)) },
                supportingContent = { Text(stringResource(R.string.adv_call_audio_sub)) },
                modifier = Modifier.clickable { onNavigate(AdvancedSubRoute.CALL_AUDIO) },
            )
            ListItem(
                leadingContent = { Icon(Icons.Default.Public, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.adv_nomadnet)) },
                supportingContent = { Text(stringResource(R.string.adv_nomadnet_sub)) },
                modifier = Modifier.clickable { onNavigate(AdvancedSubRoute.NOMADNET) },
            )
            ListItem(
                leadingContent = { Icon(Icons.Default.Key, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.adv_technical_id)) },
                supportingContent = { Text(stringResource(R.string.adv_technical_id_sub)) },
                modifier = Modifier.clickable { onNavigate(AdvancedSubRoute.TECHNICAL_ID) },
            )
        }
    }
}
