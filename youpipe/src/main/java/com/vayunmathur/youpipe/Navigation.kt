package com.vayunmathur.youpipe

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.NavigationRail
import com.vayunmathur.library.ui.NavigationRailItem
import com.vayunmathur.library.ui.RouteTab
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.util.BottomNavBar
import com.vayunmathur.library.util.BottomNavBarItem
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.youpipe.platform.YouPipeViewModel
import com.vayunmathur.youpipe.ui.YouPipePlayingBottomBar
import com.vayunmathur.youpipe.ui.detailEntries
import com.vayunmathur.youpipe.ui.dialogEntries
import com.vayunmathur.youpipe.ui.navigationTabs
import com.vayunmathur.youpipe.ui.settingsEntries
import com.vayunmathur.youpipe.ui.shouldShowYouPipeMiniPlayer
import com.vayunmathur.youpipe.ui.siblingEntries
import com.vayunmathur.youpipe.ui.underlyingBrowseRoute

@Composable
fun Navigation(initialBackStack: List<Route>, ypvm: YouPipeViewModel) {
    val hasLoaded by ypvm.hasLoaded.collectAsStateWithLifecycle()
    val tabs = navigationTabs()
    val targetRoot = initialBackStack.firstOrNull()?.takeUnless { it is Route.Loading } ?: Route.Home
    val extraRoutes = initialBackStack.drop(1).filterNot { it is Route.Loading }
    val loadingTabRoute = targetRoot.takeIf { root -> tabs.any { it.route == root } } ?: Route.Home
    val backStack = rememberLoadingNavBackStack(
        loading = Route.Loading,
        ready = hasLoaded,
        target = { targetRoot },
        extra = extraRoutes,
    )
    val browseRoute = underlyingBrowseRoute(backStack)
    val effectiveSelected = if (browseRoute == Route.Loading) loadingTabRoute else browseRoute
    val showTabBar = browseRoute == Route.Loading || tabs.any { it.route == browseRoute }
    val expanded = isExpandedWidth()
    val activePlayback by ypvm.activePlayback.collectAsState()
    val showMiniPlayer = shouldShowYouPipeMiniPlayer(backStack, activePlayback != null)
    val selectTab: (RouteTab<Route>) -> Unit = { tab ->
        if (backStack.last() != tab.route) backStack.reset(tab.route)
    }

    // MainNavigation lays out startBar/bottomBar beside the base scene and renders BackdropPage
    // overlays (Route.VideoPage) full-screen above both, so dragging VideoPage downward reveals
    // the live browse screen and its tab chrome underneath with zero layout jump on pop.
    MainNavigation(
        backStack = backStack,
        startBar = {
            if (expanded && showTabBar) {
                NavigationRail(Modifier.fillMaxHeight()) {
                    tabs.forEach { tab ->
                        NavigationRailItem(
                            selected = tab.route == effectiveSelected,
                            onClick = { selectTab(tab) },
                            icon = tab.icon ?: {},
                            label = { Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                }
            }
        },
        bottomBar = {
            if (!expanded && showTabBar) {
                Column(Modifier.fillMaxWidth()) {
                    YouPipePlayingBottomBar(ypvm, backStack)
                    BottomNavBar {
                        tabs.forEach { tab ->
                            BottomNavBarItem(
                                selected = tab.route == effectiveSelected,
                                onClick = { selectTab(tab) },
                                icon = tab.icon ?: {},
                                label = tab.label,
                            )
                        }
                    }
                }
            } else if (showMiniPlayer) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
                ) {
                    YouPipePlayingBottomBar(ypvm, backStack)
                }
            }
        },
        bottomBarOwnsInsets = (!expanded && showTabBar) || showMiniPlayer,
    ) {
        siblingEntries(backStack, ypvm)
        detailEntries(backStack, ypvm)
        settingsEntries(backStack, ypvm)
        dialogEntries(backStack, ypvm)
    }
}
