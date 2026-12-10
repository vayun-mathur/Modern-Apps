package com.vayunmathur.recorder.ui

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.ui.rememberPermissionRequest
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.recorder.R
import com.vayunmathur.recorder.Route
import com.vayunmathur.recorder.platform.RecorderMessage
import com.vayunmathur.recorder.platform.RecorderViewModel
import com.vayunmathur.recorder.platform.RecordingsListActions
import com.vayunmathur.recorder.platform.RecordingsListUiState

/**
 * Binds the recordings list and the live take to the stateless
 * [RecordingsListScreen]: owns the microphone permission request and
 * turns ViewModel messages into messenger posts.
 */
@Composable
fun RecordingsListPage(
    backStack: NavBackStack<Route>,
    viewModel: RecorderViewModel,
) {
    val recordings by viewModel.recordings.collectAsStateWithLifecycle()
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val isRecording by viewModel.isRecording.collectAsStateWithLifecycle()
    val elapsedMs by viewModel.elapsedMs.collectAsStateWithLifecycle()
    val messenger = rememberMessenger()
    val savedMessage = stringResource(R.string.recording_saved)
    val failedMessage = stringResource(R.string.recording_failed)
    val permissionMessage = stringResource(R.string.microphone_permission_needed)

    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            when (message) {
                RecorderMessage.Saved -> messenger.show(savedMessage)
                RecorderMessage.RecordFailed -> messenger.show(failedMessage)
            }
        }
    }

    val requestMic =
        rememberPermissionRequest(Manifest.permission.RECORD_AUDIO) { granted ->
            if (granted) viewModel.startRecording() else messenger.show(permissionMessage)
        }

    // In-app search only: matches title and transcript, both Recorder-private.
    var searchQuery by rememberSaveable { mutableStateOf("") }
    BackHandler(enabled = searchQuery.isNotEmpty()) {
        searchQuery = ""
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

    RecordingsListScreen(
        state =
            RecordingsListUiState(
                recordings = filtered,
                hasLoaded = hasLoaded,
                isRecording = isRecording,
                elapsedMs = elapsedMs,
            ),
        actions =
            object : RecordingsListActions {
                override fun openRecording(id: Long) {
                    backStack.add(Route.RecordingDetail(id))
                }

                override fun toggleRecording() {
                    if (isRecording) viewModel.stopRecording() else requestMic()
                }
            },
        search =
            ScaffoldSearch(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                placeholder = stringResource(R.string.search),
            ),
    )
}
