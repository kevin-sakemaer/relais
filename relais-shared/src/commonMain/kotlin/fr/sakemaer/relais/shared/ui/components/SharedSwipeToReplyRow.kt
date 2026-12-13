package fr.sakemaer.relais.shared.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.features.messaging.domain.ReplySwipePolicy
import fr.sakemaer.relais.shared.ui.theme.tr
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Horizontal swipe-to-reply wrapper: incoming rows swipe right, outgoing rows swipe left to self-reply.
 */
@Composable
fun SharedSwipeToReplyRow(
    itemKey: Any,
    outgoing: Boolean,
    onTriggerReply: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val triggerPx = with(density) { ReplySwipePolicy.TRIGGER_THRESHOLD_DP.dp.toPx() }
    val maxPx = with(density) { ReplySwipePolicy.MAX_OFFSET_DP.dp.toPx() }
    val offsetX = remember(itemKey) { Animatable(0f) }
    var hapticFired by remember(itemKey) { mutableStateOf(false) }

    val dragState = rememberDraggableState { delta ->
        val next = ReplySwipePolicy.clampOffsetPx(outgoing, offsetX.value + delta, maxPx)
        val crossed = ReplySwipePolicy.shouldTriggerReply(outgoing, next, triggerPx)
        if (crossed && !hapticFired) {
            hapticFired = true
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        } else if (!crossed) {
            hapticFired = false
        }
        scope.launch { offsetX.snapTo(next) }
    }

    val progress = ReplySwipePolicy.progress(offsetX.value, triggerPx)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .draggable(
                state = dragState,
                orientation = Orientation.Horizontal,
                onDragStopped = {
                    val trigger = ReplySwipePolicy.shouldTriggerReply(outgoing, offsetX.value, triggerPx)
                    hapticFired = false
                    if (trigger) onTriggerReply()
                    scope.launch {
                        offsetX.animateTo(
                            targetValue = 0f,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                stiffness = Spring.StiffnessMediumLow,
                            ),
                        )
                    }
                },
            ),
    ) {
        if (progress > 0.05f) {
            val ready = progress >= 1f
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(if (outgoing) Alignment.CenterEnd else Alignment.CenterStart)
                    .padding(horizontal = 16.dp)
                    .size(36.dp)
                    .scale(0.65f + 0.35f * progress)
                    .alpha(progress)
                    .clip(CircleShape)
                    .background(
                        if (ready) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerHigh,
                    ),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Reply,
                    contentDescription = tr("action_reply"),
                    modifier = Modifier.size(18.dp),
                    tint = if (ready) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
        Box(modifier = Modifier.offset { IntOffset(offsetX.value.roundToInt(), 0) }) {
            content()
        }
    }
}
