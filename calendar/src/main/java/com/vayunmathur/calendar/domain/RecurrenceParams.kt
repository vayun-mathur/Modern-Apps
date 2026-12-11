package com.vayunmathur.calendar.domain
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

/**
 * The dates half of [RecurrenceDialog]'s result. A wrapper rather than a bare list because results
 * are matched by type at the receiving end, and erasure makes a `List<LocalDate>` check match any
 * list.
 */
@Serializable
data class RecurrenceDates(val dates: List<LocalDate>)

@Serializable
/** Recurrence settings edited in the recurrence dialog, converted to and from a parsed recurrence rule. */
data class RecurrenceParams(
    val freq: String, // NONE, DAILY, WEEKLY, MONTHLY, YEARLY
    val interval: Int,
    val daysOfWeek: List<DayOfWeek> = emptyList(), // for weekly
    val monthlyType: Int = 0, // 0: by month day, 1: by weekday/weekindex
    val endCondition: RRule.EndCondition = RRule.EndCondition.Never,
    val byMonthDay: List<Int> = emptyList(),
    val byMonth: List<Int> = emptyList(),
    val bySetPos: List<Int> = emptyList(),
    val byYearDay: List<Int> = emptyList(),
    val byWeekNo: List<Int> = emptyList(),
    val wkst: DayOfWeek? = null,
    /** Plain BYDAY filter carried by a DAILY rule (e.g. weekdays only); the dialog has no
     * editor for it, so it is passed through untouched on confirm instead of being dropped. */
    val byDay: List<DayOfWeek> = emptyList(),
    /** Ordinal BYDAY tokens carried by a MONTHLY/YEARLY rule (e.g. ["2TU", "4TU"] or
     * ["1MO", "-1FR"]); the dialog has no editor for a multi-token list, so it is passed
     * through untouched when the user confirms without changing the monthly/yearly
     * preset instead of being rebuilt as a single start-date-derived token. */
    val byDayRaw: List<String> = emptyList()
) {
    /** Conversion from a parsed recurrence rule into dialog recurrence settings. */
    companion object {
        fun fromRRule(rr: RRule?): RecurrenceParams? {
            if (rr == null) return null
            val base = RecurrenceParams(
                freq = "", interval = 0,
                endCondition = rr.endCondition,
                byMonthDay = rr.byMonthDay.orEmpty(),
                byMonth = rr.byMonth.orEmpty(),
                bySetPos = rr.bySetPos.orEmpty(),
                byYearDay = rr.byYearDay.orEmpty(),
                byWeekNo = rr.byWeekNo.orEmpty(),
                wkst = rr.wkst,
                byDay = rr.byDay.orEmpty()
            )
            return when (rr) {
                is RRule.EveryXDays -> base.copy(freq = "days", interval = rr.days)
                is RRule.EveryXWeeks -> base.copy(freq = "weeks", interval = rr.weeks, daysOfWeek = rr.daysOfWeek)
                is RRule.EveryXMonths -> base.copy(
                    freq = "months",
                    interval = rr.months,
                    monthlyType = rr.typeE,
                    byDayRaw = rr.byDayRaw.orEmpty(),
                )
                is RRule.EveryXYears -> base.copy(freq = "years", interval = rr.years, byDayRaw = rr.byDayRaw.orEmpty())
            }
        }
    }
}
