package com.vayunmathur.recorder.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.FullyDrawnWhen
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.recorder.R
import com.vayunmathur.recorder.Route
import com.vayunmathur.recorder.platform.RecorderViewModel
import com.vayunmathur.recorder.platform.RecordingsListActions
import com.vayunmathur.recorder.platform.RecordingsListUiState

/**
 * Binds the recordings list and in-app search to the stateless [RecordingsListScreen].
 * Starting a recording delegates to [onStartRecording], which requests microphone permission
 * and navigates onto [Route.Recording] once capture begins.
 */
@Composable
fun RecordingsListPage(
    backStack: NavBackStack<Route>,
    viewModel: RecorderViewModel,
    onStartRecording: () -> Unit,
) {
    val recordings by viewModel.recordings.collectAsStateWithLifecycle()
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()

    FullyDrawnWhen(ready = hasLoaded)

    // In-app search only: matches title and transcript, both Recorder-private.
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    BackHandler(enabled = searchQuery.isNotEmpty()) {
        viewModel.setSearchQuery("")
    }
    val filtered =
        remember(recordings, searchQuery) {
            val query = searchQuery.trim().lowercase()
            if (query.isEmpty()) {
                recordings
            } else {
                recordings.filter {
                    it.title.lowercase().contains(query) || it.transcript.lowercase().contains(query)
                }
            }
        }

    val activeRecordingId =
        backStack.backStack
            .lastOrNull { it is Route.RecordingDetail }
            ?.let { (it as Route.RecordingDetail).id }

    RecordingsListScreen(
        state =
            RecordingsListUiState(
                recordings = filtered,
                hasLoaded = hasLoaded,
                activeRecordingId = activeRecordingId,
            ),
        actions =
            object : RecordingsListActions {
                override fun openRecording(id: Long) {
                    backStack.pushOrReplace(Route.RecordingDetail(id))
                }

                override fun startRecording() = onStartRecording()
            },
        search =
            ScaffoldSearch(
                query = searchQuery,
                onQueryChange = viewModel::setSearchQuery,
                placeholder = stringResource(R.string.search),
            ),
    )
}
