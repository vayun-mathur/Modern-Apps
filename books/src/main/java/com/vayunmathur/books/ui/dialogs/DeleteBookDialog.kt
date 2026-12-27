package com.vayunmathur.books.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.books.R
import com.vayunmathur.library.ui.ConfirmDialog

/** Confirmation dialog for permanently deleting a book and its annotations from local storage. */
@Composable
fun DeleteBookDialog(
    bookTitle: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ConfirmDialog(
        title = stringResource(R.string.delete_book_title),
        message = stringResource(R.string.delete_book_message, bookTitle),
        confirmLabel = stringResource(R.string.delete),
        dismissLabel = stringResource(R.string.cancel),
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
