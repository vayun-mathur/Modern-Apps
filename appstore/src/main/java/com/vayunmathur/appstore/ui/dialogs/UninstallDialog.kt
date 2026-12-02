package com.vayunmathur.appstore.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.appstore.R
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.R as UiR

/** Uninstall confirmation for `Route.UninstallDialog`, stateless for previews/tests. */
@Composable
fun UninstallDialog(
    appName: String,
    packageName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ConfirmDialog(
        title = stringResource(R.string.uninstall_3, appName),
        message = stringResource(R.string.this_will_uninstall_you_can_reinstall_la, packageName),
        confirmLabel = stringResource(R.string.uninstall),
        dismissLabel = stringResource(UiR.string.cancel),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        destructive = true,
    )
}
