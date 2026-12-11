package com.vayunmathur.news.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconBookmarkBorder
import com.vayunmathur.library.ui.IconNewspaper
import com.vayunmathur.news.R

/**
 * Two-pane detail placeholder shown on medium/expanded windows beside the
 * Feed or Saved list before the user picks an item.
 */
@Composable
fun NewsDetailPlaceholder(saved: Boolean = false) {
    EmptyState(
        title = stringResource(if (saved) R.string.saved_select_article else R.string.feed_select_story),
        icon = { if (saved) IconBookmarkBorder() else IconNewspaper() },
    )
}
