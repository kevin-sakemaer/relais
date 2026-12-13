package fr.sakemaer.relais.features.messaging.presentation

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.messaging.domain.model.ConversationTypingSummary
import kotlin.math.PI
import kotlin.math.sin

@Composable
fun formatTypingIndicatorText(summary: ConversationTypingSummary): String {
    val primaryName = summary.primaryName
    val secondaryName = summary.secondaryName
    return when {
        primaryName != null && secondaryName != null -> stringResource(
            if (summary.allVoice) R.string.typing_voice_group_two else R.string.typing_group_two,
            primaryName,
            secondaryName,
        )
        primaryName != null -> stringResource(
            if (summary.allVoice) R.string.typing_voice_group_one else R.string.typing_group_one,
            primaryName,
        )
        summary.activeCount >= 3 -> stringResource(
            if (summary.allVoice) R.string.typing_voice_group_many else R.string.typing_group_many,
            summary.activeCount,
        )
        else -> stringResource(if (summary.allVoice) R.string.typing_voice_direct else R.string.typing_single_direct)
    }
}

@Composable
fun TypingIndicatorBubble(summary: ConversationTypingSummary) {
    val transition = rememberInfiniteTransition(label = "typingDots")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1050, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "typingPhase",
    )
    val bubbleShape = RoundedCornerShape(
        topStart = 18.dp,
        topEnd = 18.dp,
        bottomStart = 4.dp,
        bottomEnd = 18.dp,
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            shape = bubbleShape,
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (summary.primaryName != null || summary.activeCount >= 3) {
                    Text(
                        text = formatTypingIndicatorText(summary),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (summary.allVoice) {
                        val micAlpha = 0.55f + 0.45f * ((sin(phase.toDouble()).toFloat() + 1f) * 0.5f)
                        Icon(
                            imageVector = Icons.Default.Mic,
                            contentDescription = stringResource(R.string.typing_voice_direct),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .size(16.dp)
                                .alpha(micAlpha),
                        )
                    }
                    for (idx in 0 until 3) {
                        val wave = sin((phase - idx * 0.85f).toDouble()).toFloat().coerceAtLeast(0f)
                        Box(
                            modifier = Modifier
                                .offset(y = (-3.5f * wave).dp)
                                .size(7.dp)
                                .clip(CircleShape)
                                .alpha(0.38f + 0.62f * wave)
                                .background(MaterialTheme.colorScheme.onSurfaceVariant),
                        )
                    }
                }
            }
        }
    }
}
