package com.vayunmathur.launcher.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.launcher.domain.Launcher3Geometry
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/**
 * Stock popup row, NOT the shared SettingsRow: Launcher3 popups use
 * bg_popup_item_height (52dp), popup_padding_start/end (10/14dp) and the
 * popup surface colour, while SettingsRow is an M3 ListItem with its own
 * min height and theme colours. Reusing SettingsRow made popup rows too
 * tall and shade-mismatched.
 */
@Composable
fun PopupRow(
    title: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    leadingContent: @Composable (() -> Unit)? = null,
    trailingContent: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .height(Launcher3Geometry.PopupItemHeightDp.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(
                start = Launcher3Geometry.PopupPaddingStartDp.dp,
                end = Launcher3Geometry.PopupPaddingEndDp.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leadingContent?.invoke()
        Text(
            title,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = if (leadingContent != null) 12.dp else 0.dp).weight(1f),
        )
        trailingContent?.invoke()
    }
}
