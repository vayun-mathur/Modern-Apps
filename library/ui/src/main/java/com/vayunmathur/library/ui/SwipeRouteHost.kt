package com.vayunmathur.library.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.util.LocalHostOwnsBottomInsets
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
 *
 * Bottom-inset ownership: when [bottomBar] renders a bar (measured, the
 * NavHostChrome detection) or the caller passes
 * [bottomBarOwnsInsets] = true, this host publishes
 * `LocalHostOwnsBottomInsets` around [content]. Its scaffold's bottom
 * padding — bar height plus `navigationBars ∪ ime` from the shared
 * wrapper — already lifts the content by a keyboard height, so a hosted
 * screen's own scaffold (or a nested `MainNavigation`, which preserves
 * an outer host's ownership) must drop the same bottom instead of
 * folding the IME a second time. With no bar rendered, nothing is
 * published and hosted screens keep owning the IME themselves. An outer
 * host's ownership is preserved either way.
 */
@Composable
fun <T : NavKey> SwipeRouteHost(
    backStack: NavBackStack<T>,
    tabs: List<RouteTab<T>>,
    modifier: Modifier = Modifier,
    loadingRoute: T? = null,
    loadingTabRoute: T? = null,
    showChrome: (T) -> Boolean = { it == loadingRoute || it in tabs.map { tab -> tab.route } },
    topBar: @Composable () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    floatingActionButton: @Composable (T) -> Unit = {},
    /**
     * True when [bottomBar] itself claims `navigationBars ∪ ime` even
     * though it may not be measured yet (the NavHostChrome seam on
     * `MainNavigation`). A rendered bar is detected automatically;
     * pass this only to force ownership before the bar's first layout
     * or for a bar that claims insets without measuring a height.
     */
    bottomBarOwnsInsets: Boolean = false,
    content: @Composable (T) -> Unit,
) {
    val current = backStack.last()
    val routes = tabs.map { it.route }
    val effectiveSelected =
        if (loadingRoute != null && current == loadingRoute) {
            loadingTabRoute ?: routes.firstOrNull()
        } else {
            current
        }
    val selectedIndex = routes.indexOf(effectiveSelected)
    var bottomBarHeightPx by remember { mutableIntStateOf(0) }
    val hostOwnsBottomInsets =
        LocalHostOwnsBottomInsets.current ||
            bottomBarOwnsInsets ||
            bottomBarHeightPx > 0
    val showTopChrome = showChrome(current)
    Scaffold(
        modifier = modifier,
        topBar = {
            if (showTopChrome) {
                Column(Modifier.fillMaxWidth()) {
                    topBar()
                    if (tabs.isNotEmpty()) {
                        PrimaryTabRow(selectedTabIndex = selectedIndex.coerceIn(0, tabs.lastIndex)) {
                            tabs.forEach { tab ->
                                Tab(
                                    selected = tab.route == effectiveSelected,
                                    onClick = { backStack.navigateToSibling(routes, tab.route) },
                                    text = { Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    icon = tab.icon,
                                )
                            }
                        }
                    }
                }
            }
        },
        bottomBar = {
            Box(Modifier.onSizeChanged { bottomBarHeightPx = it.height }) {
                bottomBar()
            }
        },
        floatingActionButton = { floatingActionButton(current) },
    ) { padding ->
        // Only forward the top padding when this host actually rendered its top
        // bar + tab row. When `showChrome(current)` is false, the inner page
        // owns its own top bar and consumes the status-bar inset itself —
        // forwarding `padding.top` here (which M3 sets to `statusBars.top` for
        // an empty topBar) would inset the status bar twice and leave a dead
        // band above the page (same rule as `TabbedPagerScaffold`).
        val direction = LocalLayoutDirection.current
        val start = padding.calculateStartPadding(direction)
        val end = padding.calculateEndPadding(direction)
        val top = if (showTopChrome) padding.calculateTopPadding() else 0.dp
        val bottom = padding.calculateBottomPadding()
        val appliedPadding = PaddingValues(start = start, top = top, end = end, bottom = bottom)
        CompositionLocalProvider(
            LocalHostOwnsBottomInsets provides hostOwnsBottomInsets,
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(appliedPadding)
                    .consumeWindowInsets(appliedPadding)
                    .swipeBetweenRoutes { offset ->
                        backStack.navigateToSiblingOffset(routes, offset)
                    },
            ) { content(current) }
        }
    }
}
