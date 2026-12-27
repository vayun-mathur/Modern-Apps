package com.vayunmathur.podcasts.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.IconBook
import com.vayunmathur.library.ui.IconInbox
import com.vayunmathur.library.ui.IconList
import com.vayunmathur.library.ui.IconSubscriptions
import com.vayunmathur.library.ui.RouteTab
import com.vayunmathur.library.ui.TabbedPagerScaffold
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.podcasts.R
import com.vayunmathur.podcasts.Route
import com.vayunmathur.podcasts.platform.PodcastAction
import com.vayunmathur.podcasts.platform.PodcastsUiState
import com.vayunmathur.podcasts.ui.components.MiniPlayerBar

/** Route-backed tab host pinning the bottom nav (rail on tablets) and docked [MiniPlayerBar]. */
@Composable
fun PodcastsTabsScreen(
    backStack: NavBackStack<Route>,
    state: PodcastsUiState,
    currentTab: Route,
    onAction: (PodcastAction) -> Unit,
    launchers: PodcastsSafLaunchers,
) {
    TabbedPagerScaffold(
        backStack = backStack,
        tabs =
            listOf(
                RouteTab(Route.Latest, stringResource(R.string.tab_latest)) { IconInbox() },
                RouteTab(Route.Shows, stringResource(R.string.tab_shows)) { IconSubscriptions() },
                RouteTab(Route.Queue, stringResource(R.string.tab_queue)) { IconList() },
                RouteTab(Route.Audiobooks, stringResource(R.string.tab_audiobooks)) { IconBook() },
            ),
        leadingBottomBar = {
            MiniPlayerBar(
                nowPlaying = state.nowPlaying,
                onOpen = { backStack.add(Route.NowPlaying) },
                onTogglePlayPause = { onAction(PodcastAction.TogglePlayPause) },
                onSkipBack = { onAction(PodcastAction.SkipBack) },
            )
        },
        loadingRoute = Route.Loading,
        loadingTabRoute = Route.Latest,
    ) {
        when (currentTab) {
            Route.Loading ->
                PodcastsLoadingScreen(
                    onOpenDownloads = { backStack.add(Route.Downloads) },
                    onOpenSettings = { backStack.add(Route.Settings) },
                )
            Route.Shows ->
                ShowsScreen(
                    state = state,
                    onAction = onAction,
                    onOpenShow = { id ->
                        backStack.pushOrReplace(Route.ShowDetail(id)) {
                            it is Route.ShowDetail || it is Route.EpisodeDetail
                        }
                    },
                    onOpenAddRss = { backStack.add(Route.SubscribeRssDialog) },
                    launchers = launchers,
                )
            Route.Queue ->
                QueueScreen(
                    entries = state.queueEntries,
                    onAction = onAction,
                )
            Route.Audiobooks ->
                AudiobooksScreen(
                    state = state,
                    onAction = onAction,
                    onOpenAudiobook = { id ->
                        backStack.pushOrReplace(Route.AudiobookDetail(id)) { it is Route.AudiobookDetail }
                    },
                    launchers = launchers,
                )
            else ->
                LatestScreen(
                    state = state,
                    onAction = onAction,
                    onOpenEpisode = { id ->
                        backStack.pushOrReplace(Route.EpisodeDetail(id)) { it is Route.EpisodeDetail }
                    },
                    onOpenDownloads = { backStack.add(Route.Downloads) },
                    onOpenSettings = { backStack.add(Route.Settings) },
                )
        }
    }
}
