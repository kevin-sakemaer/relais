package fr.sakemaer.relais.shared.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.features.messaging.domain.MessageLinkParser
import fr.sakemaer.relais.features.messaging.domain.model.ConversationTypingSummary
import fr.sakemaer.relais.shared.ui.theme.tr
import kotlin.math.PI
import kotlin.math.sin

private const val LINK_ANNOTATION_TAG = "URL"

@Composable
fun formatSharedTypingIndicatorText(summary: ConversationTypingSummary): String {
    val primaryName = summary.primaryName
    val secondaryName = summary.secondaryName
    return when {
        primaryName != null && secondaryName != null -> tr(
            if (summary.allVoice) "typing_voice_group_two" else "typing_group_two",
            primaryName,
            secondaryName,
        )
        primaryName != null -> tr(
            if (summary.allVoice) "typing_voice_group_one" else "typing_group_one",
            primaryName,
        )
        summary.activeCount >= 3 -> tr(
            if (summary.allVoice) "typing_voice_group_many" else "typing_group_many",
            summary.activeCount,
        )
        else -> tr(if (summary.allVoice) "typing_voice_direct" else "typing_single_direct")
    }
}

@Composable
fun SharedTypingIndicatorBubble(summary: ConversationTypingSummary) {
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
    val bubbleShape = sharedMessageBubbleShape(outgoing = false)
    val accessibleLabel = formatSharedTypingIndicatorText(summary)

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
            modifier = Modifier.semantics { contentDescription = accessibleLabel },
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (summary.primaryName != null || summary.activeCount >= 3) {
                    Text(
                        text = formatSharedTypingIndicatorText(summary),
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
                            contentDescription = tr("typing_voice_direct"),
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

@Composable
fun SharedLinkifiedMessageText(
    text: String,
    style: TextStyle,
    color: Color,
    linkColor: Color,
    onOpenUrl: (String) -> Unit,
    onLongPress: () -> Unit = {},
    modifier: Modifier = Modifier,
    highlightQuery: String = "",
    linksEnabled: Boolean = true,
) {
    val highlightBg = MaterialTheme.colorScheme.tertiaryContainer
    val highlightFg = MaterialTheme.colorScheme.onTertiaryContainer
    if (!linksEnabled) {
        if (highlightQuery.isNotBlank()) {
            Text(
                text = buildHighlightedSearchAnnotatedString(text, highlightQuery, highlightBg, highlightFg),
                style = style,
                color = color,
                modifier = modifier,
            )
        } else {
            Text(text = text, style = style, color = color, modifier = modifier)
        }
        return
    }
    val links = remember(text) { MessageLinkParser.extractLinks(text) }
    if (links.isEmpty()) {
        Text(text = text, style = style, color = color, modifier = modifier)
        return
    }
    val annotated = remember(text, links, linkColor) {
        buildAnnotatedString {
            append(text)
            for (span in links) {
                addStyle(
                    style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
                    start = span.start,
                    end = span.end,
                )
                addStringAnnotation(tag = LINK_ANNOTATION_TAG, annotation = span.url, start = span.start, end = span.end)
            }
        }
    }
    var layoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
    var isHoveringLink by remember(annotated) { mutableStateOf(false) }
    Text(
        text = annotated,
        style = style,
        color = color,
        onTextLayout = { layoutResult = it },
        modifier = modifier
            .handCursor(enabled = isHoveringLink)
            .pointerInput(annotated) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        when (event.type) {
                            PointerEventType.Exit -> isHoveringLink = false
                            PointerEventType.Move, PointerEventType.Enter -> {
                                val pos = event.changes.firstOrNull()?.position
                                val offset = if (pos != null) layoutResult?.getOffsetForPosition(pos) else null
                                isHoveringLink = offset != null &&
                                    annotated.getStringAnnotations(LINK_ANNOTATION_TAG, offset, offset).isNotEmpty()
                            }
                        }
                    }
                }
            }
            .pointerInput(annotated, onOpenUrl, onLongPress) {
                detectTapGestures(
                    onTap = { pos ->
                        val offset = layoutResult?.getOffsetForPosition(pos) ?: return@detectTapGestures
                        annotated.getStringAnnotations(LINK_ANNOTATION_TAG, offset, offset)
                            .firstOrNull()
                            ?.let { onOpenUrl(it.item) }
                    },
                    onLongPress = { onLongPress() },
                )
            },
    )
}
