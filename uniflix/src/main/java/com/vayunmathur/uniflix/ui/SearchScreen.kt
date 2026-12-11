package com.vayunmathur.uniflix.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.domain.MediaItem
import com.vayunmathur.uniflix.platform.SearchUiState

/** Multi-search over the TMDB catalog. */
@Composable
fun SearchScreen(
    state: SearchUiState,
    onQueryChange: (String) -> Unit,
    onBack: () -> Unit,
    onOpenDetail: (MediaItem) -> Unit,
    onLoadMore: () -> Unit = {},
) {
    val gridState = rememberLazyGridState()
    LaunchedEffect(gridState, state.hasMore, state.results.size) {
        snapshotFlow { gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collect { last ->
                if (state.hasMore && state.results.isNotEmpty() && last >= state.results.size - 5) onLoadMore()
            }
    }
    AppScaffold(
        title = "Search",
        onNavigateBack = onBack,
        isRefreshing = state.loading,
        // The search field IS the top app bar (replaces the title), not a
        // title above a separate search box in the content.
        search = ScaffoldSearch(query = state.query, onQueryChange = onQueryChange),
    ) { padding ->
        DesktopMaxWidthContainer(Modifier.padding(padding), maxWidth = 1080.dp) {
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.loading) {
                    return@Column
                }
                if (state.query.isNotBlank() && state.results.isEmpty()) {
                    EmptyState(
                        title = stringResource(R.string.no_results),
                        modifier = Modifier.weight(1f),
                        message = stringResource(R.string.no_results_for_query, state.query),
                    )
                    return@Column
                }
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Adaptive(120.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(state.results, key = { "${it.mediaType}:${it.tmdbId}" }) { item ->
                        MediaCard(
                            item = item,
                            onOpen = { onOpenDetail(item) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}
