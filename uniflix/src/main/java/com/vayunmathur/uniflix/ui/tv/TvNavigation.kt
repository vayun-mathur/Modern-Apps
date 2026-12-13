package com.vayunmathur.uniflix.ui.tv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vayunmathur.library.tv.TvAppFrame
import com.vayunmathur.library.tv.TvDestination
import com.vayunmathur.library.tv.TvRouteDestination
import com.vayunmathur.library.ui.IconHome
import com.vayunmathur.library.ui.IconList
import com.vayunmathur.library.ui.IconMovie
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.IconTv
import com.vayunmathur.library.ui.IconWidgets
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.util.FullscreenPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.SiblingPage
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.domain.MediaType
import com.vayunmathur.uniflix.platform.AddonsViewModel
import com.vayunmathur.uniflix.platform.BrowseViewModel
import com.vayunmathur.uniflix.platform.HomeViewModel
import com.vayunmathur.uniflix.platform.ListsViewModel

/**
 * The TV navigation host: [rememberLoadingNavBackStack] + [MainNavigation] over [TvRoute].
 *
 * Starts on [TvRoute.Loading] (keeping the rail visible with the target tab selected
 * and `TvAppFrame(isRefreshing = true)`) until Home's local state (continue-watching,
 * watchlist, and cached TMDB rows) has settled, then resolves in place to [tvRouteForTab].
 *
 * The six rail tabs are sibling [TvRoute]s hosted by the route-backed
 * [TvAppFrame]; selecting one resets the stack to that tab (SiblingPage
 * semantics). Detail, watch, grid and addon-detail push on top without the
 * rail, so BACK from them returns to the tab that opened them. Each tab entry
 * keeps its own screen (and ViewModel), so focus and rememberSaveable state
 * restore per tab.
 *
 * [initialTab] is the legacy rail index of the start tab; it only picks the
 * start route ([tvRouteForTab]) — after that the stack is the tab state.
 */
@Composable
fun TvNavigation(initialTab: Int = TV_TAB_HOME) {
    val homeVm: HomeViewModel = viewModel()
    val hasLoaded by homeVm.hasLoaded.collectAsStateWithLifecycle()
    val backStack = rememberLoadingNavBackStack<TvRoute>(
        loading = TvRoute.Loading,
        ready = hasLoaded,
        target = { tvRouteForTab(initialTab) },
    )
    MainNavigation(backStack) {
        entry<TvRoute.Loading>(metadata = LoadingPage()) {
            TvTabFrame(
                backStack = backStack,
                isRefreshing = true,
                selectedRoute = tvRouteForTab(initialTab),
            ) {
                UniflixTvLoadingScreen()
            }
        }
        entry<TvRoute.Search>(metadata = SiblingPage()) {
            TvTabFrame(backStack) {
                TvSearchTab(
                    onOpenDetail = { openDetail(backStack, it.mediaType, it.tmdbId) },
                )
            }
        }
        entry<TvRoute.Home>(metadata = SiblingPage()) {
            val hasLoadedLocal by homeVm.hasLoadedLocalLists.collectAsStateWithLifecycle()
            TvTabFrame(backStack, isRefreshing = homeVm.state.loading || !hasLoadedLocal) {
                TvHomeTab(
                    onOpenDetail = { openDetail(backStack, it.mediaType, it.tmdbId) },
                    onResume = { entry ->
                        backStack.add(TvRoute.Watch(entry.mediaType, entry.tmdbId, entry.season, entry.episode))
                    },
                    onOpenGrid = { kind -> backStack.add(TvRoute.Grid(kind)) },
                    onOpenTab = { route -> backStack.reset(route) },
                    vm = homeVm,
                )
            }
        }
        entry<TvRoute.Movies>(metadata = SiblingPage()) {
            val browseVm: BrowseViewModel = viewModel()
            TvTabFrame(backStack, isRefreshing = browseVm.movies.loading || !browseVm.movies.hasLoaded) {
                TvBrowseTab(
                    mediaType = MediaType.MOVIE,
                    onOpenDetail = { openDetail(backStack, it.mediaType, it.tmdbId) },
                    vm = browseVm,
                )
            }
        }
        entry<TvRoute.Shows>(metadata = SiblingPage()) {
            val browseVm: BrowseViewModel = viewModel()
            TvTabFrame(backStack, isRefreshing = browseVm.series.loading || !browseVm.series.hasLoaded) {
                TvBrowseTab(
                    mediaType = MediaType.TV,
                    onOpenDetail = { openDetail(backStack, it.mediaType, it.tmdbId) },
                    vm = browseVm,
                )
            }
        }
        entry<TvRoute.MyList>(metadata = SiblingPage()) {
            val listsVm: ListsViewModel = viewModel()
            val hasLoadedLocal by homeVm.hasLoadedLocalLists.collectAsStateWithLifecycle()
            val hasLoadedLists by listsVm.hasLoadedLists.collectAsStateWithLifecycle()
            TvTabFrame(backStack, isRefreshing = !hasLoadedLocal || !hasLoadedLists) {
                TvMyListTab(
                    onOpenDetail = { openDetail(backStack, it.mediaType, it.tmdbId) },
                    onResume = { entry ->
                        backStack.add(TvRoute.Watch(entry.mediaType, entry.tmdbId, entry.season, entry.episode))
                    },
                    homeVm = homeVm,
                    listsVm = listsVm,
                )
            }
        }
        entry<TvRoute.Addons>(metadata = SiblingPage()) {
            val addonsVm: AddonsViewModel = viewModel()
            val addonsLoaded by addonsVm.hasLoaded.collectAsStateWithLifecycle()
            TvTabFrame(backStack, isRefreshing = addonsVm.refreshing || !addonsLoaded) {
                TvAddonsTab(
                    vm = addonsVm,
                    onOpenDetail = { dbId -> backStack.add(TvRoute.AddonDetail(dbId)) },
                    onAddAddon = { backStack.add(TvRoute.AddAddonDialog) },
                )
            }
        }
        tvAddonDialogEntries(backStack)
        entry<TvRoute.Detail> { route ->
            TvDetailPage(backStack, route.mediaType, route.tmdbId)
        }
        entry<TvRoute.Grid> { route ->
            TvGridPage(backStack, route.kind)
        }
        entry<TvRoute.Watch>(metadata = FullscreenPage()) { route ->
            TvWatchPage(backStack, route.mediaType, route.tmdbId, route.season, route.episode)
        }
        entry<TvRoute.AddonDetail> { route ->
            TvAddonDetailPage(backStack, route.addonDbId)
        }
    }
}

