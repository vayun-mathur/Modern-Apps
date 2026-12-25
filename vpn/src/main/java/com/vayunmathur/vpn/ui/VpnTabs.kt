package com.vayunmathur.vpn.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDashboard
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconHistory
import com.vayunmathur.library.ui.RouteTab
import com.vayunmathur.library.ui.SwipeRouteHost
import com.vayunmathur.library.ui.TabbedPagerScaffold
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TopAppBar
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.MorphPage
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.SiblingPage
import com.vayunmathur.vpn.R
import com.vayunmathur.vpn.Route
import com.vayunmathur.vpn.platform.VpnViewModel
import com.vayunmathur.vpn.ui.components.launchSafely
import com.vayunmathur.vpn.ui.dialogs.DeleteAllLogsDialog

internal fun vpnTabs(loggingRoute: Route = Route.LoggingTopApps): List<RouteTab<Route>> =
    listOf(
        RouteTab(Route.Tunnels, "Tunnels") { IconDashboard() },
        RouteTab(loggingRoute, "Logging") { IconHistory() },
    )

/**
 * The two top-level tabs as sibling routes. The route-backed
 * [TabbedPagerScaffold] owns the bottom tab bar / rail chrome — rendered
 * outside the navigation host, so it stays still while content
 * transitions — and switches tabs with `backStack.reset`, so each tab
 * is a real destination (deep link, restore and back see it). Detail
 * and BypassList push on top of whichever tab is showing.
 *
 * Inside the Logging tab, the three leaderboards are sibling routes of
 * their own ([LOGGING_SIBLINGS]), hosted by a nested [SwipeRouteHost]
 * around the same [MainNavigation]: its tab row and delete-all top bar
 * sit outside the `NavDisplay` too, and a swipe or tab tap replaces the
 * Logging entry (never pushes), so Back from any leaderboard returns to
 * the tab's parent stack, not to the previous leaderboard. The Logging
 * bottom-bar tab targets the leaderboard last viewed. A legacy
 * `Route.Logging(tab)` deep link resolves to its sibling on entry.
 */
@Composable
fun VpnTabs(
    backStack: NavBackStack<Route>,
    vm: VpnViewModel,
) {
    val context = LocalContext.current
    val cannotOpenPickerMsg = stringResource(R.string.cannot_open_file_picker)
    val filePicker =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocument(),
        ) { uri ->
            if (uri != null) vm.importFromUri(context, uri)
        }
    val openFilePicker: () -> Unit = {
        launchSafely(filePicker, arrayOf("*/*"), cannotOpenPickerMsg)
    }
    var loggingIndex by rememberSaveable {
        mutableIntStateOf(loggingIndexOf(backStack.last()).coerceAtLeast(0))
    }
    val topLoggingIndex = loggingIndexOf(backStack.last())
    LaunchedEffect(topLoggingIndex) {
        if (topLoggingIndex >= 0 && topLoggingIndex != loggingIndex) loggingIndex = topLoggingIndex
    }
    val legacyTab = (backStack.last() as? Route.Logging)?.tab
    LaunchedEffect(legacyTab) {
        if (legacyTab != null) loggingIndex = legacyTab.coerceIn(0, LOGGING_SIBLINGS.lastIndex)
    }
    val tabs = vpnTabs(LOGGING_SIBLINGS[loggingIndex])
    TabbedPagerScaffold(
        backStack = backStack,
        tabs = tabs,
        loadingRoute = Route.Loading,
    ) {
        SwipeRouteHost(
            backStack = backStack,
            tabs = LOGGING_SIBLINGS.mapIndexed { index, route -> RouteTab(route, LOGGING_TABS[index]) },
            loadingRoute = Route.Loading,
            showChrome = { it in LOGGING_SIBLINGS || it is Route.Logging || it == Route.DeleteAllLogsDialog },
            topBar = {
                VpnLoggingTopBar(onDeleteAllLogs = { backStack.add(Route.DeleteAllLogsDialog) })
            },
        ) {
            MainNavigation(backStack) {
                entry<Route.Loading>(metadata = LoadingPage()) {
                    VpnLoadingScreen(onImport = openFilePicker)
                }
                entry<Route.Tunnels>(
                    metadata =
                        SiblingPage() +
                            ListPage(
                                detailPlaceholder = { VpnDetailPlaceholder(onImport = openFilePicker) },
                            ),
                ) {
                    ConfigListPage(backStack, vm)
                }
                entry<Route.LoggingTopApps>(metadata = SiblingPage()) { LoggingTopAppsPage(vm) }
                entry<Route.LoggingMostVisited>(metadata = SiblingPage()) { LoggingMostVisitedPage(vm) }
                entry<Route.LoggingTopDomains>(metadata = SiblingPage()) { LoggingTopDomainsPage(vm) }
                entry<Route.Logging>(metadata = SiblingPage()) {
                    LoggingRedirectPage(backStack, vm, it.tab)
                }
                entry<Route.Detail>(metadata = ListDetailPage() + MorphPage()) {
                    ConfigDetailPage(backStack, vm, it.id)
                }
                entry<Route.BypassList>(metadata = ListDetailPage()) { BypassListPage(backStack) }
                entry<Route.GeoPicker>(metadata = ListDetailPage()) { GeoPickerPage(backStack, vm) }
                entry<Route.GeoCountry>(metadata = ListDetailPage()) { GeoCountryPage(backStack, vm, it.countryCode) }
                entry<Route.GeoCity>(metadata = ListDetailPage()) {
                    GeoCityPage(backStack, vm, it.countryCode, it.city)
                }
                entry<Route.DeleteAllLogsDialog>(metadata = DialogPage()) {
                    DeleteAllLogsDialog(
                        onDismiss = { backStack.pop() },
                        onConfirm = { vm.deleteAllLogs() },
                    )
                }
            }
        }
    }
}

@Composable
internal fun VpnLoggingTopBar(onDeleteAllLogs: () -> Unit) {
    val deleteAllLogsDesc = stringResource(R.string.delete_all_logs_a11y)
    TopAppBar(
        title = {
            Text(
                text = stringResource(R.string.logging_title),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
        },
        actions = {
            IconButton(
                onClick = onDeleteAllLogs,
                modifier = Modifier.semantics { contentDescription = deleteAllLogsDesc },
            ) {
                IconDelete()
            }
        },
    )
}

private fun loggingIndexOf(route: Route): Int =
    when (route) {
        Route.LoggingTopApps -> 0
        Route.LoggingMostVisited -> 1
        Route.LoggingTopDomains -> 2
        is Route.Logging -> route.tab.coerceIn(0, LOGGING_SIBLINGS.lastIndex)
        else -> -1
    }
