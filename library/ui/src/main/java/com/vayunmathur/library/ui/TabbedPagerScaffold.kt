package com.vayunmathur.library.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.library.util.BottomNavBar
import com.vayunmathur.library.util.BottomNavBarItem
import com.vayunmathur.library.util.LocalHostOwnsBottomInsets
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.NavKey
import kotlinx.coroutines.launch

/** One tab in a [TabbedPagerScaffold]: a label, an optional icon, and its page. */
data class PagerTab(
    val label: String,
    val icon: (@Composable () -> Unit)? = null,
    val content: @Composable () -> Unit,
)

/**
 * One tab in the route-backed [TabbedPagerScaffold]: a label, an optional icon,
 * and the [route] it selects. Unlike [PagerTab] it carries no content — the
 * destination's content is the caller's entry for [route] (see the route-backed
 * overload below).
 */
data class RouteTab<T : NavKey>(
    val route: T,
    val label: String,
    val icon: (@Composable () -> Unit)? = null,
)

/** How [TabbedPagerScaffold] presents its tabs. */
enum class TabStyle {
    /** A [BottomNavBar] at the bottom - the app-level "main tabs" case (music). */
    BottomNav,

    /** A [PrimaryTabRow] under the top bar - the in-screen tabs case. */
    PrimaryTabRow,
}

/**
 * A tab host that swipes: a set of [tabs] shown in a [HorizontalPager], kept in
 * sync with either a bottom navigation bar or a top tab row.
 *
 * Music and calendar had written out the same plumbing - a
 * [rememberCoroutineScope] used only to `animateScrollToPage`, the pager, and
 * the fiddly business of forwarding just the bottom inset so an inner page's own
 * top bar is not pushed down. That is all this owns; app-specific pagers (a
 * date-anchored calendar, say) stay hand-written.
 *
 * [leadingBottomBar] sits above the tab bar in [TabStyle.BottomNav] (music's
 * now-playing controls) and is the plain bottom bar in [TabStyle.PrimaryTabRow].
 * [floatingActionButton] is forwarded to the host scaffold in every style, for
 * pages whose primary action follows the selected page (health recipes).
 *
 * In [TabStyle.BottomNav] the tab bar itself is width-aware: on expanded
 * windows ([WindowWidthClass.Expanded] — large tablets, ChromeOS, desktop)
 * tabs move into a [NavigationRail] on the left and only [leadingBottomBar]
 * stays at the bottom, so tabbed apps get desktop chrome without touching
 * their own code. Compact and medium windows keep the bottom bar.
 *
 * **In-screen tabs only.** This pager overload keeps the selected page in
 * pager state, so it must only host tabs that live *inside* one screen
 * ([TabStyle.PrimaryTabRow], or a [TabStyle.BottomNav] grouping that is
 * genuinely one destination's sub-state). App-level bottom-nav tabs — the
 * major screens of an app — are navigation destinations, not pages: use the
 * route-backed overload below, where each tab is a route on a
 * [NavBackStack] and switching tabs resets the stack (SiblingPage
 * semantics), so back, deep links, and process restore see the real screen.
 */
