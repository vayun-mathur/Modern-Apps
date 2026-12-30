package com.vayunmathur.recorder

import android.Manifest
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.rememberPermissionRequest
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.FullscreenPage
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.recorder.platform.RecorderMessage
import com.vayunmathur.recorder.platform.RecorderViewModel
import com.vayunmathur.recorder.ui.ActiveRecordingPage
import com.vayunmathur.recorder.ui.RecorderLoadingScreen
import com.vayunmathur.recorder.ui.RecordingDetailPage
import com.vayunmathur.recorder.ui.RecordingDetailPlaceholder
import com.vayunmathur.recorder.ui.RecordingsListPage
import com.vayunmathur.recorder.ui.dialogs.DeleteRecordingDialog
import com.vayunmathur.recorder.ui.dialogs.RenameRecordingDialog

/** Root navigation: startup loading, recordings list, dedicated active recording, detail, and dialogs. */
@Composable
fun Navigation(viewModel: RecorderViewModel) {
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val isRecording by viewModel.isRecording.collectAsStateWithLifecycle()
    val savedMsg = stringResource(R.string.recording_saved)
    val failedMsg = stringResource(R.string.recording_failed)
    val interruptedMsg = stringResource(R.string.recording_interrupted)
    val permissionMsg = stringResource(R.string.microphone_permission_needed)
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            val text =
                when (message) {
                    RecorderMessage.Saved -> savedMsg
                    RecorderMessage.RecordFailed -> failedMsg
                    RecorderMessage.RecordingInterrupted -> interruptedMsg
                }
            AppMessages.show(text)
        }
    }
    val requestMic =
        rememberPermissionRequest(Manifest.permission.RECORD_AUDIO) { granted ->
            if (granted) viewModel.startRecording() else AppMessages.show(permissionMsg)
        }
    val startRecording: () -> Unit = { if (!isRecording) requestMic() }
    val backStack = rememberLoadingNavBackStack<Route>(Route.Loading, hasLoaded, { Route.RecordingsList })
    LaunchedEffect(isRecording) {
        if (isRecording && backStack.backStack.lastOrNull() != Route.Recording) {
            backStack.pushOrReplace(Route.Recording)
        } else if (!isRecording && backStack.backStack.lastOrNull() == Route.Recording) {
            if (!backStack.popTo(Route.RecordingsList)) backStack.pop()
        }
    }
    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) {
            RecorderLoadingScreen(startRecording, searchQuery, viewModel::setSearchQuery)
        }
        entry<Route.RecordingsList>(metadata = ListPage { RecordingDetailPlaceholder(startRecording) }) {
            RecordingsListPage(backStack, viewModel, startRecording)
        }
        entry<Route.Recording>(metadata = FullscreenPage()) { ActiveRecordingPage(backStack, viewModel) }
        entry<Route.RecordingDetail>(metadata = ListDetailPage()) { RecordingDetailPage(backStack, viewModel, it.id) }
        entry<Route.RenameRecordingDialog>(metadata = DialogPage()) {
            RenameRecordingDialog(it.currentTitle, { title -> viewModel.rename(it.id, title) }, { backStack.pop() })
        }
        entry<Route.DeleteRecordingDialog>(metadata = DialogPage()) {
            DeleteRecordingDialog(
                title = it.title,
                onConfirm = {
                    viewModel.delete(it.id)
                    // ConfirmDialog already dismissed this dialog; pop detail too when it shows this row.
                    if ((backStack.backStack.lastOrNull() as? Route.RecordingDetail)?.id == it.id) backStack.pop()
                },
                onDismiss = { backStack.pop() },
            )
        }
    }
}
