package com.vayunmathur.flashcards.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.flashcards.R
import com.vayunmathur.flashcards.Route
import com.vayunmathur.flashcards.platform.FlashcardsViewModel
import com.vayunmathur.library.ui.IconDashboard
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.IconStyle
import com.vayunmathur.library.ui.RouteTab
import com.vayunmathur.library.ui.TabbedPagerScaffold
import com.vayunmathur.library.util.FullscreenPage
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.MorphPage
import com.vayunmathur.library.util.SiblingPage
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import kotlinx.coroutines.launch

/** Root navigation: startup loading route, tabbed decks/stats/settings, plus pushed note and review destinations. */
@Composable
fun Navigation(viewModel: FlashcardsViewModel) {
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    // Keep decks and cards flows subscribed while Route.Loading is showing so
    // Room emits both tables and flips hasLoaded before DeckListPage mounts.
    LaunchedEffect(viewModel) {
        launch { viewModel.decks.collect {} }
        launch { viewModel.cards.collect {} }
    }
    val backStack = rememberLoadingNavBackStack<Route>(
        loading = Route.Loading,
        ready = hasLoaded,
        target = { Route.Decks },
    )
    TabbedPagerScaffold(
        backStack = backStack,
        tabs = listOf<RouteTab<Route>>(
            RouteTab(Route.Decks, stringResource(R.string.nav_decks)) { IconStyle() },
            RouteTab(Route.Stats, stringResource(R.string.nav_stats)) { IconDashboard() },
            RouteTab(Route.Settings, stringResource(R.string.nav_settings)) { IconSettings() },
        ),
        loadingRoute = Route.Loading,
    ) {
    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) {
            FlashcardsLoadingScreen(
                onAddDeck = { backStack.add(Route.AddDeckDialog) },
            )
        }
        entry<Route.Decks>(
            metadata = ListPage(
                detailPlaceholder = {
                    DeckDetailPlaceholder(onAddDeck = { backStack.add(Route.AddDeckDialog) })
                },
            ) + SiblingPage(),
        ) { DeckListPage(backStack, viewModel) }
        entry<Route.Settings>(metadata = SiblingPage()) { SettingsPage(backStack, viewModel) }
        entry<Route.Stats>(metadata = ListDetailPage() + SiblingPage()) { StatsPage(backStack, viewModel) }
        entry<Route.NoteTypeList>(metadata = ListDetailPage()) { NoteTypeListPage(backStack, viewModel) }
        entry<Route.NoteTypeEdit>(metadata = ListDetailPage()) { NoteTypeEditPage(backStack, viewModel, it.noteTypeId) }
        entry<Route.CardList>(metadata = ListDetailPage() + MorphPage()) {
            NoteListPage(backStack, viewModel, it.deckId)
        }
        entry<Route.NoteEdit>(metadata = ListDetailPage()) { NoteEditPage(backStack, viewModel, it.deckId, it.noteId) }
        entry<Route.Review>(metadata = FullscreenPage()) {
            ReviewPage(backStack, viewModel, it.deckId, it.mode, it.count, it.daysAhead, it.tags)
        }
        dialogEntries(backStack, viewModel)
    }
    }
}
