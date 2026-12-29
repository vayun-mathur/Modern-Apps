package com.vayunmathur.health.platform

import com.vayunmathur.health.data.HealthAPI
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Pure JVM tests for locale/regional first-day-of-week handling across weekly chart ranges,
 * offsets, year-rollover boundaries, and forward-navigation clamping.
 */
class HealthFirstDayOfWeekTest {
    // 2026-12-29 is a Tuesday inside a year-rollover week (Dec 2026 -> Jan 2027).
    private val tuesdayRollover = LocalDate(2026, 12, 29)
    private val saturdayDec26 = LocalDate(2026, 12, 26)
    private val sundayDec27 = LocalDate(2026, 12, 27)
    private val mondayDec28 = LocalDate(2026, 12, 28)
    private val fridayJan1 = LocalDate(2027, 1, 1)
    private val saturdayJan2 = LocalDate(2027, 1, 2)
    private val sundayJan3 = LocalDate(2027, 1, 3)

    private val sundayStartUs = Locale.US
    private val mondayStartDe = Locale.GERMANY
    private val mondayStartOverride = Locale.forLanguageTag("en-US-u-fw-mon")
    private val saturdayStartOverride = Locale.forLanguageTag("en-US-u-fw-sat")
    private val saturdayStartArAe =
        Locale
            .Builder()
            .setLanguage("ar")
            .setRegion("AE")
            .build()

    @Test
    fun `sunday-start locale resolves Sun through Sat across year rollover`() {
        val range = HealthChartData.resolveChartRange(tuesdayRollover, selectedTab = 1, locale = sundayStartUs)
        assertEquals(sundayDec27, range.first)
        assertEquals(sundayJan3, range.second)
        assertEquals(HealthAPI.PeriodType.Daily, range.third)
        assertEquals(HealthAPI.PeriodType.Daily, range.fourth)

        // Every day from Sun Dec 27 through Sat Jan 2 maps to the same Sun..Sat week.
        for (offset in 0 until HealthChartData.DAYS_PER_WEEK) {
            val day = sundayDec27.plus(offset, DateTimeUnit.DAY)
            assertEquals(offset, HealthChartData.firstDayOfWeekOffset(day, sundayStartUs))
            assertEquals(sundayDec27, HealthChartData.startOfWeek(day, sundayStartUs))
        }
        // Sat Dec 26 belongs to the preceding Sun..Sat week; Sun Jan 3 starts the next week.
        assertEquals(LocalDate(2026, 12, 20), HealthChartData.startOfWeek(saturdayDec26, sundayStartUs))
        assertEquals(sundayJan3, HealthChartData.startOfWeek(sundayJan3, sundayStartUs))
    }

    @Test
    fun `monday-start locales resolve Mon through Sun across year rollover`() {
        for (locale in listOf(mondayStartDe, mondayStartOverride)) {
            val range = HealthChartData.resolveChartRange(tuesdayRollover, selectedTab = 1, locale = locale)
            assertEquals(mondayDec28, range.first, "$locale")
            assertEquals(LocalDate(2027, 1, 4), range.second, "$locale")

            for (offset in 0 until HealthChartData.DAYS_PER_WEEK) {
                val day = mondayDec28.plus(offset, DateTimeUnit.DAY)
                assertEquals(offset, HealthChartData.firstDayOfWeekOffset(day, locale), "$locale $day")
                assertEquals(mondayDec28, HealthChartData.startOfWeek(day, locale), "$locale $day")
            }
            // Sun Dec 27 ends the preceding Mon..Sun week (Dec 21..Dec 27).
            assertEquals(LocalDate(2026, 12, 21), HealthChartData.startOfWeek(sundayDec27, locale), "$locale")
            // Sun Jan 3 is the 7th day (offset 6) of the Mon Dec 28 week.
            assertEquals(6, HealthChartData.firstDayOfWeekOffset(sundayJan3, locale), "$locale")
        }
    }

