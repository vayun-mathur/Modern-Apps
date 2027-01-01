package com.vayunmathur.appstore.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.appstore.R
import com.vayunmathur.appstore.Route
import com.vayunmathur.appstore.data.ParsedExternalLink
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.platform.AppSection
import com.vayunmathur.appstore.platform.AppStoreViewModel
import com.vayunmathur.appstore.ui.dialogs.UninstallDialog
import com.vayunmathur.library.ui.IconHome
import com.vayunmathur.library.ui.IconPackage
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.RouteTab
import com.vayunmathur.library.ui.TabbedPagerScaffold
import com.vayunmathur.library.util.DetailPage
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.MorphPage
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.SiblingPage
import com.vayunmathur.library.util.rememberLoadingNavBackStack

@Composable
fun AppRoot(
    viewModel: AppStoreViewModel,
    externalLink: ParsedExternalLink?,
    onExternalPackageHandled: () -> Unit,
) {
    // Loading resolves in place to Home once initial local catalogue/library
    // state has loaded; an external package deep link sits above it so popping
    // Detail always lands back on Home.
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val initialExtra =
        remember {
            externalLink?.let { link ->
                listOf<Route>(
                    Route.Detail(
                        packageName = link.packageName,
                        fromDeepLink = true,
                        deepLinkSource = link.originRepo?.name,
                    ),
                )
            } ?: emptyList()
        }
    val backStack =
        rememberLoadingNavBackStack<Route>(
            loading = Route.Loading,
            ready = hasLoaded,
            target = { Route.Home },
            extra = initialExtra,
        )

    LaunchedEffect(externalLink) {
        val link = externalLink ?: return@LaunchedEffect
        // The route carries the package; the Detail entry loads it. No
        // ViewModel selection is set here, so a restored stack cannot show
        // a different app from the one its top entry names.
        val target =
            Route.Detail(
                packageName = link.packageName,
                fromDeepLink = true,
                deepLinkSource = link.originRepo?.name,
            )
        val top = backStack.last()
        if (top is Route.Detail && top.packageName == target.packageName) {
            if (top != target) backStack.setLast(target)
        } else {
            backStack.add(target)
        }
        onExternalPackageHandled()
    }

    fun openDetail(app: UnifiedApp) {
        val top = backStack.last()
        if (top !is Route.Detail || top.packageName != app.packageName) {
            backStack.add(Route.Detail(app.packageName))
        }
    }

    fun openBrowse(section: AppSection) {
        backStack.add(Route.Browse(section.id))
    }

    AppTabs(
        backStack = backStack,
        viewModel = viewModel,
        onAppClick = ::openDetail,
        onOpenBrowse = ::openBrowse,
    )
}

/**
 * The three bottom-nav tabs as sibling routes (see [TabbedPagerScaffold]'s
 * route-backed overload). Selecting a tab resets the stack to that tab, so
 * tab state is the back stack itself — visible to back, deep links and
 * process restore — and each tab entry below is registered [SiblingPage]
 * so switches crossfade instead of sliding like a push. Sources, Browse,
 * Detail and Screenshots are pushed over the tab host as ordinary routes;
 * while one is on top no tab is selected. Per-tab screen state stays in
 * the shared ViewModel (and each entry's saveable state), as with the pager.
 */
@Composable
private fun AppTabs(
    backStack: NavBackStack<Route>,
    viewModel: AppStoreViewModel,
    onAppClick: (UnifiedApp) -> Unit,
    onOpenBrowse: (AppSection) -> Unit,
) {
    val tabs =
        listOf<RouteTab<Route>>(
            RouteTab(Route.Home, stringResource(R.string.nav_home), { IconHome() }),
            RouteTab(Route.Search, stringResource(R.string.nav_search), { IconSearch() }),
            RouteTab(Route.Library, stringResource(R.string.nav_library), { IconPackage() }),
        )
    TabbedPagerScaffold(
        backStack = backStack,
        tabs = tabs,
        loadingRoute = Route.Loading,
    ) {
        MainNavigation(backStack) {
            entry<Route.Loading>(metadata = LoadingPage()) {
                AppStoreLoadingScreen()
            }
            entry<Route.Home>(metadata = SiblingPage()) {
                HomePage(
                    viewModel = viewModel,
                    onAppClick = onAppClick,
                    // Cross-tab jump: a sibling switch, not a push.
                    onOpenUpdates = { backStack.reset(Route.Library) },
                    onOpenBrowse = onOpenBrowse,
                )
            }
            entry<Route.Search>(metadata = SiblingPage()) {
                // This entry only renders while Search is on top, so the
                // page is active by construction: opening it may autofocus,
                // and a neighbour can no longer grab focus mid-swipe.
                SearchPage(
                    viewModel = viewModel,
                    onAppClick = onAppClick,
                    isActive = true,
                )
            }
            entry<Route.Library>(metadata = SiblingPage()) {
                LibraryPage(
                    viewModel = viewModel,
                    onAppClick = onAppClick,
                    onOpenSources = {
                        if (backStack.last() != Route.Sources) backStack.add(Route.Sources)
                    },
                )
            }
            entry<Route.Sources>(metadata = DetailPage()) {
                SourcesPage(
                    viewModel = viewModel,
                    onBack = { backStack.pop() },
                )
            }
            entry<Route.Browse> { route ->
                BrowsePage(
                    viewModel = viewModel,
                    sectionId = route.sectionId,
                    onAppClick = onAppClick,
                    onBack = { backStack.pop() },
                )
            }
            entry<Route.Detail>(metadata = MorphPage()) { route ->
                AppDetailPage(
                    viewModel = viewModel,
                    packageName = route.packageName,
                    fromDeepLink = route.fromDeepLink,
                    deepLinkSource = route.deepLinkSource,
                    onBack = { backStack.pop() },
                    onDismissMissing = {
                        if (backStack.last() == route) backStack.pop()
                    },
                    onOpenScreenshot = { index ->
                        val app = viewModel.detail.value.app
                        if (app != null && app.screenshots.isNotEmpty()) {
                            backStack.add(Route.Screenshots(app.name, app.screenshots, index))
                        }
                    },
                    onOpenUninstallDialog = {
                        val app = viewModel.detail.value.app
                        if (app != null) {
                            backStack.add(Route.UninstallDialog(app.packageName, app.name))
                        }
                    },
                )
            }
            entry<Route.UninstallDialog>(metadata = DialogPage()) { route ->
                UninstallDialog(
                    appName = route.appName,
                    packageName = route.packageName,
                    onConfirm = {
                        backStack.pop()
                        viewModel.uninstallApp(route.packageName)
                    },
                    onDismiss = { backStack.pop() },
                )
            }
            entry<Route.Screenshots> { route ->
                ScreenshotViewerScreen(
                    appName = route.appName,
                    urls = route.urls,
                    initialIndex = route.index,
                    onClose = { backStack.pop() },
                )
            }
        }
    }
}
