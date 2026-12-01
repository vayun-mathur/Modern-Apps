package com.vayunmathur.contacts.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.vayunmathur.contacts.R
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.R as UiR

/**
 * The delete-selected-contacts confirmation for
 * `Route.DeleteSelectedContactsDialog`, stateless for previews/tests.
 */
@Composable
fun DeleteSelectedContactsDialog(count: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        title = stringResource(R.string.delete_selected_contacts_title),
        message = pluralStringResource(
            R.plurals.delete_selected_contacts_confirm,
            count,
            count,
        ),
        confirmLabel = stringResource(UiR.string.delete),
        dismissLabel = stringResource(UiR.string.cancel),
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
