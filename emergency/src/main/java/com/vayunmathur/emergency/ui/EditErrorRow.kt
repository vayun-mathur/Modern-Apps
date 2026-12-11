package com.vayunmathur.emergency.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.emergency.R
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.Text

/** Inline dismissible error row with polite live-region semantics and >=48dp touch target. */
@Composable
fun EditErrorRow(
    text: String,
    onDismiss: () -> Unit,
) {
    val dismissLabel = stringResource(R.string.dismiss_error)
    ListItem(
        headlineContent = {
            Text(
                text = text,
                color = MaterialTheme.colorScheme.error,
            )
        },
        trailingContent = { IconClose() },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier =
            Modifier
                .heightIn(min = 48.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .clickable(
                    role = Role.Button,
                    onClickLabel = dismissLabel,
                    onClick = onDismiss,
                ),
    )
}
