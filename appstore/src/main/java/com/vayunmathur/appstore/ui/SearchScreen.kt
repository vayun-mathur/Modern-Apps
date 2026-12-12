package com.vayunmathur.appstore.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.appstore.R
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.platform.SearchActions
import com.vayunmathur.appstore.platform.SearchUiState
import com.vayunmathur.appstore.platform.SourceFilter
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ErrorState
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.isMediumWidth
import com.vayunmathur.library.ui.R as UiR

private val SEARCH_GRID_MIN_CELL = 280.dp

/**
 * Search across every source at once.
 *
 * Results arrive in two waves: the on-disk F-Droid and Modern Apps catalogues answer
 * instantly, and Play's reply merges in a moment later. That is why the progress line
 * sits above a list that already has content in it rather than replacing it — the first
 * wave is a real answer, not a placeholder.
 */
@Composable
fun SearchScreen(
    state: SearchUiState,
    actions: SearchActions,
    onAppClick: (UnifiedApp) -> Unit = {},
    autoFocus: Boolean = false,
) {
    val focusRequester = remember { FocusRequester() }
    val useGrid = isMediumWidth()
    LaunchedEffect(autoFocus) {
        if (autoFocus) runCatching { focusRequester.requestFocus() }
    }

    AppScaffold(
        title = "",
        isRefreshing = state.isSearching,
        search = ScaffoldSearch(
            query = state.query,
            onQueryChange = actions::setSearch,
            placeholder = stringResource(UiR.string.search),
            modifier = Modifier.focusRequester(focusRequester),
        ),
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            LazyRow(
                Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // The Watch Faces chip exists only while a watch is connected.
                items(
                    SourceFilter.entries.filter { it != SourceFilter.WATCH_FACES || state.watchConnected },
                    key = { it.name },
                ) { filter ->
                    FilterChip(
                        selected = state.filter == filter,
                        onClick = { actions.setSearchFilter(filter) },
                        label = { Text(stringResource(filter.labelRes())) },
                    )
                }
            }

            // Play's half refused (429, issue #797): say so above the results rather than
            // silently showing a list that is missing half its sources. The state line
            // is already display-ready: every producer builds it as
            // play_unavailable + friendlyErrorMessage(raw), so rendering it verbatim
            // (as TvStoreSearch does) can never surface raw exception text.
            val playError = state.playError.takeIf { it.isNotBlank() }
            if (playError != null && state.results.isEmpty()) {
                DesktopMaxWidthContainer {
                    ErrorState(
                        title = stringResource(R.string.search_failed_title),
                        message = playError,
                        retryLabel = stringResource(UiR.string.retry),
                        onRetry = { actions.setSearch(state.query) },
                    )
                }
            } else if (playError != null) {
                // Partial failure: local results are on screen, so keep the
                // notice as a banner above them.
                Text(
                    playError,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }

            SearchResultsBody(
                state = state,
                useGrid = useGrid,
                onAppClick = onAppClick,
            )
        }
    }
}

@Composable
private fun SearchResultsBody(
    state: SearchUiState,
    useGrid: Boolean,
    onAppClick: (UnifiedApp) -> Unit,
) {
    when {
        state.query.isBlank() -> DesktopMaxWidthContainer {
            EmptyState(
                title = stringResource(R.string.search_prompt_title),
                message = stringResource(R.string.search_prompt_message),
                icon = { IconSearch() },
            )
        }

        state.results.isEmpty() && state.isSearching -> Loading()

        state.results.isEmpty() && state.hasSearched -> DesktopMaxWidthContainer {
            EmptyState(
                title = stringResource(R.string.search_no_results_title, state.query.trim()),
                message = stringResource(R.string.search_no_results_message),
                icon = { IconSearch() },
            )
        }

        state.results.isEmpty() -> Loading()

        useGrid -> LazyVerticalGrid(
            columns = adaptiveGridCells(SEARCH_GRID_MIN_CELL),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
        ) {
            items(
                state.results,
                key = { it.packageName + it.source.name },
            ) { app ->
                AppRow(
                    app = app,
                    isInstalled = app.packageName in state.installedPackages,
                    stage = state.stages[app.packageName],
                    installedIcon = state.installedIcons[app.packageName],
                    onClick = { onAppClick(app) },
                    sharedKey = "appstore-app-${app.packageName}",
                )
            }
        }

        else -> LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
        ) {
            items(
                state.results,
                key = { it.packageName + it.source.name },
            ) { app ->
                AppRow(
                    app = app,
                    isInstalled = app.packageName in state.installedPackages,
                    stage = state.stages[app.packageName],
                    installedIcon = state.installedIcons[app.packageName],
                    onClick = { onAppClick(app) },
                    // Unambiguous despite the source in the item key: results are
                    // deduplicated by package before they get here.
                    sharedKey = "appstore-app-${app.packageName}",
                )
            }
        }
    }
}
