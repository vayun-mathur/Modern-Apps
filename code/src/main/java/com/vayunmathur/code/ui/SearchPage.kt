package com.vayunmathur.code.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.code.Route
import com.vayunmathur.code.platform.EditorViewModel
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.delay
import com.vayunmathur.library.ui.R as UiR

/**
 * Project-wide search: a query field with case/regex toggles over a list of matching lines,
 * grouped by file. Tapping a result opens the file and jumps to the line, then returns to the
 * editor. The search itself runs in the ViewModel off the main thread and is debounced here.
 */
@Composable
fun SearchPage(
    viewModel: EditorViewModel,
    backStack: NavBackStack<Route>,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var caseSensitive by rememberSaveable { mutableStateOf(false) }
    var useRegex by rememberSaveable { mutableStateOf(false) }
    val state = viewModel.uiState

    LaunchedEffect(query, caseSensitive, useRegex) {
        if (query.isBlank()) return@LaunchedEffect
        delay(250)
        viewModel.actions.searchProject(query, caseSensitive, useRegex)
    }

    AppScaffold(
        title = stringResource(UiR.string.search),
        backStack = backStack,
        isRefreshing = state.isSearching,
        refreshEnabled = false,
        search =
            ScaffoldSearch(
                query = query,
                onQueryChange = {
                    query = it
                    if (it.isBlank()) viewModel.actions.searchProject("", caseSensitive, useRegex)
                },
                placeholder = stringResource(UiR.string.search),
            ),
    ) { padding ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            SearchContent(
                query = query,
                caseSensitive = caseSensitive,
                useRegex = useRegex,
                isSearching = state.isSearching,
                results = state.searchResults,
                onToggleCaseSensitive = { caseSensitive = !caseSensitive },
                onToggleUseRegex = { useRegex = !useRegex },
                onOpenResult = { result ->
                    viewModel.actions.openSearchResult(result)
                    backStack.pop()
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
