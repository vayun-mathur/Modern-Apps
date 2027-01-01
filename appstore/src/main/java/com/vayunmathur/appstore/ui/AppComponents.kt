package com.vayunmathur.appstore.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.appstore.R
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/** Where an app came from. Purely factual — the sources are not ranked. */
@Composable
fun SourceChip(
    source: AppSource,
    modifier: Modifier = Modifier,
    expandedProprietary: Boolean = false,
) {
    val label =
        stringResource(
            when {
                source == AppSource.PROPRIETARY && expandedProprietary -> R.string.source_proprietary_expanded
                source == AppSource.MODERN_APPS -> R.string.source_chip_modern_apps
                source == AppSource.FDROID -> R.string.source_chip_fdroid
                source == AppSource.IZZY -> R.string.source_chip_izzy
                source == AppSource.ACCRESCENT -> R.string.source_chip_accrescent
                source == AppSource.PROPRIETARY -> R.string.source_chip_proprietary
                else -> R.string.source_chip_watch_faces
            },
        )
    Text(
        label,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier =
            modifier
                .clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}
