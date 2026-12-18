package fr.sakemaer.relais.shared.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.features.messaging.domain.MessageReactionPolicy
import fr.sakemaer.relais.shared.core.SharedReaction

/** Compact reaction pill row anchored under a shared message bubble. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SharedMessageReactionPills(
    reactions: List<SharedReaction>,
    isOutgoing: Boolean,
    myDestHash: String,
    onReact: (String) -> Unit,
    onOverrideClick: (() -> Unit)? = null,
) {
    if (reactions.isEmpty()) return
    val grouped = reactions.groupBy { it.emoji }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .offset(y = (-6).dp)
            .padding(horizontal = 8.dp),
    ) {
        grouped.forEach { (emoji, list) ->
            val mine = list.any { it.senderHash.equals(myDestHash, ignoreCase = true) }
            val canToggle = onOverrideClick != null || MessageReactionPolicy.canToggleReactionPill(isOutgoing, mine)
            Surface(
                shape = RoundedCornerShape(50),
                color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.surface),
                tonalElevation = 1.dp,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .handCursor(canToggle)
                    .clickable(enabled = canToggle) { onOverrideClick?.invoke() ?: onReact(emoji) },
            ) {
                Text(
                    text = if (list.size > 1) "$emoji ${list.size}" else emoji,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
    }
}
