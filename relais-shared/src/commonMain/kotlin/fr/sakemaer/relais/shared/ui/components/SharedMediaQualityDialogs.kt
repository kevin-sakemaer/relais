package fr.sakemaer.relais.shared.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.features.media.domain.EffectiveMediaProfile
import fr.sakemaer.relais.features.media.domain.MediaFallbackReason
import fr.sakemaer.relais.features.media.domain.MediaQualityMode
import fr.sakemaer.relais.features.media.domain.MediaQualityTier
import fr.sakemaer.relais.features.media.domain.MediaResolutionReason
import fr.sakemaer.relais.shared.ui.theme.tr

@Composable
fun SharedLoraBlockedByHighQualityDialog(
    onSwitchToAuto: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("lora_blocked_by_high_quality_title")) },
        text = { Text(tr("lora_blocked_by_high_quality_body")) },
        confirmButton = {
            Button(
                onClick = {
                    onSwitchToAuto()
                    onDismiss()
                },
                modifier = Modifier.handCursor(),
            ) {
                Text(tr("lora_blocked_switch_to_auto"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.handCursor()) {
                Text(tr("action_close"))
            }
        },
    )
}

@Composable
fun SharedHighQualityBlockedByLoraDialog(
    onDisableLoraAndSwitch: () -> Unit,
    onKeepAuto: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onKeepAuto,
        title = { Text(tr("high_quality_blocked_by_lora_title")) },
        text = { Text(tr("high_quality_blocked_by_lora_body")) },
        confirmButton = {
            Button(
                onClick = onDisableLoraAndSwitch,
                modifier = Modifier.handCursor(),
            ) {
                Text(tr("high_quality_disable_lora_confirm"))
            }
        },
        dismissButton = {
            TextButton(onClick = onKeepAuto, modifier = Modifier.handCursor()) {
                Text(tr("high_quality_keep_auto"))
            }
        },
    )
}

@Composable
fun SharedLoraMediaConstraintsDialog(
    fallbackReason: MediaFallbackReason,
    onDismiss: () -> Unit,
) {
    val bodyKey = when (fallbackReason) {
        MediaFallbackReason.DIRECT_LORA_ROUTE -> "lora_media_dialog_body_route"
        MediaFallbackReason.LORA_ONLY_ONLINE -> "lora_media_dialog_body_online"
        MediaFallbackReason.SLOW_LINK_HEURISTIC -> "lora_media_dialog_body_slow"
        MediaFallbackReason.MANUAL_LORA_MODE,
        MediaFallbackReason.NONE,
        -> "lora_media_dialog_body_manual"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("lora_media_dialog_title")) },
        text = { Text(tr(bodyKey)) },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.handCursor()) {
                Text(tr("action_close"))
            }
        },
    )
}

