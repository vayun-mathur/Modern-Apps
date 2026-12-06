package com.vayunmathur.uniflix

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vayunmathur.library.ui.IconHistory
import com.vayunmathur.library.ui.IconHome
import com.vayunmathur.library.ui.IconList
import com.vayunmathur.library.ui.IconMovie
import com.vayunmathur.library.ui.IconTv
import com.vayunmathur.library.util.BottomBarItem
import com.vayunmathur.library.util.BottomNavBar
import com.vayunmathur.library.util.FullscreenPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.SiblingPage
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.uniflix.platform.AddonsViewModel
import com.vayunmathur.uniflix.platform.ListsViewModel
import com.vayunmathur.uniflix.ui.AddonDetailScreen
import com.vayunmathur.uniflix.ui.AddonsScreen
import com.vayunmathur.uniflix.ui.BrowseRoute
import com.vayunmathur.uniflix.ui.DetailRoute
import com.vayunmathur.uniflix.ui.HomeRoute
import com.vayunmathur.uniflix.ui.SearchRoute
import com.vayunmathur.uniflix.ui.WatchRoute
import com.vayunmathur.uniflix.ui.ContinueWatchingScreen
import com.vayunmathur.uniflix.ui.ListsScreen
import com.vayunmathur.uniflix.ui.addonDialogEntries

@Composable
fun Navigation() {
    val backStack = rememberNavBackStack<Route>(Route.Home)
    val current = backStack.last()
    val tabs = listOf(
        BottomBarItem("Home", Route.Home) { IconHome() },
        BottomBarItem("Movies", Route.Movies) { IconMovie() },
        BottomBarItem("Series", Route.Series) { IconTv() },
        BottomBarItem("Lists", Route.Lists) { IconList() },
        BottomBarItem("History", Route.ContinueWatching) { IconHistory() },
    )

    MainNavigation(
        backStack,
        bottomBar = {
            // The bar belongs to the top-level tabs only; pushed screens
            // (detail, watch, addons) keep the full height.
            if (tabs.any { it.route == current }) {
                BottomNavBar(backStack, tabs, current)
            }
        },
    ) {
        entry<Route.Home>(metadata = SiblingPage()) { HomeRoute(backStack) }
        entry<Route.Movies>(metadata = SiblingPage()) { BrowseRoute(backStack, movies = true) }
        entry<Route.Series>(metadata = SiblingPage()) { BrowseRoute(backStack, movies = false) }
        entry<Route.Search> { SearchRoute(backStack) }
        entry<Route.Detail> { route -> DetailRoute(backStack, route) }
        entry<Route.Watch>(metadata = FullscreenPage()) { route -> WatchRoute(backStack, route) }
        entry<Route.Lists>(metadata = SiblingPage()) {
            val vm: ListsViewModel = viewModel()
            ListsScreen(
                onBack = null,
                onOpenDetail = { item ->
                    backStack.add(Route.Detail(item.mediaType.name.lowercase(), item.tmdbId))
                },
            )
        }
        entry<Route.ContinueWatching>(metadata = SiblingPage()) {
            ContinueWatchingScreen(
                onBack = null,
                onResume = { entry ->
                    backStack.add(Route.Watch(entry.mediaType, entry.tmdbId, entry.season, entry.episode))
                },
            )
        }
        entry<Route.Addons> {
            val vm: AddonsViewModel = viewModel()
            AddonsScreen(
                onBack = { backStack.pop() },
                onOpenDetail = { dbId -> backStack.add(Route.AddonDetail(dbId)) },
                onAddAddon = { backStack.add(Route.AddAddonDialog) },
            )
        }
        addonDialogEntries(backStack)
        entry<Route.AddonDetail> { route ->
            AddonDetailScreen(
                addonDbId = route.addonDbId,
                onBack = { backStack.pop() },
            )
        }
    }
}
