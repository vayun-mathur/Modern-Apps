@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.vayunmathur.library.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Extra bottom `contentPadding` a list scaffold adds when a floating
 * action button floats over its list: FAB height plus the margins
 * around it, so the last row can scroll clear of the button instead of
 * resting under it. The value logviewer's list established
 * (`FAB_CLEARANCE = 88.dp` there) — one shared constant so every list
 * scaffold clears the same button the same way.
 */
internal val FabClearance: Dp = 88.dp

/** List bottom padding: the scaffold's own bottom plus [FabClearance] when a FAB is present. */
internal fun listBottomPadding(scaffoldBottom: Dp, hasFab: Boolean): Dp =
    scaffoldBottom + if (hasFab) FabClearance else 0.dp

/**
 * A scaffold whose body is a single lazily-composed list.
 *
 * Collapses the `Scaffold { pad -> LazyColumn(contentPadding = ...) { ... } }`
 * combo every list screen was writing by hand, and owns the one detail those
 * copies kept getting wrong: the [LazyColumn]'s `contentPadding` is the
 * scaffold's own [PaddingValues] on *all four sides* (mirroring [DetailScaffold]'s
 * `DetailList`), so items scroll clear of the bars and nothing double-insets or
 * drops the bottom inset. Only a symmetric [horizontalPadding] is folded onto the
 * forwarded start/end; the top and bottom are always exactly the scaffold's.
 *
 * The caller supplies the chrome the list needs: an add-style [floatingActionButton]
 * and a swappable [topBar] - e.g. the normal-vs-selection top bar a multi-select
 * screen toggles between (see `SelectionMode.kt` for that pattern). For the common
 * case a plain bar is enough, pass [title] and/or [actions] and the scaffold builds
 * the [TopAppBar] for you; with neither, and no [topBar], no bar is drawn. Everything
 * else matches the shared [Scaffold] wrapper (same param names/types) so it stays a
 * drop-in replacement.
 *
 * When [floatingActionButton] renders anything (measured, so a FAB that
 * only appears for some states counts only while it is on screen), the
 * list's bottom `contentPadding` grows by [FabClearance] so the last
 * row scrolls clear of the button. Screens must not add their own
 * trailing spacer for the same button — that double-counts the
 * clearance as an always-visible gap.
 *
 * [expandedWidthPadding] is extra horizontal padding applied on top of
 * [horizontalPadding] only on expanded widths - the two-pane tablet/foldable
 * case - so list panes gain the wider gutter there while phone layouts keep
 * exactly the [horizontalPadding] they pass today. It defaults to the adaptive
 * [paneContentMargin], which is [Spacing.lg] on compact widths; callers that
 * already pass their own margin (e.g. 16.dp) can pass [Spacing.lg] explicitly
 * to stay fixed, or `0.dp` to opt out entirely.
 *
 * [isRefreshing]/[onRefresh] drive the scaffold's pull-to-refresh indicator
 * over the list (the scaffold's bars stay); see [AppScaffold].
 *
 * [overlay] is drawn on top of the list in a [Box] exactly the list's size,
 * for chrome that must track the viewport itself - e.g. a fast-scroller whose
 * travel should run along the list, not the whole screen.
 *
 * [search] renders the shared search field AS the top bar's title slot
 * (see [ScaffoldSearch]), with [navigationIcon]/[actions] around it; while
 * it is supplied the [title] text and any custom [topBar] are not used.
 * Screens whose bar swaps for a selection bar pass `search = null` while
 * selecting and supply that bar through [topBar].
 */
@Composable
fun LazyListScaffold(
    modifier: Modifier = Modifier,
    topBar: (@Composable () -> Unit)? = null,
    title: String = "",
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    scrollBehavior: TopAppBarScrollBehavior? = null,
    bottomBar: @Composable () -> Unit = {},
    snackbarHost: (@Composable () -> Unit)? = null,
    floatingActionButton: @Composable () -> Unit = {},
    floatingActionButtonPosition: FabPosition = FabPosition.End,
    state: LazyListState = rememberLazyListState(),
    horizontalPadding: Dp = 0.dp,
    expandedWidthPadding: Dp = paneContentMargin(),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    containerColor: Color = MaterialTheme.colorScheme.background,
    overlay: @Composable BoxScope.() -> Unit = {},
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    refreshEnabled: Boolean = true,
    search: ScaffoldSearch? = null,
    content: LazyListScope.() -> Unit,
) {
    val behavior = scrollBehavior ?: appBarScrollBehavior()
    // Search owns the bar: while [search] is supplied the scaffold builds the
    // bar itself with the field in its title slot. Otherwise a custom
    // [topBar] (when supplied) wins over the plain bar the scaffold builds
    // from [title]/[actions]. When none of those are given, no bar is drawn
    // (the historical default).
    val searchBar: (@Composable () -> Unit)? = if (search == null) null else {
        @Composable {
            TopAppBar(
                title = {
                    CommonSearchBar(
                        value = search.query,
                        onValueChange = search.onQueryChange,
                        placeholder = search.placeholder,
                        modifier = search.modifier,
                        onSearch = search.onSearch,
                        padding = PaddingValues(0.dp),
                    )
                },
                navigationIcon = navigationIcon ?: {},
                actions = actions ?: {},
                scrollBehavior = behavior,
            )
        }
    }
    val plainBar: (@Composable () -> Unit)? =
        if (actions == null && title.isEmpty() && navigationIcon == null) null else {
            @Composable {
                TopAppBar(
                    title = {
                        Text(
                            title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { heading() },
                        )
                    },
                    navigationIcon = navigationIcon ?: {},
                    actions = actions ?: {},
                    scrollBehavior = behavior,
                )
            }
        }
    val resolvedTopBar: @Composable () -> Unit =
        searchBar ?: topBar ?: plainBar ?: @Composable {}
    // Measured FAB height: the slot's default renders nothing, and a
    // state-gated FAB (health's menu, notes' create button) renders only
    // sometimes — either way a zero measurement means no clearance.
    var fabHeightPx by remember { mutableIntStateOf(0) }
    Scaffold(
    modifier.nestedScroll(behavior.nestedScrollConnection),
    resolvedTopBar,
    bottomBar,
    snackbarHost,
    { Box(Modifier.onSizeChanged { fabHeightPx = it.height }) { floatingActionButton() } },
    floatingActionButtonPosition,
    containerColor,
) { pad ->
  ScaffoldRefreshBox(isRefreshing = isRefreshing, onRefresh = onRefresh, refreshEnabled = refreshEnabled, padding = pad) { refreshPad ->
    val dir = LocalLayoutDirection.current
    // Only the width class above compact adds padding; on phones this is
    // exactly [horizontalPadding], unchanged from before.
    val extra = (expandedWidthPadding - Spacing.lg).coerceAtLeast(0.dp)
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = state,
            contentPadding = PaddingValues(
                start = pad.calculateStartPadding(dir) + horizontalPadding + extra,
                end = pad.calculateEndPadding(dir) + horizontalPadding + extra,
                top = pad.calculateTopPadding(),
                bottom = listBottomPadding(pad.calculateBottomPadding(), fabHeightPx > 0),
            ),
            verticalArrangement = verticalArrangement,
            content = content,
        )
        overlay()
    }
  }
}
}
