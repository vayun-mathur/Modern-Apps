package com.vayunmathur.youpipe.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.youpipe.R
import com.vayunmathur.youpipe.Route
import com.vayunmathur.youpipe.platform.YouPipeViewModel

/**
 * Clear-history confirmation, hosted as the `Route.ClearHistoryDialog`
 * destination (`DialogPage()`). Confirming clears the whole watch history —
 * the lists underneath are flow-driven, so no result needs to travel back.
 */
@Composable
fun ClearHistoryDialog(
    backStack: NavBackStack<Route>,
    youPipeViewModel: YouPipeViewModel,
) {
    ClearHistoryDialogContent(
        onConfirm = { youPipeViewModel.clearHistory() },
        onDismiss = { backStack.pop() },
    )
}

/** The stateless confirmation, rendered directly by screenshot captures and tests. */
@Composable
internal fun ClearHistoryDialogContent(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        title = stringResource(R.string.clear_history),
        message = stringResource(R.string.are_you_sure_you_want_to_clear_all_watch),
        confirmLabel = stringResource(UiR.string.clear),
        dismissLabel = stringResource(UiR.string.cancel),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        destructive = true,
    )
}
