package com.nexus.os

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection

// Explicit paragraph direction keeps slash commands, JSON and durations in reading order.
@Composable
internal fun TechnicalText(value: String, modifier: Modifier = Modifier,
                           style: TextStyle = MaterialTheme.typography.bodySmall) {
    Text(value, modifier = modifier.fillMaxWidth(), style = style.copy(
        textDirection = TextDirection.Ltr, textAlign = TextAlign.Left,
        fontFamily = FontFamily.Monospace))
}

@Composable
internal fun ConversationText(value: String, modifier: Modifier = Modifier,
                              style: TextStyle = MaterialTheme.typography.bodyLarge) {
    if (ChatPresentation.isCommand(value)) TechnicalText(value, modifier, style)
    else Text(value, modifier = modifier.fillMaxWidth(), style = style.copy(
        textDirection = TextDirection.ContentOrLtr, textAlign = TextAlign.Start))
}
