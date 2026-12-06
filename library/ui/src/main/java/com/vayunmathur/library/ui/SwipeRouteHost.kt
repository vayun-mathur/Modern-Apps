package com.vayunmathur.library.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.NavKey
import com.vayunmathur.library.util.navigateToSibling
import com.vayunmathur.library.util.navigateToSiblingOffset

/**
 * Host for one ordered sibling-route group (see `SiblingRoutes.kt` in
 * `:library`): a top bar, a [PrimaryTabRow] naming the siblings, an
 * optional bottom bar, and the current sibling's content.
 *
 * Chrome stays still; only content moves. Everything in the scaffold
 * slots — [topBar], the tab row, [bottomBar], the FAB — is rendered by
 * this host, outside the swiping content region and outside any
 * `NavDisplay` the caller hosts in [content] (the health pattern:
 * `SwipeRouteHost { MainNavigation(...) }`). A sibling switch therefore
 * updates the row's selected indicator and crossfades/slides the
 * content (per the destination's `SiblingPage()` metadata) while the
 * bars themselves are rendered once and never slide, shrink or
 * recompose as part of the page transition. The same holds one level
 * up: `MainNavigation` renders its `bottomBar` beside, not inside, its
 * `NavDisplay`, so an app bottom navigation bar over a sibling group
 * is still by construction.
 *
 * Gestures: the content region carries [swipeBetweenRoutes]; tapping a
 * tab and swiping are the same switch (both go through
 * `navigateToSibling`, which replaces the group's top entry instead of
 * pushing, so Back returns to the group's parent). Register every
 * sibling destination with `SiblingPage()` metadata so the route
 * transition is the directionless sibling crossfade.
 *
 * [showChrome] hides the top bar + tab row when the stack top is not a
 * group member (a detail/dialog pushed over a sibling, or the group's
 * parent) while keeping this host — and any [MainNavigation] inside
 * [content] — in the same place in the tree. [bottomBar] is not gated:
 * bottom navigation is app chrome, present over pushed destinations
 * exactly as the caller's own bar policy decides.
 */
@Composable
fun <T : NavKey> SwipeRouteHost(
    backStack: NavBackStack<T>,
    tabs: List<RouteTab<T>>,
    modifier: Modifier = Modifier,
    showChrome: (T) -> Boolean = { it in tabs.map { tab -> tab.route } },
    topBar: @Composable () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    floatingActionButton: @Composable (T) -> Unit = {},
    content: @Composable (T) -> Unit,
) {
    val current = backStack.last()
    val routes = tabs.map { it.route }
    val selectedIndex = routes.indexOf(current)
    Scaffold(
        modifier = modifier,
        topBar = {
            if (showChrome(current)) {
                Column(Modifier.fillMaxWidth()) {
                    topBar()
                    PrimaryTabRow(selectedTabIndex = selectedIndex.coerceAtLeast(0)) {
                        tabs.forEach { tab ->
                            Tab(
                                selected = tab.route == current,
                                onClick = { backStack.navigateToSibling(routes, tab.route) },
                                text = { Text(tab.label) },
                                icon = tab.icon,
                            )
                        }
                    }
                }
            }
        },
        bottomBar = bottomBar,
        floatingActionButton = { floatingActionButton(current) },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .swipeBetweenRoutes { offset ->
                    backStack.navigateToSiblingOffset(routes, offset)
                },
        ) { content(current) }
    }
}
