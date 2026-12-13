package fr.sakemaer.relais.features.advanced.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.advanced.domain.model.InterfaceConfigModel
import fr.sakemaer.relais.reticulum.interfaces.KnownReticulumTcpServers

@Composable
internal fun TcpInterfaceEditorDialog(
    initial: InterfaceConfigModel?,
    onDismiss: () -> Unit,
    onConfirm: (name: String, host: String, port: Int, ifacNetName: String, ifacPassphrase: String) -> Unit,
) {
    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    var host by remember(initial) { mutableStateOf(initial?.host.orEmpty()) }
    var portStr by remember(initial) { mutableStateOf((initial?.port ?: 4242).toString()) }
    var ifacNetName by remember(initial) { mutableStateOf(initial?.ifacNetName.orEmpty()) }
    var ifacPassphrase by remember(initial) { mutableStateOf(initial?.ifacPassphrase.orEmpty()) }
    var showPassphrase by remember { mutableStateOf(false) }

    val port = KnownReticulumTcpServers.parseCustomPort(portStr)
    val valid = KnownReticulumTcpServers.isValidHost(host) && port != null
    val titleRes = if (initial == null) R.string.adv_add_tcp else R.string.adv_edit_tcp

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(titleRes)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.adv_iface_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text(stringResource(R.string.adv_iface_host)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = portStr,
                    onValueChange = { portStr = it },
                    label = { Text(stringResource(R.string.adv_iface_port)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = ifacNetName,
                    onValueChange = { ifacNetName = it },
                    label = { Text(stringResource(R.string.adv_iface_ifac_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = ifacPassphrase,
                    onValueChange = { ifacPassphrase = it },
                    label = { Text(stringResource(R.string.adv_iface_ifac_pass)) },
                    singleLine = true,
                    visualTransformation = if (showPassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassphrase = !showPassphrase }) {
                            Icon(
                                imageVector = if (showPassphrase) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = null,
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (port != null) {
                        onConfirm(
                            name.trim(),
                            host.trim(),
                            port,
                            ifacNetName.trim(),
                            ifacPassphrase.trim(),
                        )
                    }
                },
                enabled = valid,
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
