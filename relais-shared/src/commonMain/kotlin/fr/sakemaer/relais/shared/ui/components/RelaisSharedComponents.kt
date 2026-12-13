package fr.sakemaer.relais.shared.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.shared.core.SharedConnectivityBadge
import fr.sakemaer.relais.shared.ui.theme.tr
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs

private val SharedAvatarPalette = listOf(
    Color(0xFF0E6565),
    Color(0xFF3E6373),
    Color(0xFF525E7D),
    Color(0xFF7B506F),
    Color(0xFF4F6D4A),
    Color(0xFF8C5A3C),
)

@Composable
fun SharedRelaisAvatar(
    name: String,
    idHint: String = name,
    size: Dp = 44.dp,
    modifier: Modifier = Modifier,
) {
    val clean = name.trim().ifBlank { "?" }
    val parts = clean.split(Regex("\\s+")).filter { it.isNotEmpty() }
    val initials = when {
        parts.size >= 2 -> "${parts[0].first().uppercaseChar()}${parts[1].first().uppercaseChar()}"
        else -> clean.take(2).uppercase()
    }
    val bgColor = SharedAvatarPalette[abs(idHint.hashCode()) % SharedAvatarPalette.size]

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(bgColor),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initials,
            color = Color.White,
            style = if (size >= 56.dp) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
fun SharedSelfNoteAvatar(
    size: Dp = 44.dp,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.size(size),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Default.Bookmark,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(size * 0.5f),
            )
        }
    }
}

@Composable
fun SharedConnectivityStatusPill(
    badge: SharedConnectivityBadge,
    modifier: Modifier = Modifier,
) {
    val (labelKey, dotColor) = when (badge) {
        SharedConnectivityBadge.CONNECTED -> "status_connected" to Color(0xFF22A06B)
        SharedConnectivityBadge.LOCAL_ONLY -> "status_local_only" to Color(0xFF0B66E4)
        SharedConnectivityBadge.OFFLINE -> "status_offline" to Color(0xFFE34935)
        SharedConnectivityBadge.CONNECTING -> "status_connecting" to Color(0xFFCF9F02)
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Text(
                text = tr(labelKey),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private val BRAND_STEM_PATH_DATA =
    "M35.00,72.35 L35.00,44.99 A13.79,13.79 0 0,1 48.79,31.20 L59.21,31.20 A13.79,13.79 0 0,1 62.90,58.28 L60.71,55.48 A14.29,14.29 0 0,0 50.91,50.05 L59.21,50.05 A5.05,5.05 0 0,0 59.21,39.94 L48.79,39.94 A5.05,5.05 0 0,0 43.74,44.99 L43.74,72.35 A4.37,4.37 0 0,1 35.00,72.35 Z"
private val BRAND_LEG_PATH_DATA =
    "M39.37,72.35 L39.37,64.26 A10.07,10.07 0 0,1 57.38,58.07 L68.52,72.35"

private fun scaledPath(pathData: String, scale: Float, offsetX: Float, offsetY: Float): Path {
    val src = PathParser().parsePathString(pathData).toPath()
    val matrix = androidx.compose.ui.graphics.Matrix()
    matrix.translate(offsetX, offsetY)
    matrix.scale(scale, scale)
    src.transform(matrix)
    return src
}

@Composable
fun SharedRelaisBrandBadge(
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val corner = this.size.minDimension * 0.28f
        drawRoundRect(
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFF0F303F), Color(0xFF137073), Color(0xFF16A19A)),
                start = Offset(0f, this.size.height),
                end = Offset(this.size.width, 0f),
            ),
            cornerRadius = CornerRadius(corner, corner),
        )
        // Map the 108dp adaptive foreground (content centered roughly 26..82) cleanly into badge bounds
        val zoom = 1.38f
        val scale = (this.size.minDimension / 108f) * zoom
        val off = -this.size.minDimension * (zoom - 1f) / 2f
        val stem = scaledPath(BRAND_STEM_PATH_DATA, scale, off, off)
        val leg = scaledPath(BRAND_LEG_PATH_DATA, scale, off, off)
        drawPath(stem, color = Color.White)
        drawPath(
            leg,
            color = Color(0xFFD6F6F2).copy(alpha = 0.80f),
            style = Stroke(width = 8.74f * scale, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
fun SharedRelaisAnimatedBrandLogo(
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
        if (inboundMessagePulseSeq > lastHandledSeq) lastHandledSeq = inboundMessagePulseSeq
        if (!shouldAnimate) return@LaunchedEffect

        coroutineScope {
            launch {
                rippleProgress.snapTo(0f)
                rippleProgress.animateTo(1f, animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing))
            }
            launch {
                scale.snapTo(1f)
                scale.animateTo(1.18f, animationSpec = tween(durationMillis = 110))
                scale.animateTo(1f, animationSpec = spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium))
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
            .clip(RoundedCornerShape(14.dp))
            .handCursor()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                manualPulseSeq++
            },
        contentAlignment = Alignment.Center,
    ) {
        val p = rippleProgress.value
        if (p > 0f && p < 1f) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val baseRadius = this.size.minDimension * 0.34f
                val maxRadius = this.size.minDimension * 0.50f
                drawCircle(
                    color = Color(0xFF16A19A).copy(alpha = ((1f - p) * 0.75f).coerceIn(0f, 1f)),
                    radius = baseRadius + (maxRadius - baseRadius) * p,
                    style = Stroke(width = 2.6.dp.toPx() * (1f - p * 0.5f)),
                )
            }
        }
        SharedRelaisBrandBadge(
            modifier = Modifier.graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
                rotationZ = rotation.value
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedOverlayTopBar(
    title: String,
    useTrailingCloseButton: Boolean,
    showNavigationBack: Boolean = !useTrailingCloseButton,
    onCloseOrBack: () -> Unit,
    onClosePanel: (() -> Unit)? = null,
    subtitle: String? = null,
) {
    TopAppBar(
        title = {
            if (subtitle == null) {
                Text(title)
            } else {
                androidx.compose.foundation.layout.Column {
                    Text(title)
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        navigationIcon = {
            if (showNavigationBack) {
                IconButton(onClick = onCloseOrBack, modifier = Modifier.handCursor()) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("action_close"))
                }
            }
        },
        actions = {
            if (useTrailingCloseButton) {
                IconButton(onClick = onCloseOrBack, modifier = Modifier.handCursor()) {
                    Icon(Icons.Default.Close, contentDescription = tr("action_close"))
                }
            } else if (onClosePanel != null) {
                IconButton(onClick = onClosePanel, modifier = Modifier.handCursor()) {
                    Icon(Icons.Default.Close, contentDescription = tr("action_close"))
                }
            }
        },
    )
}