@Composable
fun TabbedPagerScaffold(
    tabs: List<PagerTab>,
    modifier: Modifier = Modifier,
    pagerState: PagerState = rememberPagerState(pageCount = { tabs.size }),
    tabStyle: TabStyle = TabStyle.BottomNav,
    topBar: @Composable () -> Unit = {},
    leadingBottomBar: @Composable () -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val select: (Int) -> Unit = { index ->
        if (pagerState.currentPage != index) scope.launch { pagerState.animateScrollToPage(index) }
    }

    when (tabStyle) {
        TabStyle.BottomNav -> {
            if (isExpandedWidth()) {
                // Measured height of the leading bottom bar. When it renders
                // anything, this scaffold's bottom padding (bar height plus
                // navigationBars ∪ ime via the shared wrapper) already lifts
                // the pager by a keyboard height, so the pager must publish
                // host ownership — the same measured detection
                // MainNavigation's NavHostChrome uses — or a page's own
                // scaffold folds the IME a second time. An empty bar
                // measures zero and publishes nothing, so pages keep owning
                // the IME there. An outer host's ownership is preserved.
                var leadingBottomBarHeightPx by remember { mutableIntStateOf(0) }
                val outerOwnsBottomInsets = LocalHostOwnsBottomInsets.current
                Scaffold(
                    modifier = modifier,
                    topBar = topBar,
                    bottomBar = {
                        Box(Modifier.onSizeChanged { leadingBottomBarHeightPx = it.height }) {
                            leadingBottomBar()
                        }
                    },
                    floatingActionButton = floatingActionButton,
                ) { padding ->
                    // Do not forward the top padding: inner pages own their top
                    // bar and consume the status-bar inset themselves, so
                    // forwarding it here insets the status bar twice and leaves
                    // a dead band above the page (the compact branch below
                    // forwards only the bottom for the same reason). The top is
                    // consumed on the pager instead, as is the start the rail
                    // already covers, so a page's own scaffold does not inset
                    // for either again.
                    val direction = LocalLayoutDirection.current
                    val start = padding.calculateStartPadding(direction)
                    val end = padding.calculateEndPadding(direction)
                    val top = padding.calculateTopPadding()
                    val bottom = padding.calculateBottomPadding()
                    val hostOwnsBottomInsets =
                        outerOwnsBottomInsets || leadingBottomBarHeightPx > 0
                    CompositionLocalProvider(
                        LocalHostOwnsBottomInsets provides hostOwnsBottomInsets,
                    ) {
                        Row(
                            Modifier.padding(start = start, end = end, bottom = bottom),
                        ) {
                            NavigationRail(Modifier.fillMaxHeight()) {
                                tabs.forEachIndexed { index, tab ->
                                    NavigationRailItem(
                                        selected = pagerState.currentPage == index,
                                        onClick = { select(index) },
                                        icon = tab.icon ?: {},
                                        label = {
                                            Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        },
                                    )
                                }
                            }
                            HorizontalPager(
                                state = pagerState,
                                modifier =
                                    Modifier
                                        .weight(1f)
                                        .consumeWindowInsets(
                                            PaddingValues(start = start, top = top),
                                        ),
                            ) { page -> tabs[page].content() }
                        }
                    }
                }
            } else {
                Scaffold(
                    modifier = modifier,
                    topBar = topBar,
                    floatingActionButton = floatingActionButton,
                    bottomBar = {
                        Column(Modifier.fillMaxWidth()) {
                            leadingBottomBar()
                            BottomNavBar {
                                tabs.forEachIndexed { index, tab ->
                                    BottomNavBarItem(
                                        selected = pagerState.currentPage == index,
                                        onClick = { select(index) },
                                        icon = tab.icon ?: {},
                                        label = tab.label,
                                    )
                                }
                            }
                        }
                    },
                ) { padding ->
                    // Inner pages own their top bar and consume the top inset, so only
                    // the bottom space this scaffold's bars take is forwarded - adding
                    // the full padding here would inset the status bar twice. The
                    // forwarded space has to be consumed too: the bars already cover
                    // the navigation bar, so a page's own scaffold would otherwise
                    // inset for it again and leave a gap above the tab bar.
                    val bottom = padding.calculateBottomPadding()
                    // The BottomNavBar in this scaffold's bottomBar slot
                    // claims navigationBars ∪ ime itself, and `bottom`
                    // (that bar's measured height) already lifts the pager
                    // by a keyboard height. Publish host ownership so a
                    // page's own scaffold drops the same bottom instead
                    // of padding for the keyboard a second time.
                    CompositionLocalProvider(LocalHostOwnsBottomInsets provides true) {
                        HorizontalPager(
                            state = pagerState,
                            modifier =
                                Modifier
                                    .padding(bottom = bottom)
                                    .consumeWindowInsets(PaddingValues(bottom = bottom)),
                        ) { page -> tabs[page].content() }
                    }
                }
            }
        }

        TabStyle.PrimaryTabRow ->
            Scaffold(
                modifier = modifier,
                floatingActionButton = floatingActionButton,
                topBar = {
                    Column(Modifier.fillMaxWidth()) {
                        topBar()
                        if (tabs.isNotEmpty()) {
                            val selectedTab = pagerState.currentPage.coerceIn(0, tabs.lastIndex)
                            PrimaryTabRow(selectedTabIndex = selectedTab) {
                                tabs.forEachIndexed { index, tab ->
                                    Tab(
                                        selected = selectedTab == index,
                                        onClick = { select(index) },
                                        text = { Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        icon = tab.icon,
                                    )
                                }
                            }
                        }
                    }
                },
                bottomBar = leadingBottomBar,
            ) { padding ->
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.padding(padding),
                ) { page -> tabs[page].content() }
            }
    }
}

