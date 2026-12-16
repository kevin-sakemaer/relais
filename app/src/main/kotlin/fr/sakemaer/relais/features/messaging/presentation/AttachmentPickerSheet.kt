package fr.sakemaer.relais.features.messaging.presentation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.media.domain.MediaFallbackReason

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttachmentPickerSheet(
    onPickPhotoOrVideo: () -> Unit,
    onTakePhoto: () -> Unit,
    onPickFile: () -> Unit,
    onShareLocation: () -> Unit,
    onShareContact: () -> Unit,
    onDismiss: () -> Unit,
    loraFallbackReason: MediaFallbackReason = MediaFallbackReason.NONE,
    onShowLoraHelp: () -> Unit = {},
) {
    val loraLimited = loraFallbackReason != MediaFallbackReason.NONE
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                AttachTile(
                    icon = Icons.Default.PhotoLibrary,
                    label = stringResource(if (loraLimited) R.string.attach_photo_only else R.string.attach_photo_video),
                    tint = Color(0xFF0E6565),
                    onClick = { onDismiss(); onPickPhotoOrVideo() },
                )
                if (loraLimited) {
                    AttachTile(
                        icon = Icons.Default.VideocamOff,
                        label = stringResource(R.string.attach_video_disabled_lora),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                        showHelpBadge = true,
                        onClick = { onDismiss(); onShowLoraHelp() },
                    )
                }
                AttachTile(
                    icon = Icons.Default.CameraAlt,
                    label = stringResource(R.string.attach_camera),
                    tint = Color(0xFF3E6373),
                    onClick = { onDismiss(); onTakePhoto() },
                )
                AttachTile(
                    icon = Icons.Default.AttachFile,
                    label = stringResource(R.string.attach_file),
                    tint = Color(0xFF525E7D),
                    onClick = { onDismiss(); onPickFile() },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                AttachTile(
                    icon = Icons.Default.LocationOn,
                    label = stringResource(R.string.attach_location),
                    tint = Color(0xFF22A06B),
                    onClick = { onDismiss(); onShareLocation() },
                )
                AttachTile(
                    icon = Icons.Default.Person,
                    label = stringResource(R.string.attach_contact),
                    tint = Color(0xFF8C5A3C),
                    onClick = { onDismiss(); onShareContact() },
                )
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun AttachTile(
    icon: ImageVector,
    label: String,
    tint: Color,
    showHelpBadge: Boolean = false,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(6.dp),
    ) {
        Box {
            Surface(
                shape = CircleShape,
                color = tint.copy(alpha = 0.14f),
                modifier = Modifier.size(56.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = tint,
                    modifier = Modifier.padding(14.dp),
                )
            }
            if (showHelpBadge) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.align(Alignment.TopEnd).offset(x = 2.dp, y = (-2).dp).size(20.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.HelpOutline,
                        contentDescription = stringResource(R.string.lora_media_help_cd),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(3.dp),
                    )
                }
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (showHelpBadge) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
            textAlign = TextAlign.Center,
        )
    }
}
