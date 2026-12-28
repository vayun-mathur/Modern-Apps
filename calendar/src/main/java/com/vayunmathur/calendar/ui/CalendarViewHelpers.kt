package com.vayunmathur.calendar.ui

import androidx.compose.ui.unit.dp
import com.vayunmathur.calendar.data.Calendar
import com.vayunmathur.calendar.data.Event
import com.vayunmathur.calendar.data.Instance
import com.vayunmathur.calendar.domain.yearQueryDayBounds
import com.vayunmathur.calendar.platform.CalendarViewModel
import com.vayunmathur.library.util.localeFirstDayOfWeek
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import java.util.Locale
import kotlin.time.Instant

internal fun firstDayOfWeekOffset(
    date: LocalDate,
    locale: Locale,
): Int {
    val firstDayOfWeek = localeFirstDayOfWeek(locale)
    return (date.dayOfWeek.isoDayNumber - firstDayOfWeek + 7) % 7
}

/**
 * The key that morphs one event's title into the title on its detail screen, or null when this copy
 * is not the one the morph should start from.
 *
 * Keyed on the instance rather than the event: every occurrence of a repeating event is on screen at
 * once in a month, and they all share an event id. Keyed only on the day the occurrence starts,
 * because an event spanning days is drawn once per day it covers - and the week and month pagers keep
 * the neighbouring pages composed, so those copies are live too. One key, one origin.
 */
internal fun eventTitleMorphKey(
    instance: Instance,
    date: LocalDate,
): String? = if (date == instance.startDateTime.date) "calendar-event-title-${instance.id}" else null

internal fun LocalDate.atEndOfDayIn(currentSystemDefault: TimeZone): Instant =
    this.plus(DatePeriod(days = 1)).atStartOfDayIn(currentSystemDefault)

/**
 * Provider query bounds covering [startDay]..[endDay] inclusive for both local-zone timed events
 * and UTC-midnight all-day events (including zero-duration all-day events west of UTC, where
 * local midnight falls after UTC midnight). Callers still filter returned rows by `spanDays`.
 */
internal fun instanceQueryRange(
    startDay: LocalDate,
    endDay: LocalDate,
    zone: TimeZone = TimeZone.currentSystemDefault(),
): Pair<Instant, Instant> {
    val start = minOf(startDay.atStartOfDayIn(zone), startDay.atStartOfDayIn(TimeZone.UTC))
    val end = maxOf(endDay.atEndOfDayIn(zone), endDay.atEndOfDayIn(TimeZone.UTC))
    return start to end
}

/**
 * Provider query bounds covering all of [year] (`Jan 1`..`Dec 31`) with a +/-1-month buffer
 * (`Dec 1` of `year - 1` through `Jan 31` of `year + 1`) for smooth Year view paging.
 */
internal fun yearInstanceQueryRange(
    year: Int,
    zone: TimeZone = TimeZone.currentSystemDefault(),
): Pair<Instant, Instant> {
    val (startDay, endDay) = yearQueryDayBounds(year)
    return instanceQueryRange(startDay, endDay, zone)
}

/** Width of the hour-label gutter down the left of the day/week grid. */
internal val HourGutterWidth = 56.dp

/**
 * First workday of the locale week containing [date]. The week boundaries come from
 * [localeFirstDayOfWeek]; Saturday and Sunday are then skipped, so a Sunday-first locale
 * shows the coming Monday–Friday instead of the previous week (and a Saturday-first
 * locale starts on Monday too). Monday–Friday is consecutive in every locale week.
 */
internal fun workWeekStart(
    date: LocalDate,
    locale: Locale,
): LocalDate {
    val weekStart = date.minus(DatePeriod(days = firstDayOfWeekOffset(date, locale)))
    val shift =
        when (weekStart.dayOfWeek.isoDayNumber) {
            6 -> 2 // Saturday -> Monday
            7 -> 1 // Sunday -> Monday
            else -> 0
        }
    return weekStart.plus(DatePeriod(days = shift))
}

/**
 * The first visible day of a pager page: the week's start day for week layouts (not the
 * anchor-derived page start, which can sit mid-week), the day itself for the day layout.
 * Idempotent, so mapping a reported day back to a page is stable.
 */
internal fun weekStartForLayout(
    pageStartDate: LocalDate,
    layout: CalendarViewModel.CalendarLayout,
    locale: Locale,
): LocalDate =
    when (layout) {
        CalendarViewModel.CalendarLayout.Day -> pageStartDate
        CalendarViewModel.CalendarLayout.WorkWeek,
        CalendarViewModel.CalendarLayout.WorkWeekSummary,
        CalendarViewModel.CalendarLayout.WorkWeekCompact,
        -> workWeekStart(pageStartDate, locale)
        else -> pageStartDate.minus(DatePeriod(days = firstDayOfWeekOffset(pageStartDate, locale)))
    }

/**
 * Display title for [instance], preferring the full [event] once loaded and falling back to
 * the provider instance title while the background full event scan is still running.
 */
internal fun resolveInstanceTitle(
    instance: Instance,
    event: Event?,
): String = event?.title ?: instance.eventTitle

/**
 * Display color ARGB for [instance]: prefers the full [event]'s color/calendar color when loaded
 * (keeping preview instances with `color = 0` accurate), and falls back to the instance's own
 * provider `DISPLAY_COLOR` or calendar color while full events are still loading.
 */
internal fun resolveInstanceColor(
    instance: Instance,
    event: Event?,
    calendars: Map<Long, Calendar>,
): Int =
    when {
        event != null -> event.color ?: calendars[event.calendarID]?.color ?: FALLBACK_EVENT_COLOR
        instance.color != 0 -> instance.color
        else -> instance.calendarID?.let { calendars[it]?.color } ?: FALLBACK_EVENT_COLOR
    }

private const val FALLBACK_EVENT_COLOR = 0xFF808080.toInt()
