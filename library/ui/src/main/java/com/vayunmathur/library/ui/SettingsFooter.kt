package com.vayunmathur.library.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Explanatory text under a settings section heading: what the rows below it
 * do, in the small secondary style every settings screen already uses for
 * this paragraph.
 *
 * Deliberately just the text style, with no padding of its own: the screens
 * that use it place it inside their own padded column, and baking padding in
 * here would indent it twice there. Pass a [modifier] for spacing.
 */
@Composable
fun SettingsFooter(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        modifier = modifier,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
