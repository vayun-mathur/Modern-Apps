package com.vayunmathur.recorder.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconMic
import com.vayunmathur.library.ui.IconStop
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.recorder.R
import com.vayunmathur.recorder.domain.formatDuration
import com.vayunmathur.recorder.platform.RecordingsListActions
import com.vayunmathur.recorder.platform.RecordingsListUiState
import com.vayunmathur.recorder.ui.components.RecordingRow

/**
 * The recordings list with the record control: stateless, so previews
 * render it directly. While a take runs, the elapsed time shows above
 * the list and the FAB becomes the stop button.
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
            FloatingActionButton(onClick = actions::toggleRecording) {
                if (state.isRecording) IconStop() else IconMic()
            }
        },
    ) {
        if (state.isRecording) {
            item {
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
                        )
                        Text(
                            formatDuration(state.elapsedMs),
                            style = MaterialTheme.typography.displaySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        if (state.hasLoaded && state.recordings.isEmpty() && !state.isRecording) {
            item {
                if (search.query.isNotBlank()) {
                    EmptyState(
                        title = stringResource(R.string.no_matching_recordings),
                        modifier = Modifier.fillParentMaxSize(),
                    )
                } else {
                    EmptyState(
                        title = stringResource(R.string.no_recordings),
                        message = stringResource(R.string.no_recordings_hint),
                        icon = { IconMic() },
                        modifier = Modifier.fillParentMaxSize(),
                    )
                }
            }
        }
        items(state.recordings, key = { it.id }) { recording ->
            RecordingRow(recording = recording, onClick = { actions.openRecording(recording.id) })
        }
    }
}
