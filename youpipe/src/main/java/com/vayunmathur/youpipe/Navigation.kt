package com.vayunmathur.youpipe

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.TabbedPagerScaffold
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.youpipe.platform.YouPipeViewModel
import com.vayunmathur.youpipe.ui.detailEntries
import com.vayunmathur.youpipe.ui.dialogEntries
import com.vayunmathur.youpipe.ui.navigationTabs
import com.vayunmathur.youpipe.ui.YouPipePlayingBottomBar
import com.vayunmathur.youpipe.ui.settingsEntries
import com.vayunmathur.youpipe.ui.siblingEntries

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
    // Route-backed tabs: selecting a tab resets the stack to that sibling
    // (see TabbedPagerScaffold), and MainNavigation renders the top route —
    // a tab with SiblingPage() crossfade, or a detail/settings sub-route
    // pushed over it with no tab selected.
    TabbedPagerScaffold(
        backStack = backStack,
        tabs = tabs,
        leadingBottomBar = { YouPipePlayingBottomBar(ypvm, backStack) },
        loadingRoute = Route.Loading,
        loadingTabRoute = loadingTabRoute,
    ) {
        MainNavigation(backStack) {
            siblingEntries(backStack, ypvm)
            detailEntries(backStack, ypvm)
            settingsEntries(backStack, ypvm)
            dialogEntries(backStack, ypvm)
        }
    }
}
