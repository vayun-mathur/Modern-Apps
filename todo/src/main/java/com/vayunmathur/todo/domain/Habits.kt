package com.vayunmathur.todo.domain

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/**
 * Pure habit statistics for a recurring task.
 *
 * A habit is a task whose `recurrence != null`. Completing it rolls the row forward and
 * would otherwise lose history, so completions are logged (see `data/HabitLog`) and this
 * object turns the logged days into streaks and a recent completion rate.
 *
 * Scheduled occurrences are reconstructed from [Recurrence] anchored on the earliest
 * logged day (the first known occurrence); a task with no logs yet has no scheduled
 * history and reports zeroes. [Recurrence.Weekly] with no explicit days repeats on the
 * anchor's weekday, a [Recurrence.Monthly] with no explicit day on the anchor's day of
 * month (clamped to short months, matching [Recurrence.nextDate]), and a bare
 * [Recurrence.Yearly] on the anchor's month/day (likewise clamped).
 *
 * [Recurrence.AfterCompletion] has no fixed calendar: its next due day is always
 * `interval` days after the previous completion. Its streak therefore counts
 * consecutive completions whose gap is at most `interval` days — completing late
 * (a larger gap) breaks the streak, and a streak is current only while the last
 * completion is within `interval` days of today. Its completion rate counts the
 * completions in the last 28 days against the `(27 / interval) + 1` completions that
 * window could hold at one per interval.
 */
object Habits {
    /** Number of scheduled occurrences the completion rate looks back over. */
    const val RATE_WINDOW_OCCURRENCES = 28

    /** Days in the [Recurrence.AfterCompletion] completion-rate window. */
    private const val RATE_WINDOW_DAYS = 28

    /** Streaks and completion rate for one habit. [completionRate] is in `0.0..1.0`. */
    data class Stats(
        val currentStreak: Int = 0,
        val longestStreak: Int = 0,
        val completionRate: Double = 0.0,
        /** Scheduled occurrences considered for [completionRate] (at most [RATE_WINDOW_OCCURRENCES]). */
        val rateScheduled: Int = 0,
        /** Of [rateScheduled], how many were completed. */
        val rateCompleted: Int = 0,
    )

    /**
     * Statistics for [recurrence] given the sorted logged completion [logDates] and
     * [today]. Log days after today and duplicates are ignored.
     */
    fun stats(recurrence: Recurrence, logDates: List<LocalDate>, today: LocalDate): Stats {
        val logs = logDates.distinct().sorted().filter { it <= today }
        if (logs.isEmpty()) return Stats()
        return if (recurrence is Recurrence.AfterCompletion) {
            afterCompletionStats(recurrence, logs, today)
        } else {
            scheduledStats(recurrence, logs, today)
        }
    }

    private fun scheduledStats(recurrence: Recurrence, logs: List<LocalDate>, today: LocalDate): Stats {
        val scheduled = scheduledDates(recurrence, anchor = logs.first(), today = today)
        if (scheduled.isEmpty()) return Stats()
        val hit = logs.toSet()
        var longest = 0
        var run = 0
        for (date in scheduled) {
            if (date in hit) {
                run++
                if (run > longest) longest = run
            } else {
                run = 0
            }
        }
        // Today being scheduled but not yet logged does not break the streak: the
        // day is not over, so the run is measured up to the previous occurrence.
        var current = 0
        var index = scheduled.lastIndex
        if (scheduled[index] == today && today !in hit) index--
        while (index >= 0 && scheduled[index] in hit) {
            current++
            index--
        }
        val window = scheduled.takeLast(RATE_WINDOW_OCCURRENCES)
        val completed = window.count { it in hit }
        return Stats(
            currentStreak = current,
            longestStreak = longest,
            completionRate = if (window.isEmpty()) 0.0 else completed.toDouble() / window.size,
            rateScheduled = window.size,
            rateCompleted = completed,
        )
    }

