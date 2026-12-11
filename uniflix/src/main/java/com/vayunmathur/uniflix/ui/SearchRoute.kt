package com.vayunmathur.uniflix.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.uniflix.Route
import com.vayunmathur.uniflix.platform.SearchViewModel

/** Search destination. */
@Composable
internal fun SearchRoute(backStack: NavBackStack<Route>) {
    val vm: SearchViewModel = viewModel()
    var savedQuery by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(Unit) {
        if (savedQuery.isNotBlank() && vm.state.query.isBlank()) {
            vm.onQueryChange(savedQuery)
        }
    }
    SearchScreen(
        state = vm.state,
        onQueryChange = {
            savedQuery = it
            vm.onQueryChange(it)
        },
        onLoadMore = vm::loadMore,
        onBack = { backStack.pop() },
        onOpenDetail = { item ->
            backStack.add(Route.Detail(item.mediaType.name.lowercase(), item.tmdbId))
        },
    )
}
