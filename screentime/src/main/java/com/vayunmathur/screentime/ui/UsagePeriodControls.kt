package com.vayunmathur.screentime.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconCalendar
import com.vayunmathur.library.ui.IconTimer
import com.vayunmathur.library.ui.IconToday
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.BottomNavBar
import com.vayunmathur.library.util.BottomNavBarItem
import com.vayunmathur.screentime.R
import com.vayunmathur.screentime.platform.UsageHistoryData
import com.vayunmathur.screentime.platform.UsagePeriod
import java.time.LocalDate
import java.time.temporal.ChronoUnit

internal const val USAGE_DATE_PAGER_TAG = "usage_date_pager"

private const val DAY_PAGE_COUNT = 180
private const val WEEK_PAGE_COUNT = 52
private const val DAYS_PER_WEEK = 7L

/**
 * Bottom navigation bar switching the dashboard between its Week and Day spans.
 *
 * Rendered in the scaffold `bottomBar` slot on the dashboard, details, and
 * loading screens (a [BottomNavBar], so it rides above the keyboard and claims
 * the navigation-bar inset itself). On compact and medium windows this is the
 * bottom bar; the scaffold keeps it full-width on expanded windows too, next to
 * the side-by-side content.
 *
 * When [onOpenLimits] is supplied (MAOS installs, where limits can pause
 * apps), a third Limits item follows Day; [limitsSelected] marks it on the
 * Limits screen itself. Non-MAOS installs never see the item.
 */
@Composable
internal fun PeriodBottomBar(
    period: UsagePeriod,
    onSetPeriod: (UsagePeriod) -> Unit,
    onOpenLimits: (() -> Unit)? = null,
    limitsSelected: Boolean = false,
) {
    BottomNavBar {
        BottomNavBarItem(
            selected = !limitsSelected && period == UsagePeriod.Week,
            onClick = { onSetPeriod(UsagePeriod.Week) },
            icon = { IconCalendar() },
            label = stringResource(R.string.period_week),
        )
        BottomNavBarItem(
            selected = !limitsSelected && period == UsagePeriod.Day,
            onClick = { onSetPeriod(UsagePeriod.Day) },
            icon = { IconToday() },
            label = stringResource(R.string.period_day),
        )
        if (onOpenLimits != null) {
            BottomNavBarItem(
                selected = limitsSelected,
                onClick = onOpenLimits,
                icon = { IconTimer() },
                label = stringResource(R.string.period_limits),
            )
        }
    }
}

/**
 * Horizontal pager over past days/weeks, replacing the old arrow steppers.
 *
 * The last page is today; swiping right walks back one day (Day period) or one
 * week (Week period) at a time — 180 days / 52 weeks of history, matching how
 * far usage stats are usefully retained. Pages are keyed by the period, so
 * switching Week/Day on the bottom bar resets the pager to today. When a page
 * settles, [onAnchorSelected] points the ViewModel at that date (which also
 * drives the app list under the card); external anchor changes (details
 * stepping, process restore) scroll the pager to match. [historyFor] supplies
 * the cached series per date and [onEnsurePage] loads a page on first display.
 */
@Composable
internal fun UsageDatePager(
    period: UsagePeriod,
    anchorDate: LocalDate,
    historyFor: (LocalDate) -> UsageHistoryData?,
    onEnsurePage: (LocalDate) -> Unit,
    onAnchorSelected: (LocalDate) -> Unit,
    content: @Composable (date: LocalDate, data: UsageHistoryData?) -> Unit,
) {
    val stepDays = if (period == UsagePeriod.Day) 1L else DAYS_PER_WEEK
    val pageCount = if (period == UsagePeriod.Day) DAY_PAGE_COUNT else WEEK_PAGE_COUNT
    val lastIndex = pageCount - 1
    val today = LocalDate.now()
    // Pages are anchored at range starts (the day itself, or the week's Monday),
    // so a mid-week anchor date lands on its own week's page, not a neighbour's.
    val latestRangeStart = rangeStart(period, today)

    fun anchorForPage(page: Int): LocalDate = latestRangeStart.minusDays((lastIndex - page) * stepDays)

    fun pageForAnchor(date: LocalDate): Int {
        val stepsBack =
            (ChronoUnit.DAYS.between(rangeStart(period, date), latestRangeStart) / stepDays).toInt()
        return (lastIndex - stepsBack).coerceIn(0, lastIndex)
    }

    fun sameRange(
        a: LocalDate,
        b: LocalDate,
    ): Boolean = isSameRange(period, a, b)

    val pagerState =
        key(period) {
            rememberPagerState(initialPage = pageForAnchor(anchorDate), pageCount = { pageCount })
        }

    LaunchedEffect(pagerState.settledPage) {
        val settled = anchorForPage(pagerState.settledPage)
        if (!sameRange(settled, anchorDate)) {
            onAnchorSelected(settled)
        }
    }
    LaunchedEffect(anchorDate) {
        val target = pageForAnchor(anchorDate)
        if (target != pagerState.settledPage && !pagerState.isScrollInProgress) {
            pagerState.scrollToPage(target)
        }
    }

    HorizontalPager(state = pagerState, modifier = Modifier.fillMaxWidth().testTag(USAGE_DATE_PAGER_TAG)) { page ->
        val date = anchorForPage(page)
        LaunchedEffect(date) { onEnsurePage(date) }
        content(date, historyFor(date))
    }
}

/** First date of the range containing [date]: the date itself (Day) or its Monday (Week). */
internal fun rangeStart(
    period: UsagePeriod,
    date: LocalDate,
): LocalDate = if (period == UsagePeriod.Day) date else weekStart(date)

/** True when [a] and [b] fall in the same day (Day period) or week (Week period). */
internal fun isSameRange(
    period: UsagePeriod,
    a: LocalDate,
    b: LocalDate,
): Boolean = rangeStart(period, a) == rangeStart(period, b)

/** Centered date-range caption (with a "Today" eyebrow on the current day); swipe the card to move. */
@Composable
internal fun RangeLabel(
    period: UsagePeriod,
    anchor: LocalDate,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (period == UsagePeriod.Day && anchor == LocalDate.now()) {
            Text(
                text = stringResource(R.string.range_today),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = rangeLabel(period, anchor),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
