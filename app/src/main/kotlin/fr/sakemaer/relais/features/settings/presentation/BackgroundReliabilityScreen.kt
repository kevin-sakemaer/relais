package fr.sakemaer.relais.features.settings.presentation

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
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
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import fr.sakemaer.relais.R
import kotlinx.coroutines.delay

internal fun shouldPollBatteryStatusAfterFocusReturn(
    isWindowFocused: Boolean,
    ignoringBatteryOpt: Boolean,
): Boolean = isWindowFocused && !ignoringBatteryOpt

internal fun shouldPollPermissionStatusAfterFocusReturn(
    isWindowFocused: Boolean,
    allGranted: Boolean,
): Boolean = isWindowFocused && !allGranted

private fun isIgnoringBatteryOptimizations(context: Context): Boolean {
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    return pm?.isIgnoringBatteryOptimizations(context.packageName) == true
}

private fun canUseFullScreenCalls(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
            ?.canUseFullScreenIntent() == true
    } else {
        true
    }

private fun canDrawOverOtherApps(context: Context): Boolean =
    Settings.canDrawOverlays(context)

private fun hasNotifications(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackgroundReliabilityScreen(
    isEcoMode: Boolean,
    onSetEcoMode: (Boolean) -> Unit,
    onOpenBatterySettings: () -> Unit,
    onOpenFullScreenCallSettings: () -> Unit,
    onOpenOverlayCallSettings: () -> Unit,
    onRequestNotificationPermission: () -> Unit = {},
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isWindowFocused = LocalWindowInfo.current.isWindowFocused

    var resumeTick by remember { mutableIntStateOf(0) }
    var notificationsAllowed by remember { mutableStateOf(hasNotifications(context)) }
    var ignoringBatteryOpt by remember { mutableStateOf(isIgnoringBatteryOptimizations(context)) }
    var fullScreenCallsAllowed by remember { mutableStateOf(canUseFullScreenCalls(context)) }
    var overlayCallsAllowed by remember { mutableStateOf(canDrawOverOtherApps(context)) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(resumeTick, isWindowFocused) {
        fun refreshAll() {
            notificationsAllowed = hasNotifications(context)
            ignoringBatteryOpt = isIgnoringBatteryOptimizations(context)
            fullScreenCallsAllowed = canUseFullScreenCalls(context)
            overlayCallsAllowed = canDrawOverOtherApps(context)
        }
        refreshAll()
        val allGranted = notificationsAllowed && ignoringBatteryOpt && fullScreenCallsAllowed && overlayCallsAllowed
        if (shouldPollPermissionStatusAfterFocusReturn(isWindowFocused, allGranted)) {
            delay(300L)
            refreshAll()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_background)) },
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
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                PermissionStatusCard(
                    granted = notificationsAllowed,
                    icon = if (notificationsAllowed) Icons.Default.CheckCircle else Icons.Default.Notifications,
                    message = stringResource(
                        if (notificationsAllowed) R.string.bg_notifications_ok else R.string.bg_notifications_needed,
                    ),
                    missingContainerColor = MaterialTheme.colorScheme.errorContainer,
                    onConfigure = onRequestNotificationPermission,
                )
            }

            PermissionStatusCard(
                granted = ignoringBatteryOpt,
                icon = if (ignoringBatteryOpt) Icons.Default.CheckCircle else Icons.Default.BatteryAlert,
                message = stringResource(if (ignoringBatteryOpt) R.string.bg_battery_ok else R.string.bg_battery_needed),
                missingContainerColor = MaterialTheme.colorScheme.errorContainer,
                onConfigure = onOpenBatterySettings,
            )

            PermissionStatusCard(
                granted = fullScreenCallsAllowed,
                icon = if (fullScreenCallsAllowed) Icons.Default.CheckCircle else Icons.Default.PhoneInTalk,
                message = stringResource(
                    if (fullScreenCallsAllowed) R.string.bg_fullscreen_calls_ok else R.string.bg_fullscreen_calls_needed,
                ),
                missingContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                onConfigure = onOpenFullScreenCallSettings,
            )

            PermissionStatusCard(
                granted = overlayCallsAllowed,
                icon = if (overlayCallsAllowed) Icons.Default.CheckCircle else Icons.Default.Call,
                message = stringResource(
                    if (overlayCallsAllowed) R.string.bg_overlay_calls_ok else R.string.bg_overlay_calls_needed,
                ),
                missingContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                onConfigure = onOpenOverlayCallSettings,
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSetEcoMode(false) }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = !isEcoMode, onClick = { onSetEcoMode(false) })
                Text(stringResource(R.string.bg_energy_realtime))
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSetEcoMode(true) }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = isEcoMode, onClick = { onSetEcoMode(true) })
                Text(stringResource(R.string.bg_energy_eco))
            }
        }
    }
}

@Composable
private fun PermissionStatusCard(
    granted: Boolean,
    icon: ImageVector,
    message: String,
    missingContainerColor: Color,
    onConfigure: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (granted) MaterialTheme.colorScheme.secondaryContainer else missingContainerColor,
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(imageVector = icon, contentDescription = null)
                Text(text = message, style = MaterialTheme.typography.bodyMedium)
            }
            if (!granted) {
                Button(onClick = onConfigure, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.bg_battery_action))
                }
            }
        }
    }
}
