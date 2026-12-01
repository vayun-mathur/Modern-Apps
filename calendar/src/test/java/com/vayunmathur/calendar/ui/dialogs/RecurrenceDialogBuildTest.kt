package com.vayunmathur.calendar.ui.dialogs

import com.vayunmathur.calendar.domain.RecurrenceParams
import com.vayunmathur.calendar.domain.RRule
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Confirming the recurrence dialog without changing the frequency or the
 * monthly/yearly preset must not rewrite a parsed rule from the start date
 * alone: fields the dialog cannot edit (ordinal BYDAY lists, multi-value
 * BYMONTHDAY, advanced BY lists) pass through untouched. Changing the preset
 * keeps the derived-from-start-date behaviour.
 */
class RecurrenceDialogBuildTest {

    private val zone = TimeZone.UTC

    private fun confirmUnchanged(input: String, start: LocalDate): String {
        val parsed = RRule.parse(input, zone)!!
        val params = RecurrenceParams.fromRRule(parsed)!!
        val yearlyOption = when {
            params.byWeekNo.isNotEmpty() -> 1
            params.byYearDay.isNotEmpty() -> 2
            else -> 0
        }
        val built = buildRecurrenceRule(
            freq = params.freq,
            interval = params.interval,
            endCondition = params.endCondition,
            daysOfWeek = params.daysOfWeek,
            monthlyOption = params.monthlyType,
            yearlyOption = yearlyOption,
            startDate = start,
            initial = params,
        )
        return built.asString(start, zone)
    }

    @Test
    fun `monthly multi ordinal BYDAY survives an unchanged confirm`() {
        for (input in listOf(
            "FREQ=MONTHLY;INTERVAL=1;BYDAY=2TU,4TU",
            "FREQ=MONTHLY;INTERVAL=1;BYDAY=1MO,-1FR",
            "FREQ=MONTHLY;INTERVAL=2;BYDAY=2TU,4TU;COUNT=10",
        )) {
            assertEquals(input, confirmUnchanged(input, LocalDate(2025, 1, 14)), input)
        }
    }

    @Test
    fun `monthly multi BYMONTHDAY survives an unchanged confirm`() {
        val input = "FREQ=MONTHLY;INTERVAL=1;BYMONTHDAY=1,15"
        assertEquals(input, confirmUnchanged(input, LocalDate(2025, 1, 1)))
    }

    @Test
    fun `monthly plain BYDAY survives an unchanged confirm`() {
        val input = "FREQ=MONTHLY;INTERVAL=1;BYDAY=MO,WE"
        assertEquals(input, confirmUnchanged(input, LocalDate(2025, 1, 6)))
    }

    @Test
    fun `yearly ordinal BYDAY survives an unchanged confirm`() {
        val result = confirmUnchanged(
            "FREQ=YEARLY;INTERVAL=1;BYDAY=20MO",
            LocalDate(2025, 1, 20),
        )
        assertTrue(result.contains("BYDAY=20MO"), result)
    }

    @Test
    fun `daily advanced BY lists survive an unchanged confirm`() {
        val result = confirmUnchanged(
            "FREQ=DAILY;INTERVAL=1;BYMONTH=6;BYSETPOS=1;WKST=SU",
            LocalDate(2025, 6, 2),
        )
        assertTrue(result.contains("BYMONTH=6"), result)
        assertTrue(result.contains("BYSETPOS=1"), result)
        assertTrue(result.contains("WKST=SU"), result)
    }

    @Test
    fun `changing the monthly preset still derives from the start date`() {
        val parsed = RRule.parse("FREQ=MONTHLY;INTERVAL=1;BYDAY=2TU,4TU", zone)!!
        val params = RecurrenceParams.fromRRule(parsed)!!
        val built = buildRecurrenceRule(
            freq = "months",
            interval = 1,
            endCondition = RRule.EndCondition.Never,
            daysOfWeek = emptyList(),
            monthlyOption = 0,
            yearlyOption = 0,
            startDate = LocalDate(2025, 1, 14),
            initial = params,
        )
        val result = built.asString(LocalDate(2025, 1, 14), zone)
        assertTrue(result.contains("BYMONTHDAY=14"), result)
        assertFalse(result.contains("4TU"), result)
    }

    @Test
    fun `an unchanged confirm still applies a new interval and end condition`() {
        val parsed = RRule.parse("FREQ=MONTHLY;INTERVAL=1;BYDAY=2TU,4TU", zone)!!
        val params = RecurrenceParams.fromRRule(parsed)!!
        val built = buildRecurrenceRule(
            freq = "months",
            interval = 3,
            endCondition = RRule.EndCondition.Count(5),
            daysOfWeek = emptyList(),
            monthlyOption = params.monthlyType,
            yearlyOption = 0,
            startDate = LocalDate(2025, 1, 14),
            initial = params,
        )
        val result = built.asString(LocalDate(2025, 1, 14), zone)
        assertTrue(result.contains("INTERVAL=3"), result)
        assertTrue(result.contains("BYDAY=2TU,4TU"), result)
        assertTrue(result.contains("COUNT=5"), result)
    }
}
