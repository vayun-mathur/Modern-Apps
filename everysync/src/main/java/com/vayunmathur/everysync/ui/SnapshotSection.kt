package com.vayunmathur.everysync.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.everysync.R
import com.vayunmathur.everysync.platform.dataTypeLabelRes
import com.vayunmathur.everysync.sync.SnapshotStore.SnapshotMeta
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.DetailSection
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.is24Hour
import kotlin.time.Instant

/**
 * Daily snapshot recovery: one row per restorable day (newest first).
 * Tapping Restore pushes the `Route.RestoreSnapshotDialog` destination;
 * restore replays records through the sinks as normal merge input — newer
 * edits win by LWW where they conflict, nothing is overwritten.
 */
@Composable
fun SnapshotSection(
    snapshots: List<SnapshotMeta>,
    restoring: Boolean,
    onRestoreRequest: (SnapshotMeta) -> Unit,
    onSnapshotNow: () -> Unit,
) {
    val context = LocalContext.current

    DetailSection(
        title = stringResource(R.string.snapshots_title),
        modifier = Modifier.fillMaxWidth(),
    ) {
        OutlinedButton(
            onClick = onSnapshotNow,
            enabled = !restoring,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(
                stringResource(R.string.snapshot_take_now),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (restoring) {
            Text(
                stringResource(R.string.snapshot_restoring),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (snapshots.isEmpty()) {
            Text(
                stringResource(R.string.snapshots_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column {
            snapshots.forEach { snapshot ->
                val day =
                    DateString.dateTime(
                        Instant.fromEpochMilliseconds(snapshot.dayEpochMs),
                        is24Hour(context),
                    )
                val typeLabel =
                    dataTypeLabelRes(snapshot.dataType)?.let { stringResource(it) }
                        ?: snapshot.dataType
                val restoreDesc = stringResource(R.string.snapshot_restore_description, day, typeLabel)
                ListItem(
                    headlineContent = {
                        Text(
                            day,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    supportingContent = {
                        Text(
                            pluralStringResource(
                                R.plurals.snapshot_row,
                                snapshot.recordCount,
                                typeLabel,
                                snapshot.recordCount,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    trailingContent = {
                        OutlinedButton(
                            onClick = { onRestoreRequest(snapshot) },
                            enabled = !restoring,
                            modifier =
                                Modifier
                                    .heightIn(min = 48.dp)
                                    .semantics { onClick(label = restoreDesc, action = null) },
                        ) {
                            Text(
                                stringResource(R.string.snapshot_restore),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                )
            }
        }
    }
}
