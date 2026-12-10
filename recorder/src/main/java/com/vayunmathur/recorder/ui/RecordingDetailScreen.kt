package com.vayunmathur.recorder.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.FilledIconButton
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconEdit
import com.vayunmathur.library.ui.IconPause
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.IconShare
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Text
import com.vayunmathur.recorder.R
import com.vayunmathur.recorder.domain.formatDuration
import com.vayunmathur.recorder.domain.formatFileSize
import com.vayunmathur.recorder.platform.RecordingDetailActions
import com.vayunmathur.recorder.platform.RecordingDetailUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Playback detail for one recording: play/pause, seek, and the rename /
 * delete / share actions (dialogs themselves are separate routes).
 * Stateless so previews render it directly.
 */
@Composable
fun RecordingDetailScreen(
    state: RecordingDetailUiState,
    actions: RecordingDetailActions,
) {
    val recording = state.recording
    DetailScaffold(
        title = recording?.title ?: stringResource(R.string.app_name),
        onNavigateBack = actions::back,
        actions = {
            if (recording != null) {
                IconButton(onClick = actions::share) { IconShare() }
            }
        },
    ) {
        if (recording == null) {
            if (state.hasLoaded) {
                EmptyState(title = stringResource(R.string.recording_not_found))
            }
            return@DetailScaffold
        }
        Text(
            "${dateLabel(recording.createdAt)} · ${formatFileSize(recording.sizeBytes)}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
        ) {
            FilledIconButton(onClick = actions::togglePlayback) {
                if (state.isPlaying) IconPause() else IconPlay()
            }
        }
        Slider(
            value =
                if (state.durationMs > 0) {
                    (state.positionMs.toFloat() / state.durationMs.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                },
            onValueChange = { fraction ->
                if (state.durationMs > 0) actions.seekTo((fraction * state.durationMs).toLong())
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatDuration(state.positionMs))
            Text(formatDuration(state.durationMs.takeIf { it > 0 } ?: recording.durationMs))
        }
        Button(onClick = actions::rename, modifier = Modifier.fillMaxWidth()) {
            IconEdit()
            Text(stringResource(R.string.rename))
        }
        OutlinedButton(onClick = actions::delete, modifier = Modifier.fillMaxWidth()) {
            IconDelete()
            Text(stringResource(R.string.delete))
        }
        Text(stringResource(R.string.transcript), style = MaterialTheme.typography.titleMedium)
        // The editable transcript: local field state seeded from the stored
        // row, saved explicitly so a half-typed correction is never persisted.
        var editedTranscript by remember(recording.id, recording.transcript) {
            mutableStateOf(recording.transcript)
        }
        if (state.isTranscribing) {
            Text(stringResource(R.string.transcribing), style = MaterialTheme.typography.bodyMedium)
            Text(
                stringResource(R.string.transcript_playback_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else if (recording.transcript.isBlank()) {
            Text(
                stringResource(R.string.transcript_empty_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        OutlinedTextField(
            value = if (state.isTranscribing) state.liveTranscript else editedTranscript,
            onValueChange = { editedTranscript = it },
            modifier = Modifier.fillMaxWidth(),
            enabled = !state.isTranscribing,
            label = { Text(stringResource(R.string.transcript)) },
            minLines = 3,
        )
        Button(
            onClick = actions::transcribe,
            enabled = !state.isTranscribing,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                stringResource(
                    if (recording.transcript.isBlank()) R.string.transcribe else R.string.retranscribe,
                ),
            )
        }
        if (!state.isTranscribing && editedTranscript != recording.transcript) {
            OutlinedButton(
                onClick = { actions.saveTranscript(editedTranscript) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.save)) }
        }
    }
}

private fun dateLabel(epochMillis: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(epochMillis))
