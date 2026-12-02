package com.vayunmathur.euicc.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.euicc.R
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.R as UiR

/**
 * Stateless enable-profile confirmation, hosted as the
 * `Route.EnableProfileDialog` destination (`DialogPage()`). The profile
 * label and the currently-enabled profile's label travel in as plain
 * values so screenshot captures and tests render it directly.
 */
@Composable
fun EnableProfileDialogContent(
    profileLabel: String,
    currentLabel: String?,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ConfirmDialog(
        title = stringResource(R.string.enable_carrier_dialog_title),
        message = currentLabel?.let {
            stringResource(R.string.enable_carrier_dialog_text, profileLabel, it)
        } ?: stringResource(R.string.enable_carrier_dialog_text_no_current, profileLabel),
        confirmLabel = stringResource(R.string.enable_profile_title),
        dismissLabel = stringResource(UiR.string.cancel),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
