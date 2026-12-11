package com.vayunmathur.uniflix.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.uniflix.Route
import com.vayunmathur.uniflix.domain.mediaTypeOf
import com.vayunmathur.uniflix.platform.DetailViewModel

/** Detail destination for one title. */
@Composable
internal fun DetailRoute(backStack: NavBackStack<Route>, route: Route.Detail) {
    val vm: DetailViewModel = viewModel()
    val type = mediaTypeOf(route.mediaType)
    var savedSeason by rememberSaveable(route.tmdbId, route.mediaType) { mutableStateOf<Int?>(null) }
    LaunchedEffect(route.tmdbId, route.mediaType) {
        vm.load(type, route.tmdbId, preferredSeason = savedSeason)
    }
    val userLists by vm.userLists().collectAsState(initial = emptyList())
    DetailScreen(
        state = vm.state,
        onBack = { backStack.pop() },
        onSeasonChange = { season ->
            savedSeason = season
            vm.selectSeason(route.tmdbId, season)
        },
        onToggleWatchlist = vm::toggleWatchlist,
        onPlay = { season, episode ->
            backStack.add(Route.Watch(route.mediaType, route.tmdbId, season, episode))
        },
        onResolve = { season, episode -> vm.resolve(type, route.tmdbId, season, episode) },
        onAddNote = { body, score -> vm.addNote(type, route.tmdbId, body, score) },
        onOpenDetail = { item ->
            backStack.add(Route.Detail(item.mediaType.name.lowercase(), item.tmdbId))
        },
        onOpenAddons = { backStack.add(Route.Addons) },
        onRetry = { vm.load(type, route.tmdbId, preferredSeason = savedSeason) },
        userLists = userLists,
        onAddToList = { list -> vm.addToList(list.id) },
        onCreateListAndAdd = { name -> vm.createListAndAdd(name) },
    )
}
