package fr.sakemaer.relais.features.settings.presentation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.location.domain.model.LiveLocationInterval
import fr.sakemaer.relais.features.media.domain.MediaQualityMode
import fr.sakemaer.relais.ui.theme.ThemeMode

@Composable
internal fun AppearanceSettingsDialog(
    themeMode: ThemeMode,
    dynamicColors: Boolean,
    onChangeThemeMode: (ThemeMode) -> Unit,
    onToggleDynamicColors: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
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
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        },
    )
}

@Composable
internal fun LiveLocationIntervalSettingsDialog(
    liveLocationInterval: LiveLocationInterval,
    onChangeLiveLocationInterval: (LiveLocationInterval) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_live_location_interval)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LiveLocationInterval.entries.forEach { option ->
                    ThemeOptionRow(
                        label = settingsIntervalLabelFor(option),
                        selected = liveLocationInterval == option,
                        onClick = {
                            onChangeLiveLocationInterval(option)
                            onDismiss()
                        },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        },
    )
}

@Composable
internal fun settingsIntervalLabelFor(interval: LiveLocationInterval): String = stringResource(
    when (interval) {
        LiveLocationInterval.ONE_MIN -> R.string.location_interval_1m
        LiveLocationInterval.FIVE_MIN -> R.string.location_interval_5m
        LiveLocationInterval.TEN_MIN -> R.string.location_interval_10m
        LiveLocationInterval.FIFTEEN_MIN -> R.string.location_interval_15m
        LiveLocationInterval.THIRTY_MIN -> R.string.location_interval_30m
    },
)

@Composable
internal fun MediaQualitySettingsDialog(
    selectedMode: MediaQualityMode,
    onSelectMode: (MediaQualityMode) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_media_quality)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                MediaQualityMode.entries.forEach { option ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSelectMode(option)
                                onDismiss()
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selectedMode == option,
                            onClick = {
                                onSelectMode(option)
                                onDismiss()
                            },
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(mediaQualityLabelFor(option))
                            Text(
                                text = stringResource(mediaQualitySubResFor(option)),
                                style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                                color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        },
    )
}

@Composable
internal fun mediaQualityLabelFor(mode: MediaQualityMode): String = stringResource(
    when (mode) {
        MediaQualityMode.AUTO -> R.string.media_quality_auto
        MediaQualityMode.HIGH_ORIGINAL -> R.string.media_quality_high
        MediaQualityMode.COMPACT_720P -> R.string.media_quality_compact
        MediaQualityMode.LOW_LORA -> R.string.media_quality_low_lora
    },
)

private fun mediaQualitySubResFor(mode: MediaQualityMode): Int = when (mode) {
    MediaQualityMode.AUTO -> R.string.media_quality_auto_sub
    MediaQualityMode.HIGH_ORIGINAL -> R.string.media_quality_high_sub
    MediaQualityMode.COMPACT_720P -> R.string.media_quality_compact_sub
    MediaQualityMode.LOW_LORA -> R.string.media_quality_low_lora_sub
}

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
