package com.vayunmathur.todo.domain

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.math.roundToInt

/**
 * Pure-domain 12-week habit completion heatmap model.
 *
 * Builds an aligned week-column calendar grid (e.g. Mon–Sun or Sun–Sat) ending in the week
 * that contains `today`. Supports both:
 * - **Aggregate mode** ([aggregate]): combines completion logs across all recurring habits and
 *   scales each day's intensity `0..4` by the fraction of habits completed on that day.
 * - **Per-habit mode** ([forHabit]): distinguishes completed days, scheduled-but-missed past
 *   days, unscheduled days, and future days, alongside [Habits.stats] (current streak, longest
 *   streak, and 28-day completion rate).
 */
object HabitHeatmap {
    const val DEFAULT_WEEKS = 12
    const val DAYS_PER_WEEK = 7
    const val MAX_LEVEL = 4

    /** Visual/semantic state of a single day cell in the heatmap grid. */
    enum class CellState {
        /** Calendar day strictly after today (in the trailing week column). */
        FUTURE,

        /** Past or current day with no completion logged (and not scheduled-missed). */
        EMPTY,

        /** Per-habit mode: past day where the habit was scheduled and not completed. */
        MISSED,

        /** Day with at least one logged completion. */
        COMPLETED,
    }

    /** One calendar cell in the heatmap grid. */
    data class DayCell(
        val date: LocalDate,
        val count: Int,
        val level: Int,
        val isToday: Boolean,
        val isFuture: Boolean,
        val state: CellState = defaultState(count, isFuture),
    )

    /** Month label anchored to a week column index along the top of the grid. */
    data class MonthLabel(
        val columnIndex: Int,
        val month: Month,
    )

    /**
     * Complete deterministic heatmap grid ready for stateless UI rendering.
     *
     * [columns] contains `weeks` columns ordered oldest → newest; each column has 7 [DayCell]s
     * ordered starting from [firstDayOfWeek].
     */
    data class Grid(
        val columns: List<List<DayCell>>,
        val firstDayOfWeek: DayOfWeek,
        val today: LocalDate,
        val monthLabels: List<MonthLabel>,
        val totalCompletions: Int,
        val activeDays: Int,
        val isPerHabit: Boolean,
        val stats: Habits.Stats? = null,
        val bestCurrentStreak: Int = 0,
    ) {
        /** Flattened cells in column-major order (oldest week first, 7 days per week). */
        val cells: List<DayCell> get() = columns.flatten()

        /** Rounded 28-day completion rate percentage (`0..100`) from [stats]. */
        val completionRatePercent: Int
            get() = ((stats?.completionRate ?: 0.0) * 100.0).roundToInt().coerceIn(0, 100)
    }

    /**
     * Builds an aggregate heatmap across all habits.
     *
     * Each habit contributes at most 1 completion per calendar day; future log dates are ignored.
     * [totalHabits] sets the denominator for `0..4` intensity bucketing (defaulting to
     * `habitLogDates.size`, and never smaller than the peak daily count in the window).
     */
    fun aggregate(
        habitLogDates: Map<String, List<LocalDate>>,
        today: LocalDate,
        totalHabits: Int = habitLogDates.size,
        weeks: Int = DEFAULT_WEEKS,
        firstDayOfWeek: DayOfWeek = DayOfWeek.MONDAY,
    ): Grid {
        val safeWeeks = weeks.coerceAtLeast(1)
        val gridStart = gridStartDate(today, safeWeeks, firstDayOfWeek)
        val countsByDate = mutableMapOf<LocalDate, Int>()
        for (dates in habitLogDates.values) {
            for (date in dates.distinct()) {
                if (date in gridStart..today) {
                    countsByDate[date] = (countsByDate[date] ?: 0) + 1
                }
            }
        }
        val peakInWindow = countsByDate.values.maxOrNull() ?: 0
        val scale = maxOf(totalHabits, peakInWindow, 1)
        var totalCompletions = 0
        var activeDays = 0
        val columns =
            buildColumns(gridStart, safeWeeks) { date ->
                val future = date > today
                val count = if (future) 0 else (countsByDate[date] ?: 0)
                if (count > 0) {
                    totalCompletions += count
                    activeDays++
                }
                DayCell(
                    date = date,
                    count = count,
                    level = if (future) 0 else levelFor(count, scale),
                    isToday = date == today,
                    isFuture = future,
                    state = defaultState(count, future),
                )
            }
        return Grid(
            columns = columns,
            firstDayOfWeek = firstDayOfWeek,
            today = today,
            monthLabels = monthLabels(columns),
            totalCompletions = totalCompletions,
            activeDays = activeDays,
            isPerHabit = false,
            stats = null,
        )
    }

