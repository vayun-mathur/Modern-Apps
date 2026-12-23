package com.vayunmathur.appstore.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.appstore.R
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.platform.LibraryActions
import com.vayunmathur.appstore.platform.LibraryUiState
import com.vayunmathur.appstore.platform.SourceFilter
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.adaptiveGridCells

private val LIBRARY_GRID_MIN_CELL = 320.dp

@Composable
internal fun LibraryGrid(
    state: LibraryUiState,
    totalUpdates: Int,
    actions: LibraryActions,
    onAppClick: (UnifiedApp) -> Unit,
) {
    LazyVerticalGrid(
        columns = adaptiveGridCells(LIBRARY_GRID_MIN_CELL),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = LIBRARY_FAB_CLEARANCE),
    ) {
        if (totalUpdates > 0) {
            item(key = "count", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    pluralStringResource(R.plurals.updates_count, totalUpdates, totalUpdates),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .semantics { heading() },
                )
            }
            items(state.updates, key = { it.packageName }) { app ->
                UpdateRow(
                    app = app,
                    state = state,
                    onAppClick = onAppClick,
                    onInstall = { actions.install(app) },
                )
            }
            if (state.foreignUpdates.isNotEmpty()) {
                item(key = "foreign-header", span = { GridItemSpan(maxLineSpan) }) {
                    SectionHeader(
                        title = stringResource(R.string.updates_foreign_title),
                        subtitle = stringResource(R.string.updates_foreign_subtitle),
                    )
                }
                items(state.foreignUpdates, key = { "foreign-${it.packageName}" }) { app ->
                    UpdateRow(
                        app = app,
                        state = state,
                        onAppClick = onAppClick,
                        onInstall = { actions.install(app) },
                    )
                }
            }
        } else if (!state.isChecking) {
            item(key = "up-to-date-banner", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    stringResource(R.string.all_apps_up_to_date),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .semantics { heading() },
                )
            }
        }
        val showInstalledSection =
            state.upToDateApps.isNotEmpty() ||
                state.filter != SourceFilter.ALL ||
                (state.counts[SourceFilter.ALL] ?: 0) > 0
        if (showInstalledSection) {
            item(key = "installed-header", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    stringResource(R.string.installed),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .semantics { heading() },
                )
            }
            item(key = "installed-filters", span = { GridItemSpan(maxLineSpan) }) {
                LibrarySourceFilterCarousel(
                    state = state,
                    onSelect = { actions.setLibraryFilter(it) },
                )
            }
            items(state.upToDateApps, key = { "installed-${it.packageName}" }) { app ->
                AppRow(
                    app = app,
                    isInstalled = true,
                    stage = state.stages[app.packageName],
                    installedIcon = state.installedIcons[app.packageName],
                    showSummary = false,
                    onClick = { onAppClick(app) },
                    sharedKey = "appstore-app-${app.packageName}",
                )
            }
        }
    }
}


