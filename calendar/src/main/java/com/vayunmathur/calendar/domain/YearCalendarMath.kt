package com.vayunmathur.calendar.domain

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/** Maximum number of distinct calendar color dots rendered beneath a single day cell. */
const val MAX_YEAR_DAY_DOT_COLORS = 3

private const val DAYS_PER_WEEK = 7
private const val WEEKS_PER_MINI_MONTH = 6
private const val CELLS_PER_MINI_MONTH = DAYS_PER_WEEK * WEEKS_PER_MINI_MONTH

/**
 * Pure grid model for one mini-month inside the Year view.
 *
 * [weeks] always contains 6 rows of 7 slots so every mini-month card aligns evenly in a
 * 3x4 or 4x3 layout; slots outside [month] are `null` (leading/trailing blanks).
 */
data class YearMiniMonthGrid(
    val year: Int,
    val month: Month,
    val weeks: List<List<LocalDate?>>,
)

/**
 * Pure domain projection of an event occurrence for year-view day color aggregation.
 */
data class YearEventSpan(
    val days: List<LocalDate>,
    val colorArgb: Int,
)

/**
 * Returns the 7 days of the week starting from [firstDayOfWeek] in display order.
 */
fun orderedWeekDays(firstDayOfWeek: DayOfWeek): List<DayOfWeek> =
    List(DAYS_PER_WEEK) { offset ->
        val iso = (firstDayOfWeek.isoDayNumber - 1 + offset) % DAYS_PER_WEEK + 1
        DayOfWeek(iso)
    }

/**
 * Computes the fixed 6x7 mini-month grid for [year] and [month] aligned to [firstDayOfWeek].
 */
fun computeMiniMonthGrid(
    year: Int,
    month: Month,
    firstDayOfWeek: DayOfWeek,
): YearMiniMonthGrid {
    val firstOfMonth = LocalDate(year, month, 1)
    val daysInMonth = firstOfMonth.plus(DatePeriod(months = 1)).minus(DatePeriod(days = 1)).day
    val leadingBlanks =
        (firstOfMonth.dayOfWeek.isoDayNumber - firstDayOfWeek.isoDayNumber + DAYS_PER_WEEK) %
            DAYS_PER_WEEK
    val slots =
        List(CELLS_PER_MINI_MONTH) { index ->
            val dayNumber = index - leadingBlanks + 1
            if (dayNumber in 1..daysInMonth) LocalDate(year, month, dayNumber) else null
        }
    return YearMiniMonthGrid(
        year = year,
        month = month,
        weeks = slots.chunked(DAYS_PER_WEEK),
    )
}

/**
 * Computes all 12 mini-month grids (January through December) for [year] respecting [firstDayOfWeek].
 */
fun computeYearGrid(
    year: Int,
    firstDayOfWeek: DayOfWeek,
): List<YearMiniMonthGrid> = Month.entries.map { month -> computeMiniMonthGrid(year, month, firstDayOfWeek) }

/**
 * Maps each busy day within [year] to up to [maxColorsPerDay] distinct ARGB calendar colors,
 * preserving first-seen color order and expanding multi-day spans across every day they cover
 * inside [year].
 */
fun buildYearDayColorMap(
    year: Int,
    spans: List<YearEventSpan>,
    maxColorsPerDay: Int = MAX_YEAR_DAY_DOT_COLORS,
): Map<LocalDate, List<Int>> {
    if (maxColorsPerDay <= 0 || spans.isEmpty()) return emptyMap()
    val colorsByDay = LinkedHashMap<LocalDate, MutableList<Int>>()
    for (span in spans) {
        for (day in span.days) {
            if (day.year != year) continue
            val colors = colorsByDay.getOrPut(day) { ArrayList(maxColorsPerDay) }
            if (colors.size < maxColorsPerDay && span.colorArgb !in colors) {
                colors.add(span.colorArgb)
            }
        }
    }
    return colorsByDay
}

/**
 * Inclusive day bounds covering all of [year] (`Jan 1`..`Dec 31`) plus a +/-1-month buffer
 * (`Dec 1` of `year - 1` through `Jan 31` of `year + 1`) for smooth year paging and
 * cross-year multi-day event spans.
 */
fun yearQueryDayBounds(year: Int): Pair<LocalDate, LocalDate> {
    val start = if (year > 1) LocalDate(year - 1, Month.DECEMBER, 1) else LocalDate(year, Month.JANUARY, 1)
    val end = LocalDate(year + 1, Month.JANUARY, 31)
    return start to end
}

/**
 * Date to open in Month view when tapping [month] of [year]: preserves [today] if tapping
 * the current month, otherwise lands on the 1st of that month.
 */
fun targetDateForMonthTap(
    year: Int,
    month: Month,
    today: LocalDate,
): LocalDate =
    if (today.year == year && today.month == month) {
        today
    } else {
        LocalDate(year, month, 1)
    }

/**
 * Moves [dateViewing] into [targetYear], clamping the day to the last day of that month
 * so leap days (e.g. Feb 29 -> Feb 28) never overflow.
 */
fun yearDateClamped(
    dateViewing: LocalDate,
    targetYear: Int,
): LocalDate {
    val firstOfMonth = LocalDate(targetYear, dateViewing.month, 1)
    val lastDay = firstOfMonth.plus(DatePeriod(months = 1)).minus(DatePeriod(days = 1)).day
    return LocalDate(targetYear, dateViewing.month, dateViewing.day.coerceAtMost(lastDay))
}
