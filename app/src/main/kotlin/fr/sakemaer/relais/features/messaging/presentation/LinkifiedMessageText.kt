package fr.sakemaer.relais.features.messaging.presentation

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import fr.sakemaer.relais.features.messaging.domain.MessageLinkParser

private const val LINK_ANNOTATION_TAG = "URL"

@Composable
fun LinkifiedMessageText(
    text: String,
    style: TextStyle,
    color: Color,
    linkColor: Color,
    onOpenUrl: (String) -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val links = remember(text) { MessageLinkParser.extractLinks(text) }
    if (links.isEmpty()) {
        Text(
            text = text,
            style = style,
            color = color,
            modifier = modifier,
        )
        return
    }

    val annotated = remember(text, links, linkColor) {
        buildAnnotatedString {
            append(text)
            for (span in links) {
                addStyle(
                    style = SpanStyle(
                        color = linkColor,
                        textDecoration = TextDecoration.Underline,
                    ),
                    start = span.start,
                    end = span.end,
                )
                addStringAnnotation(
                    tag = LINK_ANNOTATION_TAG,
                    annotation = span.url,
                    start = span.start,
                    end = span.end,
                )
            }
        }
    }

    var layoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }

    Text(
        text = annotated,
        style = style,
        color = color,
        onTextLayout = { layoutResult = it },
        modifier = modifier.pointerInput(annotated, onOpenUrl, onLongPress) {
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
