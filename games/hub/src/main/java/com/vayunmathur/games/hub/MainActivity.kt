package com.vayunmathur.games.hub

import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.games.hub.data.GamesHubRepository
import com.vayunmathur.games.hub.ui.components.AvatarIcon
import com.vayunmathur.games.hub.ui.components.profileTabAvatarSymbol
import com.vayunmathur.games.hub.ui.screens.AchievementsScreen
import com.vayunmathur.games.hub.ui.screens.ActivityFeedScreen
import com.vayunmathur.games.hub.ui.screens.DashboardPage
import com.vayunmathur.games.hub.ui.screens.GameDetailScreen
import com.vayunmathur.games.hub.ui.screens.GamesListPage
import com.vayunmathur.games.hub.ui.screens.HubLoadingScreen
import com.vayunmathur.games.hub.ui.screens.PlayOnTvScreen
import com.vayunmathur.games.hub.ui.screens.ProfilePage
import com.vayunmathur.games.hub.ui.screens.YuuDeleteDialog
import com.vayunmathur.games.hub.ui.screens.YuuEditorPage
import com.vayunmathur.games.hub.ui.screens.YuuExportCodeDialog
import com.vayunmathur.games.hub.ui.screens.YuuImportCodeDialog
import com.vayunmathur.games.hub.ui.screens.YuuPage
import com.vayunmathur.games.hub.viewmodel.GameHubViewModel
import com.vayunmathur.games.hub.viewmodel.GameHubViewModelFactory
import com.vayunmathur.library.ui.IconDashboard
import com.vayunmathur.library.ui.IconEmoji
import com.vayunmathur.library.ui.IconEmojiEvents
import com.vayunmathur.library.ui.IconSportsEsports
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.ui.RouteTab
import com.vayunmathur.library.ui.TabbedPagerScaffold
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.MorphPage
import com.vayunmathur.library.util.NavKey
import com.vayunmathur.library.util.SiblingPage
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import kotlinx.serialization.Serializable

/** Main Activity: a ma activity implementation for main activity. */
class MainActivity : MaActivity() {
    private val vm: GameHubViewModel by viewModels {
        GameHubViewModelFactory(application, GamesHubRepository.get(application))
    }

    @Composable
    override fun Content() {
        HubNavigation(vm)
    }
}

/** Contract for main route. */
@Serializable
sealed interface MainRoute : NavKey {
    /** Startup loading hold while initial Dashboard Room data loads. */
    @Serializable data object Loading : MainRoute

    /** Hub dashboard route. */
    @Serializable data object Dashboard : MainRoute

    /** Games list route. */
    @Serializable data object Games : MainRoute

    /** All-games achievements route. */
    @Serializable data object Achievements : MainRoute

    /** Player profile route. */
    @Serializable data object Profile : MainRoute

    /** Yuu companion route. */
    @Serializable data object Yuu : MainRoute

    /** Detail route for the game identified by [gameId]. */
    @Serializable data class GameDetail(
        val gameId: String,
    ) : MainRoute

    /** Achievements route for the game identified by [gameId]. */
    @Serializable data class AchievementsForGame(
        val gameId: String,
    ) : MainRoute

    /** Activity feed route. */
    @Serializable data object Activity : MainRoute

    /** The phone-as-controller screen (hub hosts the SDK ControllerPad). */
    @Serializable data object PlayOnTv : MainRoute

    /** Route to create a new Yuu. */
    @Serializable data object YuuEditorNew : MainRoute

    /** Route to edit the Yuu identified by [yuuId]. */
    @Serializable data class YuuEditorEdit(
        val yuuId: Long,
    ) : MainRoute

    /** Confirmation dialog route for deleting the Yuu identified by [yuuId]. */
    @Serializable data class YuuDeleteDialog(
        val yuuId: Long,
        val yuuName: String,
    ) : MainRoute

    /** Offline share-code export dialog route for [yuuId]. */
    @Serializable data class YuuExportCodeDialog(
        val yuuId: Long,
    ) : MainRoute

    /** Offline share-code import dialog route. */
    @Serializable data object YuuImportCodeDialog : MainRoute
}

@Composable
fun HubNavigation(viewModel: GameHubViewModel) {
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val profile by viewModel.profileFlow.collectAsStateWithLifecycle()
    collectInitialHubFlows(viewModel)
    // Dashboard is the start tab (the pager's page 0), so a fresh or
    // deep-linked launch with no tab named lands where it always did once
    // initial Dashboard Room data finishes loading.
    val backStack =
        rememberLoadingNavBackStack<MainRoute>(
            loading = MainRoute.Loading,
            ready = hasLoaded,
            target = { MainRoute.Dashboard },
        )
    val tabs = rememberHubTabs(profile?.avatarSymbol)

    TabbedPagerScaffold(
        backStack = backStack,
        tabs = tabs,
        loadingRoute = MainRoute.Loading,
    ) {
        MainNavigation(backStack) {
            entry<MainRoute.Loading>(metadata = LoadingPage()) {
                HubLoadingScreen()
            }
            tabEntries(viewModel, backStack)
            detailEntries(viewModel, backStack)
        }
    }
}

