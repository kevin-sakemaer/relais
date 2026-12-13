package fr.sakemaer.relais.features.messaging.presentation

import androidx.compose.runtime.Composable
import fr.sakemaer.relais.features.messaging.domain.model.ConversationTypingSummary
import fr.sakemaer.relais.shared.ui.components.SharedTypingIndicatorBubble
import fr.sakemaer.relais.shared.ui.components.formatSharedTypingIndicatorText

@Composable
fun formatTypingIndicatorText(summary: ConversationTypingSummary): String =
    formatSharedTypingIndicatorText(summary)

@Composable
fun TypingIndicatorBubble(summary: ConversationTypingSummary) =
    SharedTypingIndicatorBubble(summary)
