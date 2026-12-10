package com.vayunmathur.recorder.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.vayunmathur.library.ui.IconPlayCircle
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.Text
import com.vayunmathur.recorder.data.Recording
import com.vayunmathur.recorder.domain.formatDuration
import com.vayunmathur.recorder.domain.formatFileSize
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One recording in the list: title, date, duration, and size. */
@Composable
fun RecordingRow(
    recording: Recording,
    onClick: () -> Unit,
) {
    ListItem(
        headlineContent = { Text(recording.title) },
        modifier = Modifier.clickable(onClick = onClick),
        supportingContent = {
            Text(
                "${dateLabel(recording.createdAt)} · ${formatDuration(recording.durationMs)} · " +
                    formatFileSize(recording.sizeBytes),
            )
        },
        leadingContent = { IconPlayCircle() },
    )
}

private fun dateLabel(epochMillis: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(epochMillis))