    @Test
    fun `saturday-start locales resolve Sat through Fri across year rollover`() {
        for (locale in listOf(saturdayStartOverride, saturdayStartArAe)) {
            val range = HealthChartData.resolveChartRange(tuesdayRollover, selectedTab = 1, locale = locale)
            assertEquals(saturdayDec26, range.first, "$locale")
            assertEquals(saturdayJan2, range.second, "$locale")

            for (offset in 0 until HealthChartData.DAYS_PER_WEEK) {
                val day = saturdayDec26.plus(offset, DateTimeUnit.DAY)
                assertEquals(offset, HealthChartData.firstDayOfWeekOffset(day, locale), "$locale $day")
                assertEquals(saturdayDec26, HealthChartData.startOfWeek(day, locale), "$locale $day")
            }
            // Fri Dec 25 ends the preceding Sat..Fri week; Sat Jan 2 starts the next week.
            assertEquals(LocalDate(2026, 12, 19), HealthChartData.startOfWeek(LocalDate(2026, 12, 25), locale))
            assertEquals(saturdayJan2, HealthChartData.startOfWeek(saturdayJan2, locale), "$locale")
            assertEquals(6, HealthChartData.firstDayOfWeekOffset(fridayJan1, locale), "$locale")
        }
    }

    @Test
    fun `nextPeriodAnchor respects locale week boundaries on boundary days`() {
        // When today is Sun Dec 27, anchor Mon Dec 21:
        // - In US (Sun-start): Dec 21 is in prev week (Dec 20..26); Dec 27 starts the current week -> forward allowed.
        assertEquals(
            sundayDec27,
            HealthChartData.nextPeriodAnchor(
                anchorDate = LocalDate(2026, 12, 21),
                selectedTab = 1,
                today = sundayDec27,
                locale = sundayStartUs,
            ),
        )
        // - In Germany (Mon-start): Dec 21 and Sun Dec 27 are in the SAME week (Dec 21..27) -> no forward week.
        assertNull(
            HealthChartData.nextPeriodAnchor(
                anchorDate = LocalDate(2026, 12, 21),
                selectedTab = 1,
                today = sundayDec27,
                locale = mondayStartDe,
            ),
        )

        // When today is Sat Dec 26, anchor Sun Dec 20:
        // - In Sat-start: Dec 20 is in prev week (Dec 19..25); Sat Dec 26 starts the current week -> forward allowed.
        assertEquals(
            saturdayDec26,
            HealthChartData.nextPeriodAnchor(
                anchorDate = LocalDate(2026, 12, 20),
                selectedTab = 1,
                today = saturdayDec26,
                locale = saturdayStartOverride,
            ),
        )
        // - In US (Sun-start): Dec 20 and Sat Dec 26 are in the SAME week (Dec 20..26) -> no forward week.
        assertNull(
            HealthChartData.nextPeriodAnchor(
                anchorDate = LocalDate(2026, 12, 20),
                selectedTab = 1,
                today = saturdayDec26,
                locale = sundayStartUs,
            ),
        )
    }

    @Test
    fun `fillWeekSeries aligns a single Tuesday value to the locale slot index`() {
        val tuesdayData = mapOf(tuesdayRollover.toEpochDays() to (7500.0 to 0.0))

        val usSeries =
            HealthViewModel.fillWeekSeries(
                HealthChartData.startOfWeek(tuesdayRollover, sundayStartUs),
                tuesdayData,
            )
        assertEquals(7, usSeries.size)
        assertEquals(sundayDec27, usSeries[0].first)
        assertEquals(7500.0, usSeries[2].second)
        assertEquals(saturdayJan2, usSeries[6].first)

        val deSeries =
            HealthViewModel.fillWeekSeries(
                HealthChartData.startOfWeek(tuesdayRollover, mondayStartDe),
                tuesdayData,
            )
        assertEquals(7, deSeries.size)
        assertEquals(mondayDec28, deSeries[0].first)
        assertEquals(7500.0, deSeries[1].second)
        assertEquals(sundayJan3, deSeries[6].first)

        val satSeries =
            HealthViewModel.fillWeekSeries(
                HealthChartData.startOfWeek(tuesdayRollover, saturdayStartOverride),
                tuesdayData,
            )
        assertEquals(7, satSeries.size)
        assertEquals(saturdayDec26, satSeries[0].first)
        assertEquals(7500.0, satSeries[3].second)
        assertEquals(fridayJan1, satSeries[6].first)
    }
}
