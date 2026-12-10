package com.vayunmathur.education.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.library.ui.AssistChip
import com.vayunmathur.library.ui.AssistChipDefaults
import com.vayunmathur.library.ui.IconStar
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/** Total stars indicator ("⭐ N"). */
@Composable
fun StarsChip(count: Int) {
    AssistChip(
        onClick = {},
        enabled = false,
        label = { Text(count.toString()) },
        leadingIcon = { IconStar(tint = MaterialTheme.colorScheme.tertiary) },
        colors = AssistChipDefaults.assistChipColors(
            disabledLabelColor = MaterialTheme.colorScheme.onSurface,
        ),
    )
}