/**
 * Route-backed tab host for app-level bottom-nav tabs: the same chrome as the
 * [TabStyle.BottomNav] pager overload (a [BottomNavBar] on compact/medium
 * windows, a [NavigationRail] on expanded ones, with [leadingBottomBar] above
 * the bottom bar), but driven by a [NavBackStack] instead of a pager.
 *
 * Selecting a tab calls `backStack.reset(tab.route)` — SiblingPage semantics:
 * tabs are siblings, so switching replaces the stack rather than pushing, and
 * re-selecting the current tab is a no-op. Register each tab destination with
 * `SiblingPage()` metadata in `MainNavigation` so tab switches crossfade
 * instead of sliding like a push.
 *
 * There is deliberately no pager and no swipe: [content] is invoked with the
 * route on top of [backStack] and renders that destination. It composes with
 * `MainNavigation` entries either directly —
 * `content = { route -> when (route) { ... } }` — or by hosting the
 * `MainNavigation` for [backStack] inside the content slot (the calculator
 * rail pattern), in which case the routes registered for non-tab
 * destinations pushed over a tab simply render here with no tab selected.
 *
 * The parameter list mirrors the pager overload so migrations are mechanical:
 * a `PagerTab(label, icon) { Page() }` becomes a
 * `RouteTab(route, label, icon)` plus the page moving into [content] (or into
 * a `MainNavigation` entry for that route).
 *
 * Tab chrome is top-level chrome: the bottom bar (compact/medium) and the
 * rail (expanded) render only while the stack top is a tab route or
 * [loadingRoute]. A destination pushed over a tab — a detail, editor or
 * other list/detail second level — gets the full height with no main
 * navigation bar; navigating back to the tab restores it. [leadingBottomBar]
 * is not tab chrome (it is e.g. a now-playing bar) and always renders.
 */
