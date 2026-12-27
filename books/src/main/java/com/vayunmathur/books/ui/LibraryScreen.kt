package com.vayunmathur.books.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.books.R
import com.vayunmathur.books.domain.BookItem
import com.vayunmathur.books.domain.LibraryFilter
import com.vayunmathur.books.domain.LibrarySort
import com.vayunmathur.books.domain.LibraryViewMode
import com.vayunmathur.books.platform.LibraryUiState
import com.vayunmathur.books.ui.components.BookGridCard
import com.vayunmathur.books.ui.components.BookListRow
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExtendedFloatingActionButton
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconGrid
import com.vayunmathur.library.ui.IconList
import com.vayunmathur.library.ui.IconMenuBook
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.IconSort
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth

/** Callback bundle for [LibraryScreen] user interactions. */
data class LibraryActions(
    val onSearchQueryChange: (String) -> Unit,
    val onSelectFilter: (LibraryFilter) -> Unit,
    val onSelectSort: (LibrarySort) -> Unit,
    val onToggleViewMode: () -> Unit,
    val onImportClick: () -> Unit,
    val onOpenBook: (BookItem) -> Unit,
    val onOpenBookDetails: (BookItem) -> Unit,
)

/** Main offline bookshelf displaying imported EPUB e-books and CBZ comics with search, filters, and sort. */
@Composable
fun LibraryScreen(
    state: LibraryUiState,
    actions: LibraryActions,
    initialSearchActive: Boolean = false,
    initialSortMenuOpen: Boolean = false,
) {
    var searchActive by rememberSaveable { mutableStateOf(initialSearchActive || state.searchQuery.isNotEmpty()) }
    var sortMenuExpanded by rememberSaveable { mutableStateOf(initialSortMenuOpen) }
    val expandedWidth = isExpandedWidth()

    val scaffoldSearch =
        if (searchActive) {
            ScaffoldSearch(
                query = state.searchQuery,
                onQueryChange = actions.onSearchQueryChange,
                placeholder = stringResource(R.string.search_hint),
            )
        } else {
            null
        }

    AppScaffold(
        title = stringResource(R.string.app_name),
        search = scaffoldSearch,
        isRefreshing = state.isImporting,
        refreshEnabled = false,
        actions = {
            if (searchActive) {
                IconButton(
                    onClick = {
                        actions.onSearchQueryChange("")
                        searchActive = false
                    },
                ) {
                    IconClose()
                }
            } else {
                IconButton(onClick = { searchActive = true }) {
                    IconSearch()
                }
            }
            IconButton(onClick = actions.onToggleViewMode) {
                if (state.viewMode == LibraryViewMode.GRID) IconList() else IconGrid()
            }
            SortMenuAction(
                selectedSort = state.sort,
                expanded = sortMenuExpanded,
                onExpandedChange = { sortMenuExpanded = it },
                onSelectSort = actions.onSelectSort,
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = actions.onImportClick,
                icon = { IconAdd() },
                text = { Text(stringResource(R.string.import_book)) },
            )
        },
    ) { padding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding),
        ) {
            if (state.totalBookCount > 0) {
                FilterChipStrip(
                    selected = state.filter,
                    onSelect = actions.onSelectFilter,
                )
            }
            BookshelfBody(
                state = state,
                expandedWidth = expandedWidth,
                actions = actions,
            )
        }
    }
}

@Composable
private fun SortMenuAction(
    selectedSort: LibrarySort,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onSelectSort: (LibrarySort) -> Unit,
) {
    Box {
        IconButton(onClick = { onExpandedChange(true) }) {
            IconSort()
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
        ) {
            LibrarySort.entries.forEach { sort ->
                DropdownMenuItem(
                    text = { Text(sortLabel(sort)) },
                    trailingIcon = if (sort == selectedSort) ({ IconCheck() }) else null,
                    onClick = {
                        onExpandedChange(false)
                        onSelectSort(sort)
                    },
                )
            }
        }
    }
}

@Composable
private fun FilterChipStrip(
    selected: LibraryFilter,
    onSelect: (LibraryFilter) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        items(LibraryFilter.entries) { filter ->
            FilterChip(
                selected = filter == selected,
                onClick = { onSelect(filter) },
                label = { Text(filterLabel(filter)) },
            )
        }
    }
}

@Composable
private fun BookshelfBody(
    state: LibraryUiState,
    expandedWidth: Boolean,
    actions: LibraryActions,
) {
    when {
        state.totalBookCount == 0 ->
            EmptyState(
                title = stringResource(R.string.empty_library_title),
                message = stringResource(R.string.empty_library_message),
                icon = { IconMenuBook() },
                action = {
                    Button(onClick = actions.onImportClick) {
                        Text(stringResource(R.string.import_cta))
                    }
                },
            )
        state.books.isEmpty() ->
            EmptyState(
                title = stringResource(R.string.empty_filter_title),
                message = stringResource(R.string.empty_filter_message),
            )
        state.viewMode == LibraryViewMode.GRID ->
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = if (expandedWidth) 168.dp else 140.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(state.books, key = { it.id }) { book ->
                    BookGridCard(
                        book = book,
                        onOpen = { actions.onOpenBook(book) },
                        onOpenDetails = { actions.onOpenBookDetails(book) },
                    )
                }
            }
        else ->
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(state.books, key = { it.id }) { book ->
                    BookListRow(
                        book = book,
                        onOpen = { actions.onOpenBook(book) },
                        onOpenDetails = { actions.onOpenBookDetails(book) },
                    )
                }
            }
    }
}

@Composable
private fun filterLabel(filter: LibraryFilter): String =
    stringResource(
        when (filter) {
            LibraryFilter.ALL -> R.string.filter_all
            LibraryFilter.READING -> R.string.filter_reading
            LibraryFilter.FINISHED -> R.string.filter_finished
            LibraryFilter.BOOKS -> R.string.filter_books
            LibraryFilter.COMICS -> R.string.filter_comics
        },
    )

@Composable
private fun sortLabel(sort: LibrarySort): String =
    stringResource(
        when (sort) {
            LibrarySort.RECENT -> R.string.sort_recent
            LibrarySort.TITLE -> R.string.sort_title
            LibrarySort.AUTHOR -> R.string.sort_author
            LibrarySort.PROGRESS -> R.string.sort_progress
        },
    )
