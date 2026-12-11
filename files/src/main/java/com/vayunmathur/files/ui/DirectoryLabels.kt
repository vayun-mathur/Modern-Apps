package com.vayunmathur.files.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.files.R
import com.vayunmathur.files.platform.SortBy
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.R as UiR

/** Sort-option label for the directory overflow menu. */
@Composable
internal fun sortLabel(sortBy: SortBy): String =
    stringResource(
        when (sortBy) {
            SortBy.NAME -> UiR.string.name
            SortBy.DATE -> UiR.string.date
            SortBy.SIZE -> R.string.sort_size
            SortBy.TYPE -> R.string.sort_type
        },
    )

/** Section heading inside the directory parent pane. */
@Composable
internal fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier =
            Modifier
                .padding(start = 16.dp, top = 16.dp, bottom = 4.dp)
                .semantics { heading() },
    )
}