    /**
     * Builds a per-habit heatmap for one recurring task, pairing its 12-week completion grid
     * (completed vs scheduled-missed vs unscheduled vs future) with [Habits.stats].
     */
    fun forHabit(
        recurrence: Recurrence,
        logDates: List<LocalDate>,
        today: LocalDate,
        weeks: Int = DEFAULT_WEEKS,
        firstDayOfWeek: DayOfWeek = DayOfWeek.MONDAY,
    ): Grid {
        val safeWeeks = weeks.coerceAtLeast(1)
        val gridStart = gridStartDate(today, safeWeeks, firstDayOfWeek)
        val normalized = logDates.distinct().sorted().filter { it <= today }
        val hit = normalized.toSet()
        val scheduled =
            if (normalized.isEmpty()) {
                emptySet()
            } else {
                Habits.scheduledDates(recurrence, anchor = normalized.first(), today = today).toSet()
            }
        val stats = Habits.stats(recurrence, normalized, today)
        var totalCompletions = 0
        val columns =
            buildColumns(gridStart, safeWeeks) { date ->
                val future = date > today
                val completed = !future && date in hit
                val missed = !future && !completed && date < today && date in scheduled
                if (completed) totalCompletions++
                val state =
                    when {
                        future -> CellState.FUTURE
                        completed -> CellState.COMPLETED
                        missed -> CellState.MISSED
                        else -> CellState.EMPTY
                    }
                DayCell(
                    date = date,
                    count = if (completed) 1 else 0,
                    level = if (completed) MAX_LEVEL else 0,
                    isToday = date == today,
                    isFuture = future,
                    state = state,
                )
            }
        return Grid(
            columns = columns,
            firstDayOfWeek = firstDayOfWeek,
            today = today,
            monthLabels = monthLabels(columns),
            totalCompletions = totalCompletions,
            activeDays = totalCompletions,
            isPerHabit = true,
            stats = stats,
        )
    }

    /** Maps a daily completion [count] against [maxScale] into an intensity level in `0..4`. */
    fun levelFor(
        count: Int,
        maxScale: Int,
    ): Int {
        if (count <= 0 || maxScale <= 0) return 0
        val ratio = count.toDouble() / maxScale.toDouble()
        return when {
            ratio <= 0.25 -> 1
            ratio <= 0.50 -> 2
            ratio <= 0.75 -> 3
            else -> MAX_LEVEL
        }
    }

    /** The 7 weekdays ordered top-to-bottom for a grid starting on [firstDayOfWeek]. */
    fun weekDayOrder(firstDayOfWeek: DayOfWeek): List<DayOfWeek> {
        val startIdx = firstDayOfWeek.isoDayNumber - 1
        return List(DAYS_PER_WEEK) { offset ->
            DayOfWeek.entries[(startIdx + offset) % DAYS_PER_WEEK]
        }
    }

    /** Converts an ISO weekday number (`1` = Monday .. `7` = Sunday) to [DayOfWeek]. */
    fun dayOfWeekFromIso(isoDayNumber: Int): DayOfWeek =
        DayOfWeek.entries[(isoDayNumber - 1).coerceIn(0, DAYS_PER_WEEK - 1)]

    private fun defaultState(
        count: Int,
        isFuture: Boolean,
    ): CellState =
        when {
            isFuture -> CellState.FUTURE
            count > 0 -> CellState.COMPLETED
            else -> CellState.EMPTY
        }

    private fun gridStartDate(
        today: LocalDate,
        weeks: Int,
        firstDayOfWeek: DayOfWeek,
    ): LocalDate {
        val offsetFromStart =
            ((today.dayOfWeek.isoDayNumber - firstDayOfWeek.isoDayNumber) + DAYS_PER_WEEK) %
                DAYS_PER_WEEK
        val currentWeekStart = today.minus(offsetFromStart, DateTimeUnit.DAY)
        return currentWeekStart.minus((weeks - 1) * DAYS_PER_WEEK, DateTimeUnit.DAY)
    }

    private fun buildColumns(
        gridStart: LocalDate,
        weeks: Int,
        buildCell: (LocalDate) -> DayCell,
    ): List<List<DayCell>> =
        List(weeks) { weekIdx ->
            val weekStart = gridStart.plus(weekIdx * DAYS_PER_WEEK, DateTimeUnit.DAY)
            List(DAYS_PER_WEEK) { dayIdx ->
                buildCell(weekStart.plus(dayIdx, DateTimeUnit.DAY))
            }
        }

    /** Places each month label on the first column whose start falls in that month without crowding. */
    private fun monthLabels(columns: List<List<DayCell>>): List<MonthLabel> {
        if (columns.isEmpty()) return emptyList()
        val labels = mutableListOf<MonthLabel>()
        var previousMonth: Month? = null
        for (colIdx in columns.indices) {
            val month = columns[colIdx].first().date.month
            if (month != previousMonth) {
                if (labels.isNotEmpty() && colIdx - labels.last().columnIndex < 2) {
                    labels[labels.lastIndex] = MonthLabel(colIdx, month)
                } else {
                    labels += MonthLabel(colIdx, month)
                }
                previousMonth = month
            }
        }
        return labels
    }
}
