package com.vayunmathur.todo.domain

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HabitHeatmapTest {
    private fun d(
        y: Int,
        m: Int,
        day: Int,
    ) = LocalDate(y, m, day)

    @Test
    fun `default grid has 12 week columns and 84 aligned days`() {
        val today = d(2026, 10, 14) // Wednesday
        val grid = HabitHeatmap.aggregate(emptyMap(), today)
        assertEquals(12, grid.columns.size)
        assertTrue(grid.columns.all { it.size == 7 })
        assertEquals(84, grid.cells.size)
        assertEquals(DayOfWeek.MONDAY, grid.firstDayOfWeek)
        val firstCell = grid.columns.first().first()
        val lastCell = grid.columns.last().last()
        assertEquals(DayOfWeek.MONDAY, firstCell.date.dayOfWeek)
        assertEquals(DayOfWeek.SUNDAY, lastCell.date.dayOfWeek)
        assertEquals(d(2026, 7, 27), firstCell.date)
        assertEquals(d(2026, 10, 18), lastCell.date)
    }

    @Test
    fun `sunday-first alignment anchors week columns Sun to Sat`() {
        val today = d(2026, 10, 14) // Wednesday
        val grid = HabitHeatmap.aggregate(emptyMap(), today, firstDayOfWeek = DayOfWeek.SUNDAY)
        val firstCell = grid.columns.first().first()
        val lastWeek = grid.columns.last()
        assertEquals(DayOfWeek.SUNDAY, firstCell.date.dayOfWeek)
        assertEquals(DayOfWeek.SATURDAY, lastWeek.last().date.dayOfWeek)
        assertEquals(d(2026, 10, 11), lastWeek.first().date)
        assertEquals(d(2026, 10, 17), lastWeek.last().date)
        assertEquals(3, lastWeek.count { it.isFuture })
    }

    @Test
    fun `week boundaries when today is first or last day of week`() {
        val monday = d(2026, 10, 12)
        val monGrid = HabitHeatmap.aggregate(emptyMap(), monday, weeks = 4, firstDayOfWeek = DayOfWeek.MONDAY)
        val monLastWeek = monGrid.columns.last()
        assertEquals(4, monGrid.columns.size)
        assertEquals(monday, monLastWeek.first().date)
        assertTrue(monLastWeek.first().isToday)
        assertEquals(6, monLastWeek.count { it.isFuture })

        val sunday = d(2026, 10, 18)
        val sunGrid = HabitHeatmap.aggregate(emptyMap(), sunday, weeks = 4, firstDayOfWeek = DayOfWeek.MONDAY)
        val sunLastWeek = sunGrid.columns.last()
        assertEquals(sunday, sunLastWeek.last().date)
        assertTrue(sunLastWeek.last().isToday)
        assertEquals(0, sunLastWeek.count { it.isFuture })
    }

    @Test
    fun `year boundary and leap day align cleanly`() {
        val today = d(2024, 3, 1) // Friday in leap year
        val grid = HabitHeatmap.aggregate(emptyMap(), today, weeks = 10, firstDayOfWeek = DayOfWeek.MONDAY)
        val feb29 = grid.cells.firstOrNull { it.date == d(2024, 2, 29) }
        assertNotNull(feb29)
        assertFalse(feb29.isFuture)
        val firstWeek = grid.columns.first()
        assertEquals(d(2023, 12, 25), firstWeek.first().date)
    }

    @Test
    fun `today and future cells are marked accurately and future logs ignored`() {
        val today = d(2026, 10, 14)
        val logs =
            mapOf(
                "h1" to listOf(today, today.plus(1, DateTimeUnit.DAY), today.plus(3, DateTimeUnit.DAY)),
            )
        val grid = HabitHeatmap.aggregate(logs, today, totalHabits = 1)
        val todayCells = grid.cells.filter { it.isToday }
        assertEquals(1, todayCells.size)
        assertEquals(today, todayCells.single().date)
        assertEquals(1, todayCells.single().count)
        assertEquals(4, todayCells.single().level)
        assertEquals(HabitHeatmap.CellState.COMPLETED, todayCells.single().state)

        val futureCells = grid.cells.filter { it.isFuture }
        assertEquals(4, futureCells.size)
        assertTrue(futureCells.all { it.count == 0 && it.level == 0 && it.state == HabitHeatmap.CellState.FUTURE })
        assertEquals(1, grid.totalCompletions)
    }

    @Test
    fun `intensity bucketing scales counts across levels 0 to 4`() {
        assertEquals(0, HabitHeatmap.levelFor(0, 4))
        assertEquals(1, HabitHeatmap.levelFor(1, 4))
        assertEquals(2, HabitHeatmap.levelFor(2, 4))
        assertEquals(3, HabitHeatmap.levelFor(3, 4))
        assertEquals(4, HabitHeatmap.levelFor(4, 4))
        assertEquals(4, HabitHeatmap.levelFor(1, 1))
        assertEquals(0, HabitHeatmap.levelFor(0, 0))
        assertEquals(4, HabitHeatmap.levelFor(6, 4))
    }

    @Test
    fun `aggregate mode deduplicates per-habit logs and buckets daily counts`() {
        val today = d(2026, 10, 14)
        val d1 = today.minus(3, DateTimeUnit.DAY)
        val d2 = today.minus(2, DateTimeUnit.DAY)
        val d3 = today.minus(1, DateTimeUnit.DAY)
        val d4 = today
        val logs =
            mapOf(
                "h1" to listOf(d1, d1, d2, d3, d4), // duplicate d1 counts once for h1
                "h2" to listOf(d2, d3, d4),
                "h3" to listOf(d3, d4),
                "h4" to listOf(d4),
            )
        val grid = HabitHeatmap.aggregate(logs, today, totalHabits = 4)
        assertFalse(grid.isPerHabit)
        assertNull(grid.stats)
        assertEquals(10, grid.totalCompletions)
        assertEquals(4, grid.activeDays)
        val byDate = grid.cells.associateBy { it.date }
        assertEquals(1, byDate.getValue(d1).count)
        assertEquals(1, byDate.getValue(d1).level)
        assertEquals(2, byDate.getValue(d2).count)
        assertEquals(2, byDate.getValue(d2).level)
        assertEquals(3, byDate.getValue(d3).count)
        assertEquals(3, byDate.getValue(d3).level)
        assertEquals(4, byDate.getValue(d4).count)
        assertEquals(4, byDate.getValue(d4).level)
    }

    @Test
    fun `empty logs produce zeroed grid with no missed cells`() {
        val today = d(2026, 10, 14)
        val agg = HabitHeatmap.aggregate(emptyMap(), today)
        assertEquals(0, agg.totalCompletions)
        assertEquals(0, agg.activeDays)
        assertTrue(agg.cells.all { it.level == 0 && it.count == 0 })

        val single = HabitHeatmap.forHabit(Recurrence.Daily(), emptyList(), today)
        assertTrue(single.isPerHabit)
        assertEquals(0, single.totalCompletions)
        assertEquals(0, single.completionRatePercent)
        assertEquals(0, single.stats?.currentStreak)
        assertEquals(0, single.stats?.longestStreak)
        assertTrue(single.cells.none { it.state == HabitHeatmap.CellState.MISSED })
    }

    @Test
    fun `per-habit mode marks completed missed unscheduled and matches Habits stats`() {
        val today = d(2026, 10, 14)
        // Daily habit started 4 days ago: logged -4, -3, -1; missed -2; today not yet logged.
        val logs =
            listOf(
                today.minus(4, DateTimeUnit.DAY),
                today.minus(3, DateTimeUnit.DAY),
                today.minus(1, DateTimeUnit.DAY),
            )
        val grid = HabitHeatmap.forHabit(Recurrence.Daily(), logs, today)
        assertTrue(grid.isPerHabit)
        assertEquals(3, grid.totalCompletions)
        val byDate = grid.cells.associateBy { it.date }
        // Before anchor: unscheduled (EMPTY)
        assertEquals(HabitHeatmap.CellState.EMPTY, byDate.getValue(today.minus(5, DateTimeUnit.DAY)).state)
        // Completed days
        assertEquals(HabitHeatmap.CellState.COMPLETED, byDate.getValue(today.minus(4, DateTimeUnit.DAY)).state)
        assertEquals(4, byDate.getValue(today.minus(4, DateTimeUnit.DAY)).level)
        // Scheduled past miss
        assertEquals(HabitHeatmap.CellState.MISSED, byDate.getValue(today.minus(2, DateTimeUnit.DAY)).state)
        assertEquals(0, byDate.getValue(today.minus(2, DateTimeUnit.DAY)).level)
        // Today not yet logged: grace (EMPTY, not MISSED)
        assertEquals(HabitHeatmap.CellState.EMPTY, byDate.getValue(today).state)
        assertTrue(byDate.getValue(today).isToday)

        val expectedStats = Habits.stats(Recurrence.Daily(), logs, today)
        assertEquals(expectedStats, grid.stats)
        assertEquals(1, grid.stats?.currentStreak)
        assertEquals(2, grid.stats?.longestStreak)
        assertEquals(60, grid.completionRatePercent)
    }

    @Test
    fun `per-habit weekly recurrence marks only missed scheduled weekdays`() {
        val today = d(2026, 10, 14) // Wednesday
        val rec = Recurrence.Weekly(1, setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY))
        // Logged Mon Oct 5, skipped Wed Oct 7, logged Mon Oct 12, today Wed Oct 14 not yet done.
        val logs = listOf(d(2026, 10, 5), d(2026, 10, 12))
        val grid = HabitHeatmap.forHabit(rec, logs, today)
        val byDate = grid.cells.associateBy { it.date }
        assertEquals(HabitHeatmap.CellState.COMPLETED, byDate.getValue(d(2026, 10, 5)).state)
        assertEquals(HabitHeatmap.CellState.EMPTY, byDate.getValue(d(2026, 10, 6)).state) // Tue unscheduled
        assertEquals(HabitHeatmap.CellState.MISSED, byDate.getValue(d(2026, 10, 7)).state) // Wed missed
        assertEquals(HabitHeatmap.CellState.EMPTY, byDate.getValue(d(2026, 10, 8)).state) // Thu unscheduled
        assertEquals(HabitHeatmap.CellState.COMPLETED, byDate.getValue(d(2026, 10, 12)).state)
        assertEquals(HabitHeatmap.CellState.EMPTY, byDate.getValue(d(2026, 10, 14)).state) // Today grace
    }

    @Test
    fun `after-completion habit has no missed cells`() {
        val today = d(2026, 10, 14)
        val logs = listOf(d(2026, 10, 1), d(2026, 10, 10))
        val grid = HabitHeatmap.forHabit(Recurrence.AfterCompletion(3), logs, today)
        assertEquals(2, grid.totalCompletions)
        assertTrue(grid.cells.none { it.state == HabitHeatmap.CellState.MISSED })
    }

    @Test
    fun `month labels are spaced and ordered chronologically`() {
        val today = d(2026, 10, 14)
        val grid = HabitHeatmap.aggregate(emptyMap(), today, weeks = 12, firstDayOfWeek = DayOfWeek.MONDAY)
        assertEquals(listOf(Month.AUGUST, Month.SEPTEMBER, Month.OCTOBER), grid.monthLabels.map { it.month })
        for (i in 1 until grid.monthLabels.size) {
            assertTrue(grid.monthLabels[i].columnIndex - grid.monthLabels[i - 1].columnIndex >= 2)
        }
    }

    @Test
    fun `non-positive weeks clamps to one week`() {
        val grid = HabitHeatmap.aggregate(emptyMap(), d(2026, 10, 14), weeks = 0)
        assertEquals(1, grid.columns.size)
        assertEquals(7, grid.cells.size)
    }

    @Test
    fun `weekDayOrder rotates cleanly for Sunday and Monday`() {
        assertEquals(DayOfWeek.MONDAY, HabitHeatmap.weekDayOrder(DayOfWeek.MONDAY).first())
        assertEquals(DayOfWeek.SUNDAY, HabitHeatmap.weekDayOrder(DayOfWeek.MONDAY).last())
        assertEquals(DayOfWeek.SUNDAY, HabitHeatmap.weekDayOrder(DayOfWeek.SUNDAY).first())
        assertEquals(DayOfWeek.SATURDAY, HabitHeatmap.weekDayOrder(DayOfWeek.SUNDAY).last())
        assertEquals(DayOfWeek.SUNDAY, HabitHeatmap.dayOfWeekFromIso(7))
        assertEquals(DayOfWeek.MONDAY, HabitHeatmap.dayOfWeekFromIso(1))
    }
}
