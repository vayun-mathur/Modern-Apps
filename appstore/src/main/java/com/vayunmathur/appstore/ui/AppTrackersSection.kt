package com.vayunmathur.appstore.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.appstore.R
import com.vayunmathur.appstore.data.AppTracker
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/**
 * Static DEX tracker scan breakdown for the phone/tablet app detail page.
 *
 * Omitted when [trackers] is `null` (version not scanned); displays a positive
 * clean pill when scanned with 0 trackers detected, or a highlighted count pill
 * followed by each detected tracker's name and categories.
 */
@Composable
fun AppTrackersSection(
    trackers: List<AppTracker>?,
    modifier: Modifier = Modifier,
) {
    if (trackers == null) return

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.detail_trackers),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.semantics { heading() },
        )
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TrackerSummaryPill(count = trackers.size)
            trackers.forEach { tracker ->
                TrackerItemRow(tracker = tracker)
            }
        }
    }
}

@Composable
private fun TrackerSummaryPill(count: Int) {
    val scheme = MaterialTheme.colorScheme
    val (container, content) =
        if (count == 0) {
            scheme.primaryContainer to scheme.onPrimaryContainer
        } else {
            scheme.errorContainer to scheme.onErrorContainer
        }
    val label =
        if (count == 0) {
            stringResource(R.string.trackers_none_detected)
        } else {
            pluralStringResource(R.plurals.trackers_count, count, count)
        }
    Card(
        colors = CardDefaults.cardColors(containerColor = container, contentColor = content),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun TrackerItemRow(tracker: AppTracker) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(start = 4.dp)
                .semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = tracker.name,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = scheme.onSurface,
        )
        if (tracker.categories.isNotEmpty()) {
            Text(
                text = tracker.categories.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
            )
        }
    }
}
