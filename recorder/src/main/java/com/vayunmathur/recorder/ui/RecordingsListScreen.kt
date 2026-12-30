package com.vayunmathur.recorder.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.FabPosition
import com.vayunmathur.library.ui.IconMic
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.recorder.R
import com.vayunmathur.recorder.platform.RecordingsListActions
import com.vayunmathur.recorder.platform.RecordingsListUiState
import com.vayunmathur.recorder.ui.components.RecordButton
import com.vayunmathur.recorder.ui.components.RecordingRow

/**
 * The recordings list with search and the centered round red record button: stateless,
 * so previews render it directly. Active capture opens on its own full-screen
 * [ActiveRecordingScreen] rather than an inline banner on this list.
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
                isRecording = false,
                onClick = actions::startRecording,
            )
        },
        floatingActionButtonPosition = FabPosition.Center,
    ) {
        if (state.hasLoaded && state.recordings.isEmpty()) {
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
