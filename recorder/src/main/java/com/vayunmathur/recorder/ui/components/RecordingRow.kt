package com.vayunmathur.recorder.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.IconPlayCircle
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberIs24Hour
import com.vayunmathur.recorder.R
import com.vayunmathur.recorder.data.Recording
import com.vayunmathur.recorder.domain.formatDuration
import com.vayunmathur.recorder.domain.formatFileSize
import kotlin.time.Instant

/** One recording in the list: title, date, duration, size, and two-pane active highlight. */
@Composable
fun RecordingRow(
    recording: Recording,
    onClick: () -> Unit,
    isActive: Boolean = false,
) {
    val is24Hour = rememberIs24Hour()
    val openLabel = stringResource(R.string.open_recording)
    val containerColor =
        if (isActive) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
    ListItem(
        headlineContent = {
            Text(
                recording.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        modifier =
            Modifier
                .heightIn(min = 56.dp)
                .clickable(onClickLabel = openLabel, onClick = onClick)
                .semantics(mergeDescendants = true) { selected = isActive },
        supportingContent = {
            val timestamp = DateString.dateTime(Instant.fromEpochMilliseconds(recording.createdAt), is24Hour)
            Text(
                "$timestamp · ${formatDuration(recording.durationMs)} · ${formatFileSize(recording.sizeBytes)}",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingContent = {
            Box(Modifier.clearAndSetSemantics {}) {
                IconPlayCircle()
            }
        },
        colors = ListItemDefaults.colors(containerColor = containerColor),
    )
}
