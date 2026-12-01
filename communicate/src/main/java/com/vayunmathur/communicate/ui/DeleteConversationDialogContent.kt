package com.vayunmathur.communicate.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.communicate.R
import com.vayunmathur.library.ui.ConfirmDialog

/** The delete-conversation confirmation, stateless for previews/tests. */
@Composable
fun DeleteConversationDialogContent(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        title = stringResource(R.string.delete_conversation_title),
        message = stringResource(R.string.delete_conversation_message),
        confirmLabel = stringResource(com.vayunmathur.library.ui.R.string.delete),
        dismissLabel = stringResource(com.vayunmathur.library.ui.R.string.cancel),
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
