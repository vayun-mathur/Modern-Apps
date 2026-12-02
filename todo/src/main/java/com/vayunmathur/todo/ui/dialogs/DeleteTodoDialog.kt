package com.vayunmathur.todo.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.todo.R
import com.vayunmathur.library.ui.R as UiR

/** Delete confirmation for `Route.DeleteTodoDialog`, stateless for previews/tests. */
@Composable
fun DeleteTodoDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        title = stringResource(R.string.delete_todo),
        message = stringResource(R.string.delete_todo_confirm),
        confirmLabel = stringResource(R.string.delete),
        dismissLabel = stringResource(UiR.string.cancel),
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
