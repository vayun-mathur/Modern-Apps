package com.vayunmathur.uniflix.ui

import androidx.compose.foundation.layout.Arrangement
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
import com.vayunmathur.library.ui.Text
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.domain.MediaItem

/** Poster grid for the Movies and Series hubs. */
@Composable
fun MediaGridScreen(
    title: String,
    loading: Boolean,
    items: List<MediaItem>,
    onBack: (() -> Unit)?,
    onOpenDetail: (MediaItem) -> Unit,
    onLoadMore: () -> Unit = {},
    hasMore: Boolean = false,
) {
    val gridState = rememberLazyGridState()
    LaunchedEffect(gridState, hasMore, items.size) {
        snapshotFlow { gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collect { last ->
                if (hasMore && items.isNotEmpty() && last >= items.size - 5) onLoadMore()
            }
    }
    AppScaffold(
        title = title,
        onNavigateBack = onBack,
        isRefreshing = loading,
        refreshEnabled = false,
    ) { padding ->
        DesktopMaxWidthContainer(Modifier.padding(padding), maxWidth = 1080.dp) {
            if (loading && items.isEmpty()) {
                return@DesktopMaxWidthContainer
            }
            if (items.isEmpty()) {
                Text(stringResource(R.string.no_results), modifier = Modifier.padding(16.dp))
                return@DesktopMaxWidthContainer
            }
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(120.dp),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(items, key = { "${it.mediaType}:${it.tmdbId}" }) { item ->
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
