package com.vayunmathur.youpipe.ui.tv

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.tv.TvButton
import com.vayunmathur.library.tv.TvDialog
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.youpipe.R

/**
 * The TV clear-history confirmation, shared by the data-settings and history
 * pages and hosted as the `TvRoute.ClearHistoryDialog` destination
 * (`DialogPage()`), so neither page holds confirm state of its own.
 */
@Composable
fun TvClearHistoryDialog(onDismiss: () -> Unit, onClear: () -> Unit) {
    TvDialog(
        title = stringResource(R.string.clear_history),
        onDismissRequest = onDismiss,
        body = stringResource(R.string.are_you_sure_you_want_to_clear_all_watch),
        buttons = {
            TvButton(
                text = stringResource(UiR.string.clear),
                onClick = onClear,
                primary = true,
            )
            TvButton(
                text = stringResource(UiR.string.cancel),
                onClick = onDismiss,
            )
        },
        content = {},
    )
}
