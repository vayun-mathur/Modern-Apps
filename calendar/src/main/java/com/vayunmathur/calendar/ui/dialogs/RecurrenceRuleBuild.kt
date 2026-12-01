package com.vayunmathur.calendar.ui.dialogs

import com.vayunmathur.calendar.domain.RRule
import com.vayunmathur.calendar.domain.RecurrenceParams
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.number
/**
 * Builds the confirmed rule from the dialog's selections.
 *
 * The dialog only edits frequency, interval, end condition, weekly days, and which
 * monthly/yearly preset is chosen. Everything else a parsed rule may carry (ordinal
 * BYDAY lists such as `2TU,4TU`, multi-value BYMONTHDAY, BYMONTH/BYSETPOS/BYYEARDAY/
 * BYWEEKNO/WKST) has no editor here. When the user confirms without changing the
 * frequency or the monthly/yearly preset, those fields are therefore rebuilt from
 * [initial] untouched — deriving them from [startDate] instead would silently drop
 * occurrences (a `2TU,4TU` rule became just `2TU`; `BYMONTHDAY=1,15` became just the
 * start day). Changing the frequency or preset keeps the old derived behaviour.
 */
internal fun buildRecurrenceRule(
    freq: String,
    interval: Int,
    endCondition: RRule.EndCondition,
    daysOfWeek: List<DayOfWeek>,
    monthlyOption: Int,
    yearlyOption: Int,
    startDate: LocalDate,
    initial: RecurrenceParams?,
): RRule {
    val initialYearlyOption = initial?.let {
        when {
            it.byWeekNo.isNotEmpty() -> 1
            it.byYearDay.isNotEmpty() -> 2
            else -> 0
        }
    }
    val unchanged = initial != null && initial.freq == freq && when (freq) {
        "months" -> monthlyOption == initial.monthlyType
        "years" -> yearlyOption == initialYearlyOption
        else -> true
    }
    if (unchanged) {
        val initial = requireNotNull(initial)
        return when (freq) {
            "days" -> RRule.EveryXDays(
                interval, endCondition,
                byMonthDay = initial.byMonthDay.takeIf { it.isNotEmpty() },
                byMonth = initial.byMonth.takeIf { it.isNotEmpty() },
                bySetPos = initial.bySetPos.takeIf { it.isNotEmpty() },
                byYearDay = initial.byYearDay.takeIf { it.isNotEmpty() },
                byWeekNo = initial.byWeekNo.takeIf { it.isNotEmpty() },
                wkst = initial.wkst,
                byDay = initial.byDay.takeIf { it.isNotEmpty() },
            )
            "weeks" -> RRule.EveryXWeeks(
                interval,
                daysOfWeek.ifEmpty { listOf(startDate.dayOfWeek) },
                endCondition,
                byMonthDay = initial.byMonthDay.takeIf { it.isNotEmpty() },
                byMonth = initial.byMonth.takeIf { it.isNotEmpty() },
                bySetPos = initial.bySetPos.takeIf { it.isNotEmpty() },
                byYearDay = initial.byYearDay.takeIf { it.isNotEmpty() },
                byWeekNo = initial.byWeekNo.takeIf { it.isNotEmpty() },
                wkst = initial.wkst,
            )
            "months" -> RRule.EveryXMonths(
                interval, initial.monthlyType, endCondition,
                byMonthDay = initial.byMonthDay.takeIf { it.isNotEmpty() },
                byMonth = initial.byMonth.takeIf { it.isNotEmpty() },
                bySetPos = initial.bySetPos.takeIf { it.isNotEmpty() },
                byYearDay = initial.byYearDay.takeIf { it.isNotEmpty() },
                byWeekNo = initial.byWeekNo.takeIf { it.isNotEmpty() },
                wkst = initial.wkst,
                byDay = initial.byDay.takeIf { it.isNotEmpty() },
                byDayRaw = initial.byDayRaw.takeIf { it.isNotEmpty() },
            )
            else -> RRule.EveryXYears(
                interval, endCondition,
                byMonthDay = initial.byMonthDay.takeIf { it.isNotEmpty() },
                byMonth = initial.byMonth.takeIf { it.isNotEmpty() },
                bySetPos = initial.bySetPos.takeIf { it.isNotEmpty() },
                byYearDay = initial.byYearDay.takeIf { it.isNotEmpty() },
                byWeekNo = initial.byWeekNo.takeIf { it.isNotEmpty() },
                wkst = initial.wkst,
                byDay = initial.byDay.takeIf { it.isNotEmpty() },
                byDayRaw = initial.byDayRaw.takeIf { it.isNotEmpty() },
            )
        }
    }
    return when (freq) {
        // A parsed DAILY rule may carry a BYDAY filter (weekdays only);
        // the dialog cannot edit it, so pass it through rather than
        // silently expanding the series onto every day on confirm.
        "days" -> RRule.EveryXDays(interval, endCondition,
            byDay = initial?.byDay?.takeIf { it.isNotEmpty() })
        "weeks" -> RRule.EveryXWeeks(
            interval,
            daysOfWeek.ifEmpty { listOf(startDate.dayOfWeek) },
            endCondition
        )
        "months" -> when (monthlyOption) {
            1 -> RRule.EveryXMonths(interval, 1, endCondition)
            2 -> RRule.EveryXMonths(interval, 2, endCondition)
            else -> RRule.EveryXMonths(interval, 0, endCondition, byMonthDay = listOf(startDate.day))
        }
        else -> when (yearlyOption) {
            1 -> RRule.EveryXYears(
                interval, endCondition,
                byWeekNo = listOf(isoWeekNumber(startDate)),
                byDay = listOf(startDate.dayOfWeek)
            )
            2 -> RRule.EveryXYears(
                interval, endCondition,
                byYearDay = listOf(dayOfYear(startDate))
            )
            else -> RRule.EveryXYears(
                interval, endCondition,
                byMonth = listOf(startDate.month.number),
                byMonthDay = listOf(startDate.day)
            )
        }
    }
}
