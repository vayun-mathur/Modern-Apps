package com.vayunmathur.flashcards.util

import com.vayunmathur.flashcards.ui.currentStreakDays
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class StatsStreakTest {

    // Fixed calendar: "today" is Tuesday 2026-12-01; the four days before it
    // (Fri 2026-11-27 through Mon 2026-11-30) form a four-day review run.
    private val today = LocalDate.of(2026, 12, 1).toEpochDay()
    private val runThroughYesterday = setOf(today - 4, today - 3, today - 2, today - 1)

    @Test
    fun streakSurvivesUntilEndOfTodayWhenTodayHasNoReviewYet() {
        // Reviews on each of the last four days, none yet today (e.g. the user
        // opens Stats in the morning): the streak is still alive at 4, not 0.
        assertEquals(4, currentStreakDays(runThroughYesterday, today))
    }

    @Test
    fun streakCountsRunEndingToday() {
        val days = runThroughYesterday + today
        assertEquals(5, currentStreakDays(days, today))
    }

    @Test
    fun streakBreaksAtTheMostRecentGap() {
        // Reviewed today and four/five days ago, but not yesterday or the day
        // before: only today's isolated review counts.
        val days = setOf(today, today - 4, today - 5)
        assertEquals(1, currentStreakDays(days, today))
    }

    @Test
    fun streakIsZeroWhenYesterdayAndTodayAreBothMissed() {
        // The run ended the day before yesterday, so it is over even though
        // it was four days long.
        val days = setOf(today - 5, today - 4, today - 3, today - 2)
        assertEquals(0, currentStreakDays(days, today))
    }

    @Test
    fun streakIsZeroWithNoReviewsAndOneForTodayOnly() {
        assertEquals(0, currentStreakDays(emptySet(), today))
        assertEquals(1, currentStreakDays(setOf(today), today))
    }
}
