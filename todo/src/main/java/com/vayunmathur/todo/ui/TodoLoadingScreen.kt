package com.vayunmathur.todo.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconMenu
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.todo.R
import com.vayunmathur.todo.domain.SortMode

/**
 * Startup loading screen for `Route.Loading`: mirrors [TodoListScreen]'s home chrome
 * (search top bar, drawer menu button, sort menu, create FAB) with the scaffold's
 * pull-to-refresh indicator and a clean empty content area so no empty state flashes
 * before initial tasks, lists, and settings load.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodoLoadingScreen(
    title: String? = null,
    searchQuery: String = "",
    sort: SortMode = SortMode.MANUAL,
    showMenu: Boolean = true,
    onSearchQueryChange: (String) -> Unit = {},
    onOpenDrawer: (() -> Unit)? = null,
    onSort: (SortMode) -> Unit = {},
    onCreateTodo: (() -> Unit)? = null,
) {
    LazyListScaffold(
        isRefreshing = true,
        refreshEnabled = false,
        search =
            ScaffoldSearch(
                query = searchQuery,
                onQueryChange = onSearchQueryChange,
                placeholder =
                    title?.let { stringResource(R.string.search_in, it) }
                        ?: stringResource(UiR.string.search),
            ),
        navigationIcon =
            if (showMenu && onOpenDrawer != null) {
                { IconButton(onClick = onOpenDrawer) { IconMenu() } }
            } else {
                null
            },
        actions = {
            SortMenu(sort, onSort)
        },
        floatingActionButton = {
            if (onCreateTodo != null) {
                FloatingActionButton(onClick = onCreateTodo) {
                    IconAdd()
                }
            }
        },
    ) {
        // Empty content area while initial tasks and settings load; scaffold pull-to-refresh shows progress.
    }
}
