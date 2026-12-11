package com.vayunmathur.education.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.vayunmathur.education.R
import com.vayunmathur.library.ui.AssistChip
import com.vayunmathur.library.ui.AssistChipDefaults
import com.vayunmathur.library.ui.IconStar
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/** Total stars indicator ("⭐ N"). */
@Composable
fun StarsChip(count: Int) {
    val description = pluralStringResource(R.plurals.stars_count, count, count)
    AssistChip(
        onClick = {},
        enabled = false,
        modifier =
            Modifier.semantics(mergeDescendants = true) {
                contentDescription = description
            },
        label = { Text(count.toString()) },
        leadingIcon = { IconStar(tint = MaterialTheme.colorScheme.tertiary) },
        colors =
            AssistChipDefaults.assistChipColors(
                disabledLabelColor = MaterialTheme.colorScheme.onSurface,
            ),
    )
}
