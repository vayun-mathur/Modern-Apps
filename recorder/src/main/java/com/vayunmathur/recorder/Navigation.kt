package com.vayunmathur.recorder

import android.Manifest
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.ui.rememberPermissionRequest
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.recorder.platform.RecorderViewModel
import com.vayunmathur.recorder.ui.RecorderLoadingScreen
import com.vayunmathur.recorder.ui.RecordingDetailPage
import com.vayunmathur.recorder.ui.RecordingDetailPlaceholder
import com.vayunmathur.recorder.ui.RecordingsListPage
import com.vayunmathur.recorder.ui.dialogs.DeleteRecordingDialog
import com.vayunmathur.recorder.ui.dialogs.RenameRecordingDialog

/** Root navigation: startup loading, recordings list, playback detail, and rename/delete dialogs. */
@Composable
fun Navigation(viewModel: RecorderViewModel) {
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val isRecording by viewModel.isRecording.collectAsStateWithLifecycle()
    val elapsedMs by viewModel.elapsedMs.collectAsStateWithLifecycle()
    val messenger = rememberMessenger()
    val permissionMessage = stringResource(R.string.microphone_permission_needed)
    val requestMic =
        rememberPermissionRequest(Manifest.permission.RECORD_AUDIO) { granted ->
            if (granted) viewModel.startRecording() else messenger.show(permissionMessage)
        }
    val toggleRecording: () -> Unit = { if (isRecording) viewModel.stopRecording() else requestMic() }
    val backStack = rememberLoadingNavBackStack<Route>(Route.Loading, hasLoaded, { Route.RecordingsList })
    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) {
            RecorderLoadingScreen(toggleRecording, searchQuery, viewModel::setSearchQuery, isRecording)
        }
        entry<Route.RecordingsList>(
            metadata = ListPage { RecordingDetailPlaceholder(isRecording, elapsedMs, toggleRecording) },
        ) { RecordingsListPage(backStack, viewModel) }
        entry<Route.RecordingDetail>(metadata = ListDetailPage()) { RecordingDetailPage(backStack, viewModel, it.id) }
        entry<Route.RenameRecordingDialog>(metadata = DialogPage()) {
            RenameRecordingDialog(
                currentTitle = it.currentTitle,
                onConfirm = { title -> viewModel.rename(it.id, title) },
                onDismiss = { backStack.pop() },
            )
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
