package com.vayunmathur.clock.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.pager.HorizontalPager
import androidx.wear.compose.foundation.pager.PagerDefaults
import androidx.wear.compose.foundation.pager.PagerState
import androidx.wear.compose.material.HorizontalPageIndicator
import androidx.wear.compose.material.PageIndicatorState
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.TimeText
import com.vayunmathur.clock.data.WearClockStore
import kotlinx.coroutines.launch

/**
 * Root of the watch Clock: the swipeable top-level [WearClockPage]s.
 *
 * Wear-generation note: this repo's wear UI is Wear Compose Material 1
 * (`androidx.wear.compose.material` 1.7.0-alpha05, in the shell, every
 * wear screen, and the version catalog); Material 3 wear
 * (`androidx.wear.compose.material3`) is not on the classpath anywhere,
 * so the Material 3 paging hierarchy is realised with its Material 1
 * equivalents, in one generation only:
 * - `AppScaffold` -> the `WearShellActivity` Material [Scaffold] host
 *   (this pager host adds its own [Scaffold] inside it, the contacts
 *   wear pattern);
 * - `HorizontalPagerScaffold` -> that [Scaffold]'s `timeText` +
 *   `pageIndicator` slots ([TimeText], [HorizontalPageIndicator]);
 * - `HorizontalPager(flingBehavior = PagerScaffoldDefaults.…)` ->
 *   foundation `HorizontalPager` with
 *   [PagerDefaults.snapFlingBehavior];
 * - `AnimatedPage` -> no Material 1 equivalent; the foundation pager
 *   composes pages directly;
 * - `ScreenScaffold` per page -> each page receives [pageContentPadding]
 *   and passes it into its own `TransformingLazyColumn`, with a separate
 *   `rememberTransformingLazyColumnState` inside each page scope.
 *
 * [pagerState] is hoisted by the activity, so swiping away to a pushed
 * detail route and back returns to the same page. All pages stay
 * composed (`beyondViewportPageCount` covers the whole set), so each
 * page keeps its scroll and UI state across swipes; stopwatch/timers
 * keep running from the persisted store regardless.
 */
@Composable
fun WearPagerScreen(
    store: WearClockStore,
    pagerState: PagerState,
    onOpenAlarm: (Long) -> Unit,
) {
    val scope = rememberCoroutineScope()
    WearPagerContent(pagerState = pagerState) { page, contentPadding ->
        when (page) {
            WearClockPage.HOME ->
                WearHomeScreen(
                    contentPadding = contentPadding,
                    onOpenPage = { target ->
                        scope.launch {
                            pagerState.animateScrollToPage(WearClockPage.indexOf(target))
                        }
                    },
                )
            WearClockPage.WORLD ->
                WearWorldClockScreen(
                    store = store,
                    contentPadding = contentPadding,
                )
            WearClockPage.ALARMS ->
                WearAlarmsScreen(
                    store = store,
                    contentPadding = contentPadding,
                    onOpenAlarm = onOpenAlarm,
                )
            WearClockPage.TIMERS ->
                WearTimersScreen(
                    store = store,
                    contentPadding = contentPadding,
                )
            WearClockPage.STOPWATCH ->
                WearStopwatchScreen(
                    store = store,
                    contentPadding = contentPadding,
                )
        }
    }
}

/** Content padding a page's list receives: room for the [TimeText] at the top. */
private val pageContentPadding = PaddingValues(top = 24.dp, bottom = 24.dp)

/**
 * Stateless pager host behind [WearPagerScreen]: scaffold + indicator +
 * pager, with the page body supplied by the caller, so Compose previews
 * (src/screenshotTest) render the pager chrome over fixture pages.
 */
@Composable
internal fun WearPagerContent(
    pagerState: PagerState,
    pageContent: @Composable (WearClockPage, PaddingValues) -> Unit,
) {
    val indicatorState = remember(pagerState) { WearPagerIndicatorState(pagerState) }
    Scaffold(
        timeText = { TimeText() },
        pageIndicator = { HorizontalPageIndicator(pageIndicatorState = indicatorState) },
    ) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            flingBehavior = PagerDefaults.snapFlingBehavior(state = pagerState),
            beyondViewportPageCount = WearClockPage.entries.size,
        ) { index ->
            pageContent(WearClockPage.fromIndex(index), pageContentPadding)
        }
    }
}

/** Adapts the foundation [PagerState] to Material 1's [PageIndicatorState]. */
private class WearPagerIndicatorState(
    private val pagerState: PagerState,
) : PageIndicatorState {
    override val selectedPage: Int get() = pagerState.currentPage
    override val pageOffset: Float get() = pagerState.currentPageOffsetFraction
    override val pageCount: Int get() = pagerState.pageCount
}
