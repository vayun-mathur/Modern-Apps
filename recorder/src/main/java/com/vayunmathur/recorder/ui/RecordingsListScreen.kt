package com.vayunmathur.recorder.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.FabPosition
import com.vayunmathur.library.ui.IconMic
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.recorder.R
import com.vayunmathur.recorder.domain.formatDuration
import com.vayunmathur.recorder.platform.RecordingsListActions
import com.vayunmathur.recorder.platform.RecordingsListUiState
import com.vayunmathur.recorder.ui.components.RecordButton
import com.vayunmathur.recorder.ui.components.RecordingRow

/**
 * The recordings list with the centered round red record/stop button: stateless,
 * so previews render it directly. While a take runs, the elapsed time shows above
 * the list and the centered button switches to stop.
 */
@Composable
fun RecordingsListScreen(
    state: RecordingsListUiState,
    actions: RecordingsListActions,
    search: ScaffoldSearch,
) {
    LazyListScaffold(
        title = stringResource(R.string.app_name),
        search = search,
        floatingActionButton = {
            RecordButton(
                isRecording = state.isRecording,
                onClick = actions::toggleRecording,
            )
        },
        floatingActionButtonPosition = FabPosition.Center,
    ) {
        if (state.isRecording) {
            item(key = "active-recording") {
                val formattedElapsed = formatDuration(state.elapsedMs)
                val elapsedDescription = stringResource(R.string.elapsed_time_description, formattedElapsed)
                Card(modifier = Modifier.fillMaxWidth().padding(Spacing.lg)) {
                    Column(
                        modifier = Modifier.padding(Spacing.lg),
                        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                    ) {
                        Text(
                            stringResource(R.string.recording),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier =
                                Modifier.semantics {
                                    heading()
                                    liveRegion = LiveRegionMode.Polite
                                },
                        )
                        Text(
                            formattedElapsed,
                            style = MaterialTheme.typography.displaySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { contentDescription = elapsedDescription },
                        )
                    }
                }
            }
        }
        if (state.hasLoaded && state.recordings.isEmpty() && !state.isRecording) {
            item(key = "empty-recordings") {
                if (search.query.isNotBlank()) {
                    EmptyState(
                        title = stringResource(R.string.no_matching_recordings),
                        modifier = Modifier.fillParentMaxSize(),
                    )
                } else {
                    EmptyState(
                        title = stringResource(R.string.no_recordings),
                        message = stringResource(R.string.no_recordings_hint),
                        icon = {
                            Box(Modifier.clearAndSetSemantics {}) {
                                IconMic()
                            }
                        },
                        modifier = Modifier.fillParentMaxSize(),
                    )
                }
            }
        }
        items(state.recordings, key = { it.id }) { recording ->
            RecordingRow(
                recording = recording,
                isActive = recording.id == state.activeRecordingId,
                onClick = { actions.openRecording(recording.id) },
            )
        }
    }
}
