package com.vayunmathur.screentime.platform

import com.vayunmathur.screentime.domain.HourBuckets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Regression: per-class intervals of one package overlap when two of its
 * activities are foreground at once (multi-window, picture-in-picture).
 * Bucketing must count the shared wall-clock time once, like the platform's
 * per-package total, not once per activity.
 */
class UsageOverlapTest {

    private val dayStart = 1_000_000_000_000L
    private val dayEnd = dayStart + 24 * HourBuckets.MILLIS_PER_HOUR

    private fun bucketed(intervals: List<Triple<String, Long, Long>>): LongArray {
        val hours = LongArray(HourBuckets.HOURS_PER_DAY)
        for ((_, from, to) in unionForegroundByPackage(intervals)) {
            HourBuckets.addInterval(hours, dayStart, dayEnd, from, to)
        }
        return hours
    }

    @Test
    fun overlappingActivitiesOfOnePackageCountOverlapOnce() {
        // The WritePathFixesTest fixture: A [0s,20s], B [10s,40s] of one app.
        // Summed naively that is 50s; the app was foreground for 40s.
        val events = listOf(
            FgEvent("com.multi", "A", isResume = true, timeStamp = dayStart),
            FgEvent("com.multi", "B", isResume = true, timeStamp = dayStart + 10_000L),
            FgEvent("com.multi", "A", isResume = false, timeStamp = dayStart + 20_000L),
            FgEvent("com.multi", "B", isResume = false, timeStamp = dayStart + 40_000L),
        )
        val intervals = buildIntervals(events, dayStart, dayEnd)
        assertEquals(40_000L, bucketed(intervals).sum())
    }

    @Test
    fun twoActivitiesForegroundForAFullHourFillOneHourNotTwo() {
        val hour = dayStart + 9 * HourBuckets.MILLIS_PER_HOUR
        val intervals = listOf(
            Triple("com.multi", hour, hour + HourBuckets.MILLIS_PER_HOUR),
            Triple("com.multi", hour, hour + HourBuckets.MILLIS_PER_HOUR),
        )
        val hours = bucketed(intervals)
        assertEquals(HourBuckets.MILLIS_PER_HOUR, hours[9])
        assertEquals(HourBuckets.MILLIS_PER_HOUR, hours.sum())
    }

    @Test
    fun nestedIntervalIsAbsorbedByItsContainer() {
        val intervals = listOf(
            Triple("com.multi", dayStart + 100_000L, dayStart + 900_000L),
            Triple("com.multi", dayStart + 300_000L, dayStart + 400_000L),
        )
        assertEquals(
            listOf(Triple("com.multi", dayStart + 100_000L, dayStart + 900_000L)),
            unionForegroundByPackage(intervals),
        )
    }

    @Test
    fun disjointIntervalsOfOnePackageAreKeptSeparate() {
        val intervals = listOf(
            Triple("com.multi", dayStart + 300_000L, dayStart + 400_000L),
            Triple("com.multi", dayStart + 100_000L, dayStart + 200_000L),
        )
        assertEquals(200_000L, bucketed(intervals).sum())
        assertEquals(2, unionForegroundByPackage(intervals).size)
    }

    @Test
    fun overlappingIntervalsOfDifferentPackagesAreNotMerged() {
        // Two apps on screen together each accrue their own time.
        val intervals = listOf(
            Triple("com.a", dayStart, dayStart + 600_000L),
            Triple("com.b", dayStart + 300_000L, dayStart + 900_000L),
        )
        val merged = unionForegroundByPackage(intervals)
        assertEquals(2, merged.size)
        assertEquals(1_200_000L, merged.sumOf { it.third - it.second })
    }

    @Test
    fun unionedDayTotalNeverExceedsTheWindowForOnePackage() {
        val intervals = listOf(
            Triple("com.multi", dayStart, dayEnd),
            Triple("com.multi", dayStart, dayEnd),
            Triple("com.multi", dayStart + 3_600_000L, dayStart + 7_200_000L),
        )
        val hours = bucketed(intervals)
        assertTrue(hours.all { it <= HourBuckets.MILLIS_PER_HOUR })
        assertEquals(dayEnd - dayStart, hours.sum())
    }
}
