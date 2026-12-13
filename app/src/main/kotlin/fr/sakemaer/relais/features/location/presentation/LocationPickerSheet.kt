package fr.sakemaer.relais.features.location.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.location.domain.model.LiveLocationDuration
import fr.sakemaer.relais.features.location.domain.model.LiveLocationPermissionPolicy
import fr.sakemaer.relais.features.location.domain.model.LiveLocationStartAction

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LocationPickerSheet(
    hasLocationPermission: Boolean,
    hasBackgroundPermission: Boolean,
    currentLat: Double?,
    currentLon: Double?,
    liveIntervalLabel: String = "",
    hasActiveLiveSession: Boolean = false,
    allowLiveSharing: Boolean = true,
    onStopLiveSharing: (() -> Unit)? = null,
    onRequestLocationPermission: () -> Unit,
    onRequestBackgroundPermission: () -> Unit,
    onSendCurrentPin: (lat: Double, lon: Double) -> Unit,
    onStartLiveSharing: (LiveLocationDuration) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showBgPermissionDialog by remember { mutableStateOf(false) }
    var pendingUnlimitedAfterBgPerm by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (!hasLocationPermission) {
            onRequestLocationPermission()
        }
    }

    LaunchedEffect(hasBackgroundPermission, pendingUnlimitedAfterBgPerm) {
        if (pendingUnlimitedAfterBgPerm && hasBackgroundPermission) {
            pendingUnlimitedAfterBgPerm = false
            showBgPermissionDialog = false
            onDismiss()
            onStartLiveSharing(LiveLocationDuration.UNLIMITED)
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.location_picker_title),
                style = MaterialTheme.typography.titleLarge,
            )

            if (!hasLocationPermission) {
                Text(
                    text = stringResource(R.string.location_perm_rationale),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = onRequestLocationPermission,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.location_allow))
                }
            } else {
                val lat = currentLat ?: 48.8566
                val lon = currentLon ?: 2.3522
                MapLibrePinView(
                    latitude = lat,
                    longitude = lon,
                    zoom = if (currentLat != null) 15.0 else 4.0,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(170.dp)
                        .clip(RoundedCornerShape(16.dp)),
                )

                Button(
                    enabled = currentLat != null && currentLon != null,
                    onClick = {
                        if (currentLat != null && currentLon != null) {
                            onDismiss()
                            onSendCurrentPin(currentLat, currentLon)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.location_send_current))
                }

                if (allowLiveSharing) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.location_share_live),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        if (liveIntervalLabel.isNotBlank()) {
                            Text(
                                text = stringResource(R.string.settings_live_location_interval_sub, liveIntervalLabel),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (!hasBackgroundPermission) {
                        Text(
                            text = stringResource(R.string.location_bg_rationale),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = onRequestBackgroundPermission,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.location_allow))
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LiveOptionChip(R.string.location_duration_15m) {
                            onDismiss(); onStartLiveSharing(LiveLocationDuration.FIFTEEN_MIN)
                        }
                        LiveOptionChip(R.string.location_duration_1h) {
                            onDismiss(); onStartLiveSharing(LiveLocationDuration.ONE_HOUR)
                        }
                        LiveOptionChip(R.string.location_duration_8h) {
                            onDismiss(); onStartLiveSharing(LiveLocationDuration.EIGHT_HOURS)
                        }
                        LiveOptionChip(R.string.location_duration_unlimited) {
                            when (LiveLocationPermissionPolicy.resolveStartAction(LiveLocationDuration.UNLIMITED, hasBackgroundPermission)) {
                                LiveLocationStartAction.START_IMMEDIATELY -> {
                                    onDismiss()
                                    onStartLiveSharing(LiveLocationDuration.UNLIMITED)
                                }
                                LiveLocationStartAction.REQUIRE_BACKGROUND_PERMISSION -> {
                                    showBgPermissionDialog = true
                                }
                            }
                        }
                    }

                    if (hasActiveLiveSession && onStopLiveSharing != null) {
                        OutlinedButton(
                            onClick = {
                                onDismiss()
                                onStopLiveSharing()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = stringResource(R.string.location_stop_live),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    if (showBgPermissionDialog) {
        AlertDialog(
            onDismissRequest = {
                showBgPermissionDialog = false
                pendingUnlimitedAfterBgPerm = false
            },
            title = { Text(stringResource(R.string.location_bg_unlimited_title)) },
            text = { Text(stringResource(R.string.location_bg_unlimited_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        showBgPermissionDialog = false
                        pendingUnlimitedAfterBgPerm = true
                        onRequestBackgroundPermission()
                    },
                ) {
                    Text(stringResource(R.string.action_continue))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showBgPermissionDialog = false
                        pendingUnlimitedAfterBgPerm = false
                    },
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun LiveOptionChip(labelRes: Int, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick) {
        Text(stringResource(labelRes))
    }
}
