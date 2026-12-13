package fr.sakemaer.relais.shared.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.qr.QrMatrixCodec
import fr.sakemaer.relais.shared.ui.components.SharedRelaisAvatar
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.shell.SharedLayoutPolicy
import fr.sakemaer.relais.shared.ui.theme.tr

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedQrWorkspacePane(
    displayName: String,
    lxmfDestHex: String,
    publicKeyHex: String,
    initialTab: Int = 0,
    onCopyUri: (String) -> Unit,
    onSaveQrPng: (String) -> Unit,
    onPickQrImage: () -> String?,
    onConfirmAddScanned: (LxmaUriCodec.ParsedLxmaUri) -> Unit,
    onInvalidQr: () -> Unit,
) {
    var selectedTab by remember(initialTab) { mutableIntStateOf(initialTab) }
    var pendingScanned by remember { mutableStateOf<LxmaUriCodec.ParsedLxmaUri?>(null) }

    val myUri = remember(lxmfDestHex, displayName, publicKeyHex) {
        if (lxmfDestHex.length == 32) {
            LxmaUriCodec.formatUri(lxmfDestHex, displayName, publicKeyHex.takeIf { it.length == 128 })
        } else ""
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text(tr(if (selectedTab == 0) "qr_my_tab" else "qr_scan_tab")) })
        },
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            TabRow(selectedTabIndex = selectedTab) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text(tr("qr_my_tab")) }, modifier = Modifier.handCursor())
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text(tr("qr_scan_tab")) }, modifier = Modifier.handCursor())
            }

            if (selectedTab == 0) {
                val qrMatrix = remember(myUri) { if (myUri.isNotEmpty()) QrMatrixCodec.encodeMatrix(myUri, 260) else null }
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    SharedRelaisAvatar(name = displayName, size = 56.dp)
                    Text(displayName, style = MaterialTheme.typography.titleLarge)
                    if (qrMatrix != null) {
                        Box(
                            modifier = Modifier.size(250.dp).clip(RoundedCornerShape(20.dp)).background(Color.White).padding(16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val cellW = size.width / qrMatrix.width
                                val cellH = size.height / qrMatrix.height
                                for (y in 0 until qrMatrix.height) {
                                    for (x in 0 until qrMatrix.width) {
                                        if (qrMatrix.get(x, y)) {
                                            drawRect(Color.Black, topLeft = Offset(x * cellW, y * cellH), size = Size(cellW + 0.5f, cellH + 0.5f))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.widthIn(max = SharedLayoutPolicy.QR_CONTENT_MAX_WIDTH_DP.dp).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OutlinedButton(onClick = { if (myUri.isNotEmpty()) onCopyUri(myUri) }, modifier = Modifier.weight(1f).handCursor()) {
                            Icon(Icons.Default.ContentCopy, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text(tr("qr_copy_link"))
                        }
                        Button(onClick = { if (myUri.isNotEmpty()) onSaveQrPng(myUri) }, modifier = Modifier.weight(1f).handCursor()) {
                            Icon(Icons.Default.Save, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("PNG")
                        }
                    }
                }
            } else {
                var pastedUri by remember { mutableStateOf("") }
                fun handleDecoded(raw: String) {
                    val parsed = LxmaUriCodec.parseUriOrHex(raw)
                    if (parsed == null) onInvalidQr() else pendingScanned = parsed
                }
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.widthIn(max = SharedLayoutPolicy.QR_SCANNER_MAX_SIZE_DP.dp).fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(Icons.Default.ImageSearch, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
                            Text(tr("qr_point_hint"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                            Button(
                                onClick = {
                                    val decoded = onPickQrImage()
                                    if (decoded != null) handleDecoded(decoded) else onInvalidQr()
                                },
                                modifier = Modifier.handCursor(),
                            ) {
                                Text("PNG / JPG QR")
                            }
                        }
                    }
                    OutlinedTextField(
                        value = pastedUri,
                        onValueChange = { pastedUri = it },
                        label = { Text(tr("qr_paste_uri_hint")) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { if (pastedUri.isNotBlank()) handleDecoded(pastedUri) }),
                        modifier = Modifier.widthIn(max = SharedLayoutPolicy.QR_CONTENT_MAX_WIDTH_DP.dp).fillMaxWidth(),
                    )
                    if (pastedUri.isNotBlank()) {
                        Button(
                            onClick = { handleDecoded(pastedUri) },
                            modifier = Modifier.widthIn(max = SharedLayoutPolicy.QR_CONTENT_MAX_WIDTH_DP.dp).fillMaxWidth().handCursor(),
                        ) {
                            Text(tr("action_add_contact"))
                        }
                    }
                }
            }
        }
    }

    pendingScanned?.let { parsed ->
        AlertDialog(
            onDismissRequest = { pendingScanned = null },
            title = { Text(tr("qr_confirm_add_title")) },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SharedRelaisAvatar(name = parsed.displayName ?: parsed.destHashHex, idHint = parsed.destHashHex)
                    Column {
                        Text(parsed.displayName ?: parsed.destHashHex.take(10), style = MaterialTheme.typography.titleMedium)
                        Text(LxmaUriCodec.formatShortHash(parsed.destHashHex), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            confirmButton = {
                Button(onClick = { pendingScanned = null; onConfirmAddScanned(parsed) }, modifier = Modifier.handCursor()) { Text(tr("action_add_contact")) }
            },
            dismissButton = {
                TextButton(onClick = { pendingScanned = null }, modifier = Modifier.handCursor()) { Text(tr("action_cancel")) }
            },
        )
    }
}
