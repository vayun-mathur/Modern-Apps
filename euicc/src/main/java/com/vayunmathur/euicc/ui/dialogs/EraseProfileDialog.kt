package com.vayunmathur.euicc.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.euicc.R
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.R as UiR

/**
 * Stateless erase-profile confirmation, hosted as the
 * `Route.EraseProfileDialog` destination (`DialogPage()`).
 */
@Composable
fun EraseProfileDialogContent(
    profileLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ConfirmDialog(
        title = stringResource(R.string.erase_sim_dialog_title, profileLabel),
        message = stringResource(R.string.erase_sim_dialog_text, profileLabel),
        confirmLabel = stringResource(R.string.erase_sim_confirm_button),
        dismissLabel = stringResource(UiR.string.cancel),
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
