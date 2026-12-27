package com.vayunmathur.podcasts.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconMic
import com.vayunmathur.podcasts.R

/** Wide-screen detail pane placeholder shown before a show, episode, or audiobook is selected. */
@Composable
fun PodcastsDetailPlaceholder() {
    EmptyState(
        title = stringResource(R.string.app_name),
        message = stringResource(R.string.detail_placeholder),
        icon = { IconMic() },
    )
}
