package com.vayunmathur.podcasts.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.TextInputDialog
import com.vayunmathur.podcasts.R
import com.vayunmathur.podcasts.domain.PlaybackDomain

/** Dialog for subscribing to an explicit private RSS/Atom feed URL. */
@Composable
fun SubscribeRssDialog(
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    TextInputDialog(
        title = stringResource(R.string.dialog_subscribe_rss_title),
        confirmLabel = stringResource(R.string.dialog_subscribe_rss_confirm),
        dismissLabel = stringResource(R.string.cancel),
        label = stringResource(R.string.dialog_subscribe_rss_label),
        placeholder = stringResource(R.string.dialog_subscribe_rss_placeholder),
        confirmEnabled = { PlaybackDomain.isHttpUrl(it) },
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
