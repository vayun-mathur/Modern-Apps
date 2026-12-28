package com.vayunmathur.calendar.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vayunmathur.calendar.data.Calendar
import com.vayunmathur.calendar.data.Event
import com.vayunmathur.calendar.data.Instance
import com.vayunmathur.calendar.domain.YearEventSpan
import com.vayunmathur.calendar.domain.buildYearDayColorMap
import com.vayunmathur.calendar.domain.computeYearGrid
import com.vayunmathur.calendar.domain.orderedWeekDays
import com.vayunmathur.calendar.domain.targetDateForMonthTap
import com.vayunmathur.calendar.domain.yearDateClamped
import com.vayunmathur.library.util.DateNameStyle
import com.vayunmathur.library.util.localeFirstDayOfWeek
import com.vayunmathur.library.util.localizedDayOfWeekNames
import com.vayunmathur.library.util.localizedMonthNames
import kotlinx.coroutines.flow.drop
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.number
import kotlin.time.Instant

private const val YEAR_PAGER_CENTER = 5000
private const val YEAR_PAGER_COUNT = 10000
private val YEAR_WIDE_MIN_WIDTH = 600.dp
private val PHONE_MIN_ROW_HEIGHT = 160.dp
private val WIDE_MIN_ROW_HEIGHT = 180.dp
private val FAB_BOTTOM_CLEARANCE = 76.dp

/**
 * Responsive Year view with horizontal year paging (`HorizontalPager`), rendering 12
 * [YearMiniMonthCard] grids in 3 columns x 4 rows on phones and 4 columns x 3 rows on
 * wide panes (`>= 600dp`), with per-calendar colored event dots on busy days.
 */
@Composable
fun CalendarYearView(
    context: Context,
    events: List<Event>,
    calendars: Map<Long, Calendar>,
    calendarVisibility: Map<Long, Boolean>,
    today: LocalDate,
    dateViewing: LocalDate,
    loadInstances: suspend (Instant, Instant) -> List<Instance>,
    onMonthClick: (LocalDate) -> Unit,
    onDateViewingChanged: (LocalDate) -> Unit,
    /**
     * Pre-resolved instances for previews, bypassing [loadInstances].
     */
    previewInstances: List<Instance>? = null,
) {
    val anchorYear = today.year
    val initialPage =
        remember {
            (YEAR_PAGER_CENTER + (dateViewing.year - anchorYear)).coerceIn(0, YEAR_PAGER_COUNT - 1)
        }
    val pagerState = rememberPagerState(initialPage = initialPage) { YEAR_PAGER_COUNT }
    var programmaticScroll by remember { mutableStateOf(false) }
    val latestDateViewing by rememberUpdatedState(dateViewing)

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }
            .drop(1)
            .collect { page ->
                if (programmaticScroll) return@collect
                val targetYear = anchorYear + (page - YEAR_PAGER_CENTER)
                val updated = yearDateClamped(latestDateViewing, targetYear)
                if (updated != latestDateViewing) {
                    onDateViewingChanged(updated)
                }
            }
    }

    LaunchedEffect(dateViewing.year) {
        if (!pagerState.isScrollInProgress) {
            val targetPage =
                (YEAR_PAGER_CENTER + (dateViewing.year - anchorYear)).coerceIn(0, YEAR_PAGER_COUNT - 1)
            if (pagerState.currentPage != targetPage) {
                programmaticScroll = true
                try {
                    pagerState.scrollToPage(targetPage)
                } finally {
                    programmaticScroll = false
                }
            }
        }
    }

    HorizontalPager(
        state = pagerState,
        modifier = Modifier.fillMaxSize(),
        beyondViewportPageCount = 1,
    ) { page ->
        val year = anchorYear + (page - YEAR_PAGER_CENTER)
        val locale = context.resources.configuration.locales[0]
        val firstDayOfWeek = DayOfWeek(localeFirstDayOfWeek(locale))
        val monthGrids = remember(year, firstDayOfWeek) { computeYearGrid(year, firstDayOfWeek) }
        val monthNames = remember(locale) { localizedMonthNames(DateNameStyle.FULL, locale) }
        val weekdayLabels =
            remember(locale, firstDayOfWeek) {
                val narrow = localizedDayOfWeekNames(DateNameStyle.NARROW, locale)
                orderedWeekDays(firstDayOfWeek).map { narrow[it.isoDayNumber - 1] }
            }

        val eventsById =
            remember(events) {
                events.mapNotNull { ev -> ev.id?.let { id -> id to ev } }.toMap()
            }
        val loadedInstances by produceState(emptyList<Instance>(), events, calendarVisibility, year) {
            val (queryStart, queryEnd) = yearInstanceQueryRange(year)
            value = loadInstances(queryStart, queryEnd)
        }
        val yearInstances = previewInstances ?: loadedInstances
        val dayColors =
            remember(year, yearInstances, eventsById, calendars) {
                val spans =
                    yearInstances.map { instance ->
                        YearEventSpan(
                            days = instance.spanDays,
                            colorArgb = resolveInstanceColor(instance, eventsById[instance.eventID], calendars),
                        )
                    }
                buildYearDayColorMap(year, spans)
            }

        BoxWithConstraints(Modifier.fillMaxSize()) {
            val isWide = maxWidth >= YEAR_WIDE_MIN_WIDTH
            val columns = if (isWide) 4 else 3
            val rows = if (isWide) 3 else 4
            val horizontalPad = if (isWide) 12.dp else 8.dp
            val topPad = if (isWide) 10.dp else 6.dp
            val bottomPad = if (isWide) 12.dp else FAB_BOTTOM_CLEARANCE
            val gap = if (isWide) 10.dp else 6.dp
            val minRowHeight = if (isWide) WIDE_MIN_ROW_HEIGHT else PHONE_MIN_ROW_HEIGHT
            val availableHeight =
                (maxHeight - topPad - bottomPad - gap * (rows - 1)).coerceAtLeast(0.dp)
            val rowHeight = maxOf(availableHeight / rows, minRowHeight)

            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(
                            start = horizontalPad,
                            top = topPad,
                            end = horizontalPad,
                            bottom = bottomPad,
                        ),
                verticalArrangement = Arrangement.spacedBy(gap),
            ) {
                monthGrids.chunked(columns).forEach { monthRow ->
                    Row(
                        modifier = Modifier.fillMaxWidth().height(rowHeight),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        monthRow.forEach { grid ->
                            val monthName = monthNames[grid.month.number - 1]
                            YearMiniMonthCard(
                                grid = grid,
                                monthName = monthName,
                                weekdayLabels = weekdayLabels,
                                dayColors = dayColors,
                                today = today,
                                selectedDate = dateViewing,
                                onClick = {
                                    onMonthClick(targetDateForMonthTap(year, grid.month, today))
                                },
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                        }
                    }
                }
            }
        }
    }
}