@Composable
private fun collectInitialHubFlows(viewModel: GameHubViewModel) {
    // Keep the primary Dashboard Room flows (and their in-memory derived
    // summaries) subscribed while on MainRoute.Loading so every snapshot emits
    // and populates the ViewModel before resolving to Dashboard.
    viewModel.gamesFlow.collectAsStateWithLifecycle()
    viewModel.sessionsFlow.collectAsStateWithLifecycle()
    viewModel.allAchievementsFlow.collectAsStateWithLifecycle()
    viewModel.recentActivityFlow.collectAsStateWithLifecycle()
    viewModel.statsFlow.collectAsStateWithLifecycle()
    viewModel.totalXpFlow.collectAsStateWithLifecycle()
    viewModel.levelFlow.collectAsStateWithLifecycle()
    viewModel.titleFlow.collectAsStateWithLifecycle()
}

@Composable
private fun rememberHubTabs(avatarSymbol: String?): List<RouteTab<MainRoute>> =
    buildList {
        add(RouteTab(MainRoute.Dashboard, stringResource(R.string.tab_home)) { IconDashboard() })
        add(RouteTab(MainRoute.Games, stringResource(R.string.tab_games)) { IconSportsEsports() })
        add(RouteTab(MainRoute.Achievements, stringResource(R.string.tab_achievements)) { IconEmojiEvents() })
        add(
            RouteTab(MainRoute.Profile, stringResource(R.string.tab_profile)) {
                AvatarIcon(symbol = profileTabAvatarSymbol(avatarSymbol))
            },
        )
        add(RouteTab(MainRoute.Yuu, stringResource(R.string.tab_yuu)) { IconEmoji() })
    }

/** The top-level sibling tab destinations of the hub graph. */
private fun com.vayunmathur.library.util.EntryProviderScope<MainRoute>.tabEntries(
    viewModel: GameHubViewModel,
    backStack: com.vayunmathur.library.util.NavBackStack<MainRoute>,
) {
    entry<MainRoute.Dashboard>(metadata = ListPage() + SiblingPage()) {
        DashboardPage(
            viewModel = viewModel,
            onGameClick = { gameId -> backStack.add(MainRoute.GameDetail(gameId)) },
            onProfileClick = { backStack.reset(MainRoute.Profile) },
            onActivityClick = { backStack.add(MainRoute.Activity) },
            onGamesClick = { backStack.reset(MainRoute.Games) },
            onControllerClick = { backStack.add(MainRoute.PlayOnTv) },
        )
    }
    entry<MainRoute.Games>(metadata = ListPage() + SiblingPage()) {
        GamesListPage(
            viewModel = viewModel,
            onGameClick = { gameId -> backStack.add(MainRoute.GameDetail(gameId)) },
        )
    }
    entry<MainRoute.Achievements>(metadata = SiblingPage()) {
        AchievementsScreen(viewModel = viewModel)
    }
    entry<MainRoute.Profile>(metadata = SiblingPage()) {
        ProfilePage(viewModel = viewModel)
    }
    entry<MainRoute.Yuu>(metadata = SiblingPage()) {
        YuuPage(
            viewModel = viewModel,
            onCreateYuu = { backStack.add(MainRoute.YuuEditorNew) },
            onEditYuu = { id -> backStack.add(MainRoute.YuuEditorEdit(id)) },
            onImportCode = { backStack.add(MainRoute.YuuImportCodeDialog) },
            onShareCode = { id -> backStack.add(MainRoute.YuuExportCodeDialog(id)) },
            onConfirmDelete = { id, name -> backStack.add(MainRoute.YuuDeleteDialog(id, name)) },
        )
    }
}

/** The pushed (non-tab) destinations of the hub graph. */
private fun com.vayunmathur.library.util.EntryProviderScope<MainRoute>.detailEntries(
    viewModel: GameHubViewModel,
    backStack: com.vayunmathur.library.util.NavBackStack<MainRoute>,
) {
    entry<MainRoute.GameDetail>(metadata = ListDetailPage() + MorphPage()) { route ->
        GameDetailScreen(
            gameId = route.gameId,
            viewModel = viewModel,
            backStack = backStack,
        )
    }
    entry<MainRoute.AchievementsForGame> { route ->
        AchievementsScreen(viewModel = viewModel, initialGameFilter = route.gameId)
    }
    entry<MainRoute.Activity> {
        ActivityFeedScreen(
            viewModel = viewModel,
            backStack = backStack,
            onGameClick = { gid -> backStack.add(MainRoute.GameDetail(gid)) },
        )
    }
    entry<MainRoute.PlayOnTv> {
        PlayOnTvScreen(backStack = backStack)
    }
    entry<MainRoute.YuuEditorNew> {
        YuuEditorPage(
            viewModel = viewModel,
            editingId = null,
            onDismiss = { backStack.pop() },
        )
    }
    entry<MainRoute.YuuEditorEdit> { route ->
        YuuEditorPage(
            viewModel = viewModel,
            editingId = route.yuuId,
            onDismiss = { backStack.pop() },
        )
    }
    entry<MainRoute.YuuDeleteDialog>(metadata = DialogPage()) { route ->
        YuuDeleteDialog(
            yuuName = route.yuuName,
            onConfirm = { viewModel.deleteYuu(route.yuuId) },
            onDismiss = { backStack.pop() },
        )
    }
    entry<MainRoute.YuuExportCodeDialog>(metadata = DialogPage()) { route ->
        val yuus by viewModel.yuuListFlow.collectAsStateWithLifecycle()
        val target = yuus.find { it.id == route.yuuId }
        if (target != null) {
            YuuExportCodeDialog(
                yuu = target,
                onDismiss = { backStack.pop() },
            )
        }
    }
    entry<MainRoute.YuuImportCodeDialog>(metadata = DialogPage()) {
        YuuImportCodeDialog(
            onImport = { name, config -> viewModel.createYuu(name, config) },
            onDismiss = { backStack.pop() },
        )
    }
}
