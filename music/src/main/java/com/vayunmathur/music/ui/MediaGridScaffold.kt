package com.vayunmathur.music.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.paneContentMargin
import com.vayunmathur.library.util.DatabaseItem
import com.vayunmathur.library.ui.R as UiR

private val GRID_MIN_CELL_SIZE = 180.dp
private val GRID_FAB_CLEARANCE = 88.dp

/**
 * Adaptive multi-column searchable grid used on Medium and Expanded windows for
 * Albums, Artists, and Playlists tabs. Search query survives rotation and process
 * death via `rememberSaveable`, and bottom content padding clears any rendered FAB.
 */
@Composable
internal fun <T : DatabaseItem> MediaGridScaffold(
    items: List<T>,
    searchString: (T) -> String,
    sortOrder: Comparator<T>? = null,
    fab: (@Composable () -> Unit)? = null,
    isRefreshing: Boolean = false,
    itemContent: @Composable (T) -> Unit,
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val haystacks =
        remember(items, searchString) {
            items.map { searchString(it).lowercase() }
        }
    val displayed =
        remember(items, haystacks, searchQuery, sortOrder) {
            val query = searchQuery.trim().lowercase()
            val filtered =
                if (query.isEmpty()) {
                    items
                } else {
                    items.filterIndexed { index, _ -> haystacks[index].contains(query) }
                }
            if (sortOrder != null) filtered.sortedWith(sortOrder) else filtered
        }

    BackHandler(enabled = searchQuery.isNotEmpty()) {
        searchQuery = ""
    }

    var fabHeightPx by remember { mutableIntStateOf(0) }
    val gridState = rememberLazyGridState()
    val margin = paneContentMargin()
    val direction = LocalLayoutDirection.current

    AppScaffold(
        title = "",
        search =
            ScaffoldSearch(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                placeholder = stringResource(UiR.string.search),
            ),
        floatingActionButton = {
            Box(Modifier.onSizeChanged { fabHeightPx = it.height }) {
                Column { fab?.invoke() }
            }
        },
        isRefreshing = isRefreshing,
    ) { padding ->
        val extraBottom = if (fabHeightPx > 0) GRID_FAB_CLEARANCE else 0.dp
        LazyVerticalGrid(
            columns = adaptiveGridCells(GRID_MIN_CELL_SIZE),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding =
                PaddingValues(
                    start = padding.calculateStartPadding(direction) + margin,
                    end = padding.calculateEndPadding(direction) + margin,
                    top = padding.calculateTopPadding() + Spacing.md,
                    bottom = padding.calculateBottomPadding() + Spacing.md + extraBottom,
                ),
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            items(displayed, key = { it.id }) { item ->
                itemContent(item)
            }
        }
    }
}
