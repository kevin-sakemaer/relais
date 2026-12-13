package fr.sakemaer.relais.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Relais Home TopAppBar brand emblem (layered teal "R" monogram).
 * Pulses with a teal ripple and playful bounce/tilt whenever a new inbound message arrives
 * or when tapped.
 */
@Composable
fun RelaisAnimatedBrandLogo(
    inboundMessagePulseSeq: Long,
    modifier: Modifier = Modifier,
) {
    var lastHandledSeq by remember { mutableLongStateOf(inboundMessagePulseSeq) }
    var manualPulseSeq by remember { mutableIntStateOf(0) }

    val scale = remember { Animatable(1f) }
    val rotation = remember { Animatable(0f) }
    val rippleProgress = remember { Animatable(0f) }

    LaunchedEffect(inboundMessagePulseSeq, manualPulseSeq) {
        val shouldAnimate = inboundMessagePulseSeq > lastHandledSeq || manualPulseSeq > 0
        if (inboundMessagePulseSeq > lastHandledSeq) {
            lastHandledSeq = inboundMessagePulseSeq
        }
        if (!shouldAnimate) return@LaunchedEffect

        coroutineScope {
            launch {
                rippleProgress.snapTo(0f)
                rippleProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing),
                )
            }
            launch {
                scale.snapTo(1f)
                scale.animateTo(1.18f, animationSpec = tween(durationMillis = 110))
                scale.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMedium,
                    ),
                )
            }
            launch {
                rotation.snapTo(0f)
                rotation.animateTo(
                    targetValue = 0f,
                    animationSpec = keyframes {
                        durationMillis = 480
                        (-8f) at 100
                        6f at 220
                        (-2.5f) at 340
                        0f at 480
                    },
                )
            }
        }
    }

    Box(
        modifier = modifier
            .size(46.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                manualPulseSeq++
            },
        contentAlignment = Alignment.Center,
    ) {
        val p = rippleProgress.value
        if (p > 0f && p < 1f) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val baseRadius = size.minDimension * 0.34f
                val maxRadius = size.minDimension * 0.50f
                val radius = baseRadius + (maxRadius - baseRadius) * p
                val alpha = ((1f - p) * 0.75f).coerceIn(0f, 1f)
                drawCircle(
                    color = Color(0xFF16A19A).copy(alpha = alpha),
                    radius = radius,
                    style = Stroke(width = 2.6.dp.toPx() * (1f - p * 0.5f)),
                )
            }
        }

        Box(
            modifier = Modifier
                .size(36.dp)
                .graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                    rotationZ = rotation.value
                }
                .clip(RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(R.drawable.ic_launcher_background),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().scale(1.38f),
            )
            Image(
                painter = painterResource(R.drawable.ic_launcher_foreground),
                contentDescription = stringResource(R.string.app_name),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().scale(1.38f),
            )
        }
    }
}
