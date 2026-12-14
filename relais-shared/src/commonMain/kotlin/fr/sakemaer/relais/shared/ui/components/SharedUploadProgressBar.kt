package fr.sakemaer.relais.shared.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.features.messaging.domain.UploadProgressDisplay
import fr.sakemaer.relais.shared.ui.theme.tr

/**
 * Upload progress indicator with an inline cross (`×`) action to cancel the active transfer.
 */
@Composable
fun SharedUploadProgressBar(
    display: UploadProgressDisplay,
    contentColor: Color,
    onCancelUpload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val barMod = Modifier
                .width(184.dp)
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
            if (display.fraction != null) {
                LinearProgressIndicator(progress = { display.fraction }, modifier = barMod)
                Text(
                    text = tr("state_uploading_percent", display.percent ?: 0),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor.copy(alpha = 0.85f),
                )
            } else {
                LinearProgressIndicator(modifier = barMod)
                Text(
                    text = tr("state_sending"),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor.copy(alpha = 0.85f),
                )
            }
        }
        IconButton(
            onClick = onCancelUpload,
            modifier = Modifier.size(28.dp).handCursor(),
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = tr("action_cancel_upload"),
                modifier = Modifier.size(16.dp),
                tint = contentColor.copy(alpha = 0.85f),
            )
        }
    }
}
