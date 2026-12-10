package com.vayunmathur.recorder.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.IconPlayCircle
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberIs24Hour
import com.vayunmathur.recorder.data.Recording
import com.vayunmathur.recorder.domain.formatDuration
import com.vayunmathur.recorder.domain.formatFileSize
import kotlin.time.Instant

/** One recording in the list: title, date, duration, and size. */
@Composable
fun RecordingRow(
    recording: Recording,
    onClick: () -> Unit,
) {
    val is24Hour = rememberIs24Hour()
    ListItem(
        headlineContent = {
            Text(
                recording.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        modifier = Modifier.clickable(onClick = onClick),
        supportingContent = {
            val timestamp = DateString.dateTime(Instant.fromEpochMilliseconds(recording.createdAt), is24Hour)
            Text(
                "$timestamp · ${formatDuration(recording.durationMs)} · ${formatFileSize(recording.sizeBytes)}",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingContent = { IconPlayCircle() },
    )
}
