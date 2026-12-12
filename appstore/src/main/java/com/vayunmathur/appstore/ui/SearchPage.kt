package com.vayunmathur.appstore.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.vayunmathur.appstore.R
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.platform.AppStoreViewModel
import com.vayunmathur.appstore.platform.SourceFilter

/** Binds [AppStoreViewModel] to the stateless [SearchScreen]. */
@Composable
fun SearchPage(
    viewModel: AppStoreViewModel,
    onAppClick: (UnifiedApp) -> Unit,
    isActive: Boolean = true,
) {
    val state by viewModel.search.collectAsState()
    // Opening the search tab is a request to type. Only on a fresh one, though — coming
    // back from an app's page should not throw the keyboard over the results. And only when
    // this page is the one the user is actually on: a pager composes its neighbours, so
    // focusing while merely adjacent would drag the pager onto search mid-swipe.
    SearchScreen(
        state = state,
        actions = viewModel,
        onAppClick = onAppClick,
        autoFocus = isActive && state.query.isBlank(),
    )
}

@Composable
internal fun Loading() {
    // Empty placeholder while searching: the scaffold's top refresh
    // indicator (isRefreshing = isSearching) owns the progress affordance.
    Box(Modifier.fillMaxSize())
}

internal fun SourceFilter.labelRes(): Int = when (this) {
    SourceFilter.ALL -> R.string.filter_all
    SourceFilter.MODERN_APPS -> R.string.source_chip_modern_apps
    SourceFilter.PROPRIETARY -> R.string.source_chip_proprietary
    SourceFilter.FDROID -> R.string.source_chip_fdroid
    SourceFilter.IZZY -> R.string.source_chip_izzy
    SourceFilter.PLAYSTORE -> R.string.source_chip_play
    SourceFilter.ACCRESCENT -> R.string.source_chip_accrescent
    SourceFilter.WATCH_FACES -> R.string.source_chip_watch_faces
}
