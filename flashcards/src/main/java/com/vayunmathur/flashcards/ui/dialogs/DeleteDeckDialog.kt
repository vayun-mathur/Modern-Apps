package com.vayunmathur.flashcards.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.flashcards.R
import com.vayunmathur.library.ui.ConfirmDialog

/**
 * The delete-deck confirmation for `Route.DeleteDeckDialog`, stateless:
 * the route entry owns deleting the deck and popping the dialog.
 */
@Composable
fun DeleteDeckDialog(deckName: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        title = stringResource(R.string.delete),
        message = stringResource(R.string.delete_deck_message, deckName),
        confirmLabel = stringResource(R.string.delete),
        dismissLabel = stringResource(R.string.cancel),
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
