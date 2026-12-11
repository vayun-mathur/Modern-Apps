package com.vayunmathur.files.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.files.R
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconMenu
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TopAppBar

/**
 * Startup loading screen for `Route.Loading`: keeps the Home top app bar and
 * drawer button while initial storage, bookmarks, and recent-file data loads,
 * showing the scaffold's refresh indicator over an empty content area.
 */
@Composable
fun FilesLoadingScreen(onOpenDrawer: () -> Unit = {}) {
    LazyListScaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    if (!LocalPermanentDrawerVisible.current) {
                        IconButton(onClick = onOpenDrawer) { IconMenu() }
                    }
                },
                title = { Text(stringResource(R.string.app_name)) },
            )
        },
        isRefreshing = true,
        refreshEnabled = false,
    ) {}
}