@Composable
fun SharedContactMediaQualityCard(
    profile: EffectiveMediaProfile,
    modifier: Modifier = Modifier,
) {
    var showDetails by remember { mutableStateOf(false) }
    val shortTierKey = when (profile.tier) {
        MediaQualityTier.ULTRA_4K -> "media_tier_short_4k"
        MediaQualityTier.HD_1080P -> "media_tier_short_1080p"
        MediaQualityTier.COMPACT_720P -> "media_tier_short_720p"
        MediaQualityTier.LOW_LORA -> "media_tier_short_lora"
    }
    Card(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(tr("contact_media_quality_title"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(tr(shortTierKey), style = MaterialTheme.typography.bodyMedium)
            }
            IconButton(onClick = { showDetails = true }, modifier = Modifier.handCursor()) {
                Icon(Icons.AutoMirrored.Filled.HelpOutline, contentDescription = tr("contact_media_quality_help_cd"), tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
    if (showDetails) {
        SharedContactMediaQualityDetailsDialog(profile = profile, onDismiss = { showDetails = false })
    }
}

@Composable
fun SharedContactMediaQualityDetailsDialog(
    profile: EffectiveMediaProfile,
    onDismiss: () -> Unit,
) {
    val tierKey = when (profile.tier) {
        MediaQualityTier.ULTRA_4K -> "media_tier_4k"
        MediaQualityTier.HD_1080P -> "media_tier_1080p"
        MediaQualityTier.COMPACT_720P -> "media_tier_720p"
        MediaQualityTier.LOW_LORA -> "media_tier_lora"
    }
    val reasonKey = when (profile.resolutionReason) {
        MediaResolutionReason.AUTO_LAN_FAST,
        MediaResolutionReason.SELF_NOTE_LOCAL, -> "media_reason_lan_fast"
        MediaResolutionReason.AUTO_TCP_FAST_LINK -> "media_reason_tcp_fast"
        MediaResolutionReason.AUTO_TCP_COLD_DEFAULT -> "media_reason_tcp_cold"
        MediaResolutionReason.AUTO_TCP_MULTI_HOP -> "media_reason_tcp_multihop"
        MediaResolutionReason.AUTO_BLE_DEFAULT -> "media_reason_ble"
        MediaResolutionReason.AUTO_HIGH_LATENCY_720P -> "media_reason_high_latency"
        MediaResolutionReason.AUTO_DIRECT_LORA_ROUTE -> "media_reason_lora_route"
        MediaResolutionReason.AUTO_LORA_ONLY_ONLINE -> "media_reason_lora_online"
        MediaResolutionReason.AUTO_SLOW_LINK_HEURISTIC -> "media_reason_slow_link"
        MediaResolutionReason.MANUAL_HIGH,
        MediaResolutionReason.MANUAL_COMPACT,
        MediaResolutionReason.MANUAL_LORA, -> "media_reason_manual"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("contact_media_quality_title")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr(tierKey), style = MaterialTheme.typography.titleSmall)
                Text(tr(reasonKey), style = MaterialTheme.typography.bodyMedium)
                if (profile.observedMtu != null && profile.observedRttMs != null) {
                    Text(
                        tr("media_metrics_detail", profile.observedMtu, profile.observedRttMs),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (profile.isLoraConstrained) {
                    val loraBodyKey = when (profile.fallbackReason) {
                        MediaFallbackReason.DIRECT_LORA_ROUTE -> "lora_media_dialog_body_route"
                        MediaFallbackReason.LORA_ONLY_ONLINE -> "lora_media_dialog_body_online"
                        MediaFallbackReason.SLOW_LINK_HEURISTIC -> "lora_media_dialog_body_slow"
                        MediaFallbackReason.MANUAL_LORA_MODE,
                        MediaFallbackReason.NONE, -> "lora_media_dialog_body_manual"
                    }
                    Text(
                        tr(loraBodyKey),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.handCursor()) {
                Text(tr("action_close"))
            }
        },
    )
}

fun mediaQualityLabelKey(mode: MediaQualityMode): String = when (mode) {
    MediaQualityMode.AUTO -> "media_quality_auto"
    MediaQualityMode.HIGH_ORIGINAL -> "media_quality_high"
    MediaQualityMode.COMPACT_720P -> "media_quality_compact"
    MediaQualityMode.LOW_LORA -> "media_quality_low_lora"
}

fun mediaQualitySubKey(mode: MediaQualityMode): String = when (mode) {
    MediaQualityMode.AUTO -> "media_quality_auto_sub"
    MediaQualityMode.HIGH_ORIGINAL -> "media_quality_high_sub"
    MediaQualityMode.COMPACT_720P -> "media_quality_compact_sub"
    MediaQualityMode.LOW_LORA -> "media_quality_low_lora_sub"
}

@Composable
fun SharedMediaQualityPickerDialog(
    currentMode: MediaQualityMode,
    onSelect: (MediaQualityMode) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("settings_media_quality")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MediaQualityMode.entries.forEach { option ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .handCursor()
                            .clickable { onSelect(option) }
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = option == currentMode, onClick = { onSelect(option) })
                        Column(modifier = Modifier.weight(1f)) {
                            Text(tr(mediaQualityLabelKey(option)), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = tr(mediaQualitySubKey(option)),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.handCursor()) {
                Text(tr("action_close"))
            }
        },
    )
}