    private fun afterCompletionStats(
        recurrence: Recurrence.AfterCompletion,
        logs: List<LocalDate>,
        today: LocalDate,
    ): Stats {
        var longest = 1
        var run = 1
        for (i in 1 until logs.size) {
            run = if (logs[i - 1].daysUntil(logs[i]) <= recurrence.interval) run + 1 else 1
            if (run > longest) longest = run
        }
        var current = 0
        if (logs.last().daysUntil(today) <= recurrence.interval) {
            current = 1
            for (i in logs.lastIndex downTo 1) {
                if (logs[i - 1].daysUntil(logs[i]) <= recurrence.interval) current++ else break
            }
        }
        val windowStart = today.minus(RATE_WINDOW_DAYS - 1, DateTimeUnit.DAY)
        val inWindow = logs.count { it >= windowStart }
        val expected = (RATE_WINDOW_DAYS - 1) / recurrence.interval + 1
        val completed = minOf(inWindow, expected)
        return Stats(
            currentStreak = current,
            longestStreak = longest,
            completionRate = completed.toDouble() / expected,
            rateScheduled = expected,
            rateCompleted = completed,
        )
    }

    /** Every scheduled occurrence from [anchor] up to and including [today], in order. */
    internal fun scheduledDates(recurrence: Recurrence, anchor: LocalDate, today: LocalDate): List<LocalDate> {
        if (anchor > today) return emptyList()
        return when (recurrence) {
            is Recurrence.Daily -> dailyDates(recurrence, anchor, today)
            is Recurrence.Weekly -> weeklyDates(recurrence, anchor, today)
            is Recurrence.Monthly -> monthlyDates(recurrence, anchor, today)
            is Recurrence.Yearly -> yearlyDates(recurrence, anchor, today)
            is Recurrence.AfterCompletion -> emptyList()
        }
    }

    private fun dailyDates(recurrence: Recurrence.Daily, anchor: LocalDate, today: LocalDate): List<LocalDate> {
        val out = mutableListOf<LocalDate>()
        var date = anchor
        while (date <= today) {
            out += date
            date = date.plus(recurrence.interval, DateTimeUnit.DAY)
        }
        return out
    }

    private fun monthlyDates(recurrence: Recurrence.Monthly, anchor: LocalDate, today: LocalDate): List<LocalDate> {
        val wanted = recurrence.dayOfMonth ?: anchor.day
        val out = mutableListOf<LocalDate>()
        var month = LocalDate(anchor.year, anchor.month, 1)
        while (true) {
            val date = clampedDay(month, wanted)
            if (date > today) break
            if (date >= anchor) out += date
            month = month.plus(recurrence.interval, DateTimeUnit.MONTH)
        }
        return out
    }

    private fun yearlyDates(recurrence: Recurrence.Yearly, anchor: LocalDate, today: LocalDate): List<LocalDate> {
        val anchorMonth = recurrence.month ?: anchor.month
        val anchorDay = recurrence.dayOfMonth ?: anchor.day
        val out = mutableListOf<LocalDate>()
        var year = anchor.year
        while (true) {
            val first = LocalDate(year, anchorMonth, 1)
            val date = clampedDay(first, anchorDay)
            if (date > today) break
            if (date >= anchor) out += date
            year += recurrence.interval
        }
        return out
    }

    private fun weeklyDates(recurrence: Recurrence.Weekly, anchor: LocalDate, today: LocalDate): List<LocalDate> {
        val wanted: Set<DayOfWeek> = recurrence.days.ifEmpty { setOf(anchor.dayOfWeek) }
        val anchorWeekStart = anchor.minus(anchor.dayOfWeek.isoDayNumber - 1, DateTimeUnit.DAY)
        val out = mutableListOf<LocalDate>()
        var weekStart = anchorWeekStart
        while (weekStart <= today) {
            for (offset in 0 until DAYS_PER_WEEK) {
                val date = weekStart.plus(offset, DateTimeUnit.DAY)
                if (date in anchor..today && date.dayOfWeek in wanted) out += date
            }
            weekStart = weekStart.plus(recurrence.interval * DAYS_PER_WEEK, DateTimeUnit.DAY)
        }
        return out
    }

    /** [wantedDay] in the month starting [firstOfMonth], clamped to its last day ([Recurrence.LAST_DAY] = last). */
    private fun clampedDay(firstOfMonth: LocalDate, wantedDay: Int): LocalDate {
        val last = firstOfMonth.plus(1, DateTimeUnit.MONTH).minus(1, DateTimeUnit.DAY).day
        val day = if (wantedDay == Recurrence.LAST_DAY) last else wantedDay.coerceAtMost(last)
        return LocalDate(firstOfMonth.year, firstOfMonth.month, day)
    }

    private const val DAYS_PER_WEEK = 7
}
