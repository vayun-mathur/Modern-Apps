package com.vayunmathur.euicc.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.euicc.R
import com.vayunmathur.library.ui.ConfirmDialog

/**
 * Stateless disable-profile confirmation, hosted as the
 * `Route.DisableProfileDialog` destination (`DialogPage()`).
 */
@Composable
fun DisableProfileDialogContent(
    profileLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ConfirmDialog(
        title = stringResource(R.string.disable_carrier_dialog_title),
        message = stringResource(R.string.disable_carrier_dialog_text, profileLabel),
        confirmLabel = stringResource(R.string.disable_profile_title),
        dismissLabel = stringResource(R.string.cancel),
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
