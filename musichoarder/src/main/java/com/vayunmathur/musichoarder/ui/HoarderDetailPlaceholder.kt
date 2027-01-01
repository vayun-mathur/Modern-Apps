package com.vayunmathur.musichoarder.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconLibraryMusic
import com.vayunmathur.musichoarder.R

/** Placeholder rendered in the right pane of expanded two-pane layouts before selecting a collection. */
@Composable
fun HoarderDetailPlaceholder() {
    EmptyState(
        title = stringResource(R.string.app_name),
        message = stringResource(R.string.detail_placeholder),
        icon = { IconLibraryMusic() },
    )
}
