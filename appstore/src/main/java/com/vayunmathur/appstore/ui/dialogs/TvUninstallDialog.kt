package com.vayunmathur.appstore.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.appstore.R
import com.vayunmathur.library.tv.TvButton
import com.vayunmathur.library.tv.TvDialog
import com.vayunmathur.library.ui.R as UiR

/** TV uninstall confirmation for `TvStoreRoute.UninstallDialog`, stateless for tests. */
@Composable
fun TvUninstallDialog(
    appName: String,
    packageName: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    TvDialog(
        title = stringResource(R.string.uninstall_3, appName),
        body = stringResource(
            R.string.this_will_uninstall_you_can_reinstall_la, packageName
        ),
        onDismissRequest = onDismiss,
    ) {
        TvButton(
            text = stringResource(UiR.string.cancel),
            onClick = onDismiss,
        )
        TvButton(
            text = stringResource(R.string.uninstall),
            onClick = onConfirm,
            primary = true,
        )
    }
}
