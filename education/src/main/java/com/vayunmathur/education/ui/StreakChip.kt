package com.vayunmathur.education.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import com.vayunmathur.education.R
import com.vayunmathur.library.ui.AssistChip
import com.vayunmathur.library.ui.AssistChipDefaults
import com.vayunmathur.library.ui.IconFire
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/** Streak indicator ("🔥 N"). */
@Composable
fun StreakChip(count: Int) {
    AssistChip(
        onClick = {},
        enabled = false,
        label = { Text(pluralStringResource(R.plurals.day_count, count, count)) },
        leadingIcon = { IconFire(tint = MaterialTheme.colorScheme.tertiary) },
        colors = AssistChipDefaults.assistChipColors(
            disabledLabelColor = MaterialTheme.colorScheme.onSurface,
        ),
    )
}
