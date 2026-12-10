package com.vayunmathur.recorder.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.ButtonDefaults
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.DetailSection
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
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberIs24Hour
import com.vayunmathur.recorder.R
import com.vayunmathur.recorder.domain.cleanEditedTranscript
import com.vayunmathur.recorder.domain.formatDuration
import com.vayunmathur.recorder.domain.formatFileSize
import com.vayunmathur.recorder.platform.RecordingDetailActions
import com.vayunmathur.recorder.platform.RecordingDetailUiState
import kotlin.time.Instant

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
    if (recording == null) {
        AppScaffold(
            title = stringResource(R.string.app_name),
            onNavigateBack = actions::back,
        ) { pad ->
            if (state.hasLoaded) {
                EmptyState(
                    title = stringResource(R.string.recording_not_found),
                    modifier = Modifier.padding(pad),
                )
            }
        }
        return
    }
    val is24Hour = rememberIs24Hour()
    val totalDurationMs = state.durationMs.takeIf { it > 0 } ?: recording.durationMs
    DetailScaffold(
        title = recording.title,
        onNavigateBack = actions::back,
        actions = {
            IconButton(onClick = actions::share) { IconShare() }
        },
    ) {
        val timestamp = DateString.dateTime(Instant.fromEpochMilliseconds(recording.createdAt), is24Hour)
        Text(
            "$timestamp · ${formatFileSize(recording.sizeBytes)}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
        ) {
            FilledIconButton(
                onClick = actions::togglePlayback,
                enabled = !state.isTranscribing,
            ) {
                if (state.isPlaying) IconPause() else IconPlay()
            }
        }
        Slider(
            value =
                if (totalDurationMs > 0) {
                    (state.positionMs.toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                },
            onValueChange = { fraction ->
                if (state.durationMs > 0) actions.seekTo((fraction * state.durationMs).toLong())
            },
            enabled = !state.isTranscribing && state.durationMs > 0,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                formatDuration(state.positionMs),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                formatDuration(totalDurationMs),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            OutlinedButton(
                onClick = actions::rename,
                enabled = !state.isTranscribing,
                modifier = Modifier.weight(1f),
            ) {
                IconEdit()
                Spacer(Modifier.width(Spacing.sm))
                Text(
                    stringResource(R.string.rename),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            OutlinedButton(
                onClick = actions::delete,
                enabled = !state.isTranscribing,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.weight(1f),
            ) {
                IconDelete()
                Spacer(Modifier.width(Spacing.sm))
                Text(
                    stringResource(R.string.delete),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // The editable transcript: local field state seeded from the stored
        // row, saved explicitly so a half-typed correction is never persisted.
        var editedTranscript by remember(recording.id, recording.transcript) {
            mutableStateOf(recording.transcript)
        }
        val cleanedEdit = cleanEditedTranscript(editedTranscript)
        val hasTranscriptChanges = !state.isTranscribing && cleanedEdit != recording.transcript
        DetailSection(stringResource(R.string.transcript)) {
            if (state.isTranscribing) {
                Text(
                    stringResource(R.string.transcript_playback_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedTextField(
                value = if (state.isTranscribing) state.liveTranscript else editedTranscript,
                onValueChange = { editedTranscript = it },
                modifier = Modifier.fillMaxWidth(),
                enabled = !state.isTranscribing,
                placeholder = { Text(stringResource(R.string.transcript_empty_hint)) },
                minLines = 3,
                maxLines = 8,
            )
            Button(
                onClick = actions::transcribe,
                enabled = !state.isTranscribing,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    stringResource(
                        when {
                            state.isTranscribing -> R.string.transcribing
                            recording.transcript.isBlank() -> R.string.transcribe
                            else -> R.string.retranscribe
                        },
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (hasTranscriptChanges) {
                OutlinedButton(
                    onClick = {
                        editedTranscript = cleanedEdit
                        actions.saveTranscript(cleanedEdit)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        stringResource(R.string.save),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.height(Spacing.lg))
    }
}
