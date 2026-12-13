package fr.sakemaer.relais.features.contacts.presentation

import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.R
import fr.sakemaer.relais.ui.components.RelaisAvatar
import fr.sakemaer.relais.ui.navigation.RelaisAdaptiveLayoutPolicy
import fr.sakemaer.relais.reticulum.qr.Camera2QrController
import fr.sakemaer.relais.reticulum.qr.ReticulumQrUtils

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QrCodeSheet(
    displayName: String,
    lxmfDestHex: String,
    publicKeyHex: String,
    hasCameraPermission: Boolean,
    initialTab: Int = 0,
    onRequestCameraPermission: () -> Unit,
    onCopyUri: (String) -> Unit,
    onShareUri: (String) -> Unit,
    onConfirmAddScanned: (LxmaUriCodec.ParsedLxmaUri) -> Unit,
    onInvalidQr: () -> Unit,
    onClose: () -> Unit,
    showCloseButton: Boolean = true,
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
            TopAppBar(
                title = { Text(stringResource(if (selectedTab == 0) R.string.qr_my_tab else R.string.qr_scan_tab)) },
                navigationIcon = {
                    if (showCloseButton) {
                        IconButton(onClick = onClose) {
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
                .consumeWindowInsets(innerPadding)
                .imePadding(),
        ) {
            TabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text(stringResource(R.string.qr_my_tab)) },
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text(stringResource(R.string.qr_scan_tab)) },
                )
            }

            if (selectedTab == 0) {
                MyQrTab(
                    displayName = displayName,
                    myUri = myUri,
                    onCopyUri = onCopyUri,
                    onShareUri = onShareUri,
                )
            } else {
                ScanQrTab(
                    hasCameraPermission = hasCameraPermission,
                    onRequestCameraPermission = onRequestCameraPermission,
                    onRawDecoded = { raw ->
                        val parsed = LxmaUriCodec.parseUriOrHex(raw)
                        if (parsed == null) onInvalidQr() else pendingScanned = parsed
                    },
                )
            }
        }
    }

    pendingScanned?.let { parsed ->
        AlertDialog(
            onDismissRequest = { pendingScanned = null },
            title = { Text(stringResource(R.string.qr_confirm_add_title)) },
            text = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    RelaisAvatar(name = parsed.displayName ?: parsed.destHashHex, idHint = parsed.destHashHex)
                    Column {
                        Text(
                            text = parsed.displayName ?: parsed.destHashHex.take(10),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = LxmaUriCodec.formatShortHash(parsed.destHashHex),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    pendingScanned = null
                    onConfirmAddScanned(parsed)
                }) {
                    Text(stringResource(R.string.action_add_contact))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingScanned = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun MyQrTab(
    displayName: String,
    myUri: String,
    onCopyUri: (String) -> Unit,
    onShareUri: (String) -> Unit,
) {
    val qrBitmap = remember(myUri) {
        if (myUri.isNotEmpty()) ReticulumQrUtils.renderQrBitmap(myUri, 520) else null
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        RelaisAvatar(name = displayName, size = 56.dp)
        Text(text = displayName, style = MaterialTheme.typography.titleLarge)
        if (qrBitmap != null) {
            Box(
                modifier = Modifier
                    .size(250.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.White)
                    .padding(14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    bitmap = qrBitmap.asImageBitmap(),
                    contentDescription = stringResource(R.string.qr_my_tab),
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Row(
            modifier = Modifier.widthIn(max = RelaisAdaptiveLayoutPolicy.QR_CONTENT_MAX_WIDTH_DP.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(
                onClick = { if (myUri.isNotEmpty()) onCopyUri(myUri) },
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(6.dp))
                Text(stringResource(R.string.qr_copy_link))
            }
            Button(
                onClick = { if (myUri.isNotEmpty()) onShareUri(myUri) },
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(6.dp))
                Text(stringResource(R.string.qr_share_link))
            }
        }
    }
}

@Composable
private fun ScanQrTab(
    hasCameraPermission: Boolean,
    onRequestCameraPermission: () -> Unit,
    onRawDecoded: (String) -> Unit,
) {
    val context = LocalContext.current
    val controller = remember { Camera2QrController(context) }
    val scrollState = rememberScrollState()
    val imeBottomPx = WindowInsets.ime.getBottom(LocalDensity.current)
    var torch by remember { mutableStateOf(false) }
    var pastedUri by remember { mutableStateOf("") }

    LaunchedEffect(imeBottomPx, pastedUri.isNotBlank()) {
        if (imeBottomPx > 0) {
            scrollState.animateScrollTo(scrollState.maxValue)
        }
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            onRequestCameraPermission()
        }
    }

    DisposableEffect(hasCameraPermission) {
        onDispose { controller.stopAndReleaseAll() }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val scannerMaxSide = RelaisAdaptiveLayoutPolicy.qrScannerMaxSideDp(maxWidth.value.toInt(), maxHeight.value.toInt()).dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
        if (!hasCameraPermission) {
            Text(
                text = stringResource(R.string.qr_camera_rationale),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            Button(onClick = onRequestCameraPermission) {
                Text(stringResource(R.string.qr_allow_camera))
            }
        } else {
            Box(
                modifier = Modifier
                    .widthIn(max = scannerMaxSide)
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.Black),
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        TextureView(ctx).apply {
                            val tv = this
                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, w: Int, h: Int) {
                                    controller.startCamera(
                                        texture = surface,
                                        torchEnabled = torch,
                                        onPreviewConfigured = { controller.applyPreviewTransform(tv, w, h) },
                                    ) { raw ->
                                        controller.stopAndReleaseAll()
                                        onRawDecoded(raw)
                                    }
                                }
                                override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) {
                                    controller.applyPreviewTransform(tv, w, h)
                                }
                                override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean {
                                    controller.stopAndReleaseAll()
                                    return true
                                }
                                override fun onSurfaceTextureUpdated(s: SurfaceTexture) = Unit
                            }
                        }
                    },
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size((scannerMaxSide * 0.54f).coerceIn(140.dp, 200.dp))
                        .border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(16.dp)),
                )
                FilledTonalButton(
                    onClick = {
                        torch = !torch
                        controller.setTorch(torch)
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(12.dp),
                ) {
                    Icon(if (torch) Icons.Default.FlashlightOn else Icons.Default.FlashlightOff, contentDescription = null)
                    Spacer(Modifier.size(6.dp))
                    Text(stringResource(R.string.qr_torch))
                }
            }
            Text(
                text = stringResource(R.string.qr_point_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }

        OutlinedTextField(
            value = pastedUri,
            onValueChange = { pastedUri = it },
            label = { Text(stringResource(R.string.qr_paste_uri_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (pastedUri.isNotBlank()) onRawDecoded(pastedUri) }),
            modifier = Modifier.widthIn(max = RelaisAdaptiveLayoutPolicy.QR_CONTENT_MAX_WIDTH_DP.dp).fillMaxWidth(),
        )
        if (pastedUri.isNotBlank()) {
            Button(
                onClick = { onRawDecoded(pastedUri) },
                modifier = Modifier.widthIn(max = RelaisAdaptiveLayoutPolicy.QR_CONTENT_MAX_WIDTH_DP.dp).fillMaxWidth(),
            ) {
                Text(stringResource(R.string.action_add_contact))
            }
        }
        }
    }
}
