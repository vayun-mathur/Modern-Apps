package com.vayunmathur.appstore.ui.tv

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
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.vayunmathur.appstore.R
import com.vayunmathur.appstore.data.AppTracker
import com.vayunmathur.library.tv.TvBadge

/**
 * Static DEX tracker scan breakdown for the Android TV app detail page.
 *
 * Mirrors the phone breakdown using 10-foot TV typography and [TvBadge] status pills.
 * Omitted when [trackers] is `null` (version not scanned).
 */
@Composable
fun TvStoreTrackersSection(
    trackers: List<AppTracker>?,
    modifier: Modifier = Modifier,
) {
    if (trackers == null) return
    val scheme = MaterialTheme.colorScheme
    val (container, content) =
        if (trackers.isEmpty()) {
            scheme.primaryContainer to scheme.onPrimaryContainer
        } else {
            scheme.errorContainer to scheme.onErrorContainer
        }
    val summaryLabel =
        if (trackers.isEmpty()) {
            stringResource(R.string.trackers_none_detected)
        } else {
            pluralStringResource(R.plurals.trackers_count, trackers.size, trackers.size)
        }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = stringResource(R.string.detail_trackers),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = scheme.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TvBadge(
                text = summaryLabel,
                container = container,
                content = content,
            )
            trackers.forEach { tracker ->
                TvTrackerItemRow(tracker = tracker)
            }
        }
    }
}

@Composable
private fun TvTrackerItemRow(tracker: AppTracker) {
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
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = scheme.onSurface,
        )
        if (tracker.categories.isNotEmpty()) {
            Text(
                text = tracker.categories.joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
            )
        }
    }
}
