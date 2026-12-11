package com.vayunmathur.recorder.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import com.vayunmathur.recorder.domain.formatPlaybackProgress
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
    val context = LocalContext.current
    val is24Hour = rememberIs24Hour()
    val totalDurationMs = state.durationMs.takeIf { it > 0 } ?: recording.durationMs
    val formattedPosition = formatDuration(state.positionMs)
    val formattedTotal = formatDuration(totalDurationMs)
    val shareDescription = stringResource(R.string.share_recording)
    val playPauseDescription =
        stringResource(if (state.isPlaying) R.string.pause_recording else R.string.play_recording)
    val playPauseState =
        stringResource(if (state.isPlaying) R.string.playback_state_playing else R.string.playback_state_paused)
    val playbackPositionDescription = stringResource(R.string.playback_position)
    val elapsedDescription = stringResource(R.string.elapsed_time_description, formattedPosition)
    val totalDescription = stringResource(R.string.total_duration_description, formattedTotal)
    val controlsEnabled = !state.isTranscribing && !state.isRecording

    DetailScaffold(
        title = recording.title,
        onNavigateBack = actions::back,
        actions = {
            IconButton(
                onClick = actions::share,
                modifier = Modifier.semantics { contentDescription = shareDescription },
            ) {
                Box(Modifier.clearAndSetSemantics {}) {
                    IconShare()
                }
            }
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
                enabled = controlsEnabled && state.durationMs > 0,
                modifier =
                    Modifier
                        .size(56.dp)
                        .semantics {
                            contentDescription = playPauseDescription
                            stateDescription = playPauseState
                        },
            ) {
                Box(Modifier.clearAndSetSemantics {}) {
                    if (state.isPlaying) IconPause() else IconPlay()
                }
            }
        }
        Slider(
            value = formatPlaybackProgress(state.positionMs, totalDurationMs),
            onValueChange = { fraction ->
                if (state.durationMs > 0) actions.seekTo((fraction * state.durationMs).toLong())
            },
            enabled = controlsEnabled && state.durationMs > 0,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = playbackPositionDescription },
            valueFormatter = { fraction ->
                val targetMs = (fraction * totalDurationMs).toLong()
                context.getString(R.string.playback_position_state, formatDuration(targetMs), formattedTotal)
            },
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                formattedPosition,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { contentDescription = elapsedDescription },
            )
            Text(
                formattedTotal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { contentDescription = totalDescription },
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            OutlinedButton(
                onClick = actions::rename,
                enabled = controlsEnabled,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
                Box(Modifier.clearAndSetSemantics {}) {
                    IconEdit()
                }
                Spacer(Modifier.width(Spacing.sm))
                Text(
                    stringResource(R.string.rename),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            OutlinedButton(
                onClick = actions::delete,
                enabled = controlsEnabled,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
                Box(Modifier.clearAndSetSemantics {}) {
                    IconDelete()
                }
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
        var editedTranscript by rememberSaveable(recording.id, recording.transcript) {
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
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            OutlinedTextField(
                value = if (state.isTranscribing) state.liveTranscript else editedTranscript,
                onValueChange = { editedTranscript = it },
                modifier = Modifier.fillMaxWidth(),
                enabled = !state.isTranscribing,
                label = { Text(stringResource(R.string.transcript)) },
                placeholder = { Text(stringResource(R.string.transcript_empty_hint)) },
                minLines = 3,
                maxLines = 8,
            )
            Button(
                onClick = actions::transcribe,
                enabled = controlsEnabled,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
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
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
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
