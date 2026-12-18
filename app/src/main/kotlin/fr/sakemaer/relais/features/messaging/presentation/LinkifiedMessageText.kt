package fr.sakemaer.relais.features.messaging.presentation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import fr.sakemaer.relais.shared.ui.components.SharedLinkifiedMessageText

@Composable
fun LinkifiedMessageText(
    text: String,
    style: TextStyle,
    color: Color,
    linkColor: Color,
    onOpenUrl: (String) -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
    highlightQuery: String = "",
    linksEnabled: Boolean = true,
) = SharedLinkifiedMessageText(
    text = text,
    style = style,
    color = color,
    linkColor = linkColor,
    onOpenUrl = onOpenUrl,
    onLongPress = onLongPress,
    modifier = modifier,
    highlightQuery = highlightQuery,
    linksEnabled = linksEnabled,
)
