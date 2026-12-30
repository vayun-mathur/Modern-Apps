package com.vayunmathur.recorder.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.recorder.Route
import com.vayunmathur.recorder.platform.ActiveRecordingActions
import com.vayunmathur.recorder.platform.ActiveRecordingUiState
import com.vayunmathur.recorder.platform.RecorderViewModel

/**
 * Binds live recording state (elapsed time and scrolling microphone waveform) to the stateless
 * [ActiveRecordingScreen]. Both the centered Stop button and system/top-bar Back stop and save
 * the active take cleanly before popping back to [Route.RecordingsList].
 */
@Composable
fun ActiveRecordingPage(
    backStack: NavBackStack<Route>,
    viewModel: RecorderViewModel,
) {
    val isRecording by viewModel.isRecording.collectAsStateWithLifecycle()
    val elapsedMs by viewModel.elapsedMs.collectAsStateWithLifecycle()
    val waveformLevels by viewModel.waveformLevels.collectAsStateWithLifecycle()

    val stopAndExit: () -> Unit = {
        if (isRecording) {
            viewModel.stopRecording()
        } else if (!backStack.popTo(Route.RecordingsList)) {
            backStack.pop()
        }
    }

    BackHandler(enabled = true, onBack = stopAndExit)

    ActiveRecordingScreen(
        state =
            ActiveRecordingUiState(
                elapsedMs = elapsedMs,
                waveformLevels = waveformLevels,
                isRecording = isRecording,
            ),
        actions =
            object : ActiveRecordingActions {
                override fun stop() = stopAndExit()

                override fun back() = stopAndExit()
            },
    )
}
