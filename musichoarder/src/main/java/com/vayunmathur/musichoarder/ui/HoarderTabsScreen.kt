package com.vayunmathur.musichoarder.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.IconDownload
import com.vayunmathur.library.ui.IconLibraryMusic
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.RouteTab
import com.vayunmathur.library.ui.TabbedPagerScaffold
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.musichoarder.R
import com.vayunmathur.musichoarder.Route
import com.vayunmathur.musichoarder.platform.HoarderAction
import com.vayunmathur.musichoarder.platform.HoarderUiState

/** Route-backed four-tab host pinning bottom navigation (rail on tablets). */
@Composable
fun HoarderTabsScreen(
    backStack: NavBackStack<Route>,
    state: HoarderUiState,
    currentTab: Route,
    onAction: (HoarderAction) -> Unit,
) {
    TabbedPagerScaffold(
        backStack = backStack,
        tabs =
            listOf(
                RouteTab(Route.Discover, stringResource(R.string.tab_discover)) { IconSearch() },
                RouteTab(Route.Queue, stringResource(R.string.tab_queue)) { IconDownload() },
                RouteTab(Route.Library, stringResource(R.string.tab_library)) { IconLibraryMusic() },
                RouteTab(Route.Settings, stringResource(R.string.tab_settings)) { IconSettings() },
            ),
        loadingRoute = Route.Loading,
        loadingTabRoute = Route.Discover,
    ) {
        when (currentTab) {
            Route.Loading -> HoarderLoadingScreen()
            Route.Queue ->
                QueueScreen(
                    tracks = state.queueTracks,
                    onAction = onAction,
                    onEditTags = { videoId -> backStack.add(Route.TagEditorDialog(videoId)) },
                )
            Route.Library ->
                LibraryScreen(
                    tracks = state.completedTracks,
                    query = state.libraryQuery,
                    onAction = onAction,
                    onEditTags = { videoId -> backStack.add(Route.TagEditorDialog(videoId)) },
                    onClearCompleted = { backStack.add(Route.ClearCompletedDialog) },
                )
            Route.Settings ->
                SettingsScreen(
                    settings = state.settings,
                    onAction = onAction,
                )
            else ->
                DiscoverScreen(
                    state = state,
                    onAction = onAction,
                    onOpenCollection = { browseId, title, kind ->
                        backStack.pushOrReplace(Route.CollectionDetail(browseId, title, kind)) {
                            it is Route.CollectionDetail
                        }
                    },
                    onOpenPasteUrl = { backStack.add(Route.PasteUrlDialog) },
                )
        }
    }
}