@Composable
fun <T : NavKey> TabbedPagerScaffold(
    backStack: NavBackStack<T>,
    tabs: List<RouteTab<T>>,
    modifier: Modifier = Modifier,
    topBar: @Composable () -> Unit = {},
    leadingBottomBar: @Composable () -> Unit = {},
    loadingRoute: T? = null,
    loadingTabRoute: T? = null,
    content: @Composable (T) -> Unit,
) {
    val current = backStack.last()
    val effectiveSelected =
        if (loadingRoute != null && current == loadingRoute) {
            loadingTabRoute ?: tabs.firstOrNull()?.route
        } else {
            current
        }
    val select: (RouteTab<T>) -> Unit = { tab ->
        if (current != tab.route) backStack.reset(tab.route)
    }
    // Main navigation belongs to the top-level tabs (and to startup loading,
    // which stands in for one): a route pushed over a tab hides it.
    val showTabBar = current == loadingRoute || tabs.any { it.route == current }

    if (isExpandedWidth()) {
        // Same measured ownership publication as the pager overload's
        // expanded branch: a rendered leading bottom bar means this
        // scaffold's bottom padding already lifts the content by
        // navigationBars ∪ ime, so hosted pages must not fold it again.
        var leadingBottomBarHeightPx by remember { mutableIntStateOf(0) }
        val outerOwnsBottomInsets = LocalHostOwnsBottomInsets.current
        Scaffold(
            modifier = modifier,
            topBar = topBar,
            bottomBar = {
                Column(Modifier.fillMaxWidth()) {
                    Box(Modifier.onSizeChanged { leadingBottomBarHeightPx = it.height }) {
                        leadingBottomBar()
                    }
                    if (!showTabBar) {
                        // Same invisible inset claim as the compact branch:
                        // a pushed route's screen cannot read the IME (it is
                        // consumed inside this host), so the slot claims it
                        // and the scaffold padding lifts the screen.
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .windowInsetsPadding(
                                    WindowInsets.navigationBars.union(WindowInsets.ime),
                                ),
                        )
                    }
                }
            },
        ) { padding ->
            // Same expanded forwarding as the pager overload: the top is not
            // forwarded (inner pages own their top bar) and is consumed on
            // the content container together with the start the rail covers.
            val direction = LocalLayoutDirection.current
            val start = padding.calculateStartPadding(direction)
            val end = padding.calculateEndPadding(direction)
            val top = padding.calculateTopPadding()
            val bottom = padding.calculateBottomPadding()
            val hostOwnsBottomInsets =
                outerOwnsBottomInsets || leadingBottomBarHeightPx > 0 || !showTabBar
            CompositionLocalProvider(
                LocalHostOwnsBottomInsets provides hostOwnsBottomInsets,
            ) {
                Row(
                    Modifier.padding(start = start, end = end, bottom = bottom),
                ) {
                    if (showTabBar) {
                        NavigationRail(Modifier.fillMaxHeight()) {
                            tabs.forEach { tab ->
                                NavigationRailItem(
                                    selected = tab.route == effectiveSelected,
                                    onClick = { select(tab) },
                                    icon = tab.icon ?: {},
                                    label = { Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                )
                            }
                        }
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .consumeWindowInsets(
                                PaddingValues(start = start, top = top),
                            ),
                    ) { content(current) }
                }
            }
        }
    } else {
        Scaffold(
            modifier = modifier,
            topBar = topBar,
            bottomBar = {
                Column(Modifier.fillMaxWidth()) {
                    leadingBottomBar()
                    if (showTabBar) {
                        BottomNavBar {
                            tabs.forEach { tab ->
                                BottomNavBarItem(
                                    selected = tab.route == effectiveSelected,
                                    onClick = { select(tab) },
                                    icon = tab.icon ?: {},
                                    label = tab.label,
                                )
                            }
                        }
                    } else {
                        // No bar renders on a pushed route, but this slot
                        // must still claim navigationBars ∪ ime: the IME is
                        // consumed for everything inside this host's
                        // content, so a pushed screen cannot read it itself
                        // (its own bottomBar composer's windowInsetsPadding
                        // sees zero). An invisible spacer claiming the
                        // insets here makes the scaffold's bottom padding
                        // lift the whole pushed screen above the keyboard,
                        // exactly as the tab bar's own claim did.
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .windowInsetsPadding(
                                    WindowInsets.navigationBars.union(WindowInsets.ime),
                                ),
                        )
                    }
                }
            },
        ) { padding ->
            // Only the bottom inset is forwarded, as in the pager overload:
            // inner pages own their top bar and consume the top inset. The
            // bar (or the invisible inset spacer on a pushed route) above
            // claims the keyboard itself, so publish host ownership for
            // the same single-application reason as the pager branch.
            val bottom = padding.calculateBottomPadding()
            CompositionLocalProvider(LocalHostOwnsBottomInsets provides true) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(bottom = bottom)
                        .consumeWindowInsets(PaddingValues(bottom = bottom)),
                ) { content(current) }
            }
        }
    }
}

/**
 * A lightweight, non-swiping tab row - the "product tabs" look (travel). For swipeable page
 * hosting use [TabbedPagerScaffold].
 *
 * A [ButtonGroup] rather than a row of chips: the choices are one control, so they should read
 * as one object. The group also owns its own overflow menu, which is why this no longer needs
 * to scroll horizontally - a label that does not fit becomes a menu entry instead of scrolling
 * off the edge where it is easy to miss.
 */
@Composable
fun ChipTabRow(
    tabs: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    ButtonGroup(modifier = modifier.padding(horizontal = Spacing.lg)) {
        tabs.forEachIndexed { index, label ->
            toggleableItem(
                checked = selected == index,
                label = label,
                onCheckedChange = { onSelect(index) },
            )
        }
    }
}