private fun openDetail(backStack: NavBackStack<TvRoute>, mediaType: MediaType, tmdbId: Int) {
    backStack.add(TvRoute.Detail(mediaType.name.lowercase(), tmdbId))
}

/**
 * One rail tab's frame: the route-backed [TvAppFrame] (rail appearance and
 * focus behaviour unchanged from the index-based frame) around [content].
 * Only composed while a tab is on top — pushed pages get no rail.
 * BACK on a root tab returns to the rail; BACK from the rail exits.
 */
@Composable
private fun TvTabFrame(
    backStack: NavBackStack<TvRoute>,
    isRefreshing: Boolean = false,
    selectedRoute: TvRoute = backStack.last(),
    content: @Composable () -> Unit,
) {
    val destinations = railDestinations()
    if (selectedRoute == backStack.last()) {
        TvAppFrame(
            backStack = backStack,
            destinations = destinations,
            backReturnsToRail = backStack.backStack.size <= 1,
            isRefreshing = isRefreshing,
        ) { content() }
    } else {
        TvAppFrame(
            destinations = destinations.map { TvDestination(it.label, it.icon) },
            selected = destinations.indexOfFirst { it.route == selectedRoute },
            onSelect = { index ->
                val route = destinations[index].route
                if (backStack.last() != route) backStack.reset(route)
            },
            backReturnsToRail = backStack.backStack.size <= 1,
            isRefreshing = isRefreshing,
        ) { content() }
    }
}

@Composable
private fun railDestinations(): List<TvRouteDestination<TvRoute>> {
    val search = stringResource(UiR.string.search)
    val home = stringResource(UiR.string.home)
    val movies = stringResource(R.string.movies)
    val shows = stringResource(R.string.shows)
    val myList = stringResource(R.string.my_list)
    val addons = stringResource(R.string.stream_addons)
    return remember(search, home, movies, shows, myList, addons) {
        listOf(
            TvRouteDestination(TvRoute.Search, search, { IconSearch() }),
            TvRouteDestination(TvRoute.Home, home, { IconHome() }),
            TvRouteDestination(TvRoute.Movies, movies, { IconMovie() }),
            TvRouteDestination(TvRoute.Shows, shows, { IconTv() }),
            TvRouteDestination(TvRoute.MyList, myList, { IconList() }),
            TvRouteDestination(TvRoute.Addons, addons, { IconWidgets() }),
        )
    }
}
