package com.vayunmathur.recorder

import androidx.compose.runtime.Composable
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.recorder.platform.RecorderViewModel
import com.vayunmathur.recorder.ui.RecordingDetailPage
import com.vayunmathur.recorder.ui.RecordingsListPage
import com.vayunmathur.recorder.ui.dialogs.DeleteRecordingDialog
import com.vayunmathur.recorder.ui.dialogs.RenameRecordingDialog

/** Root navigation: recordings list, playback detail, and the rename/delete dialog routes. */
@Composable
fun Navigation(viewModel: RecorderViewModel) {
    val backStack = rememberNavBackStack<Route>(Route.RecordingsList)
    MainNavigation(backStack) {
        entry<Route.RecordingsList> {
            RecordingsListPage(backStack, viewModel)
        }
        entry<Route.RecordingDetail>(metadata = ListDetailPage()) {
            RecordingDetailPage(backStack, viewModel, it.id)
        }
        entry<Route.RenameRecordingDialog>(metadata = DialogPage()) {
            RenameRecordingDialog(
                currentTitle = it.currentTitle,
                onConfirm = { title ->
                    viewModel.rename(it.id, title)
                    backStack.pop()
                },
                onDismiss = { backStack.pop() },
            )
        }
        entry<Route.DeleteRecordingDialog>(metadata = DialogPage()) {
            DeleteRecordingDialog(
                title = it.title,
                onConfirm = {
                    viewModel.delete(it.id)
                    backStack.pop()
                    // Deleting from the detail leaves that detail pointing at a gone row.
                    if (backStack.last() is Route.RecordingDetail) backStack.pop()
                },
                onDismiss = { backStack.pop() },
            )
        }
    }
}
