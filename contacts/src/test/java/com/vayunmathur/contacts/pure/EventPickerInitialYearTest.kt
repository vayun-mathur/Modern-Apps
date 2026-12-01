package com.vayunmathur.contacts.pure

import com.vayunmathur.contacts.ui.dialogs.NO_YEAR_PICKER_ANCHOR_YEAR
import com.vayunmathur.contacts.ui.dialogs.PICKER_FIRST_YEAR
import com.vayunmathur.contacts.ui.dialogs.PICKER_LAST_YEAR
import com.vayunmathur.contacts.ui.dialogs.pickerInitialYear
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate

/**
 * Regression for a year-less 29 February birthday landing on the wrong date.
 *
 * The picker wheel only offers 1900..2100, so a year-less birthday (stored on
 * the 1604 sentinel year, e.g. "--02-29") used to start the year wheel on its
 * first page, 1900. 1900 is not a leap year, so February's day wheel shrank to
 * 28 days and clamped the selected day before the user touched anything; a
 * contact whose birthday is 29 February (no year) came back as 28 February
 * 1900 when the user switched "include year" on and confirmed.
 */
class EventPickerInitialYearTest {

    @Test
    fun noYearLeapDayStartsOnALeapYearInWheelRange() {
        val year = pickerInitialYear(LocalDate(1604, 2, 29))
        assertTrue(year in PICKER_FIRST_YEAR..PICKER_LAST_YEAR)
        // The whole point: February of the starting year must have a 29th,
        // or the day wheel clamps the birthday to the 28th.
        assertEquals(29, LocalDate(year, 2, 29).day)
    }

    @Test
    fun wheelFirstYearIsNotALeapYear() {
        // Documents why starting on the wheel's first page was wrong for a
        // 29 February date: 1900 has no 29 February to select.
        assertEquals(1900, PICKER_FIRST_YEAR)
        assertFailsWith<IllegalArgumentException> { LocalDate(PICKER_FIRST_YEAR, 2, 29) }
    }

    @Test
    fun noYearOrdinaryDateKeepsMonthAndDayOnAnchorYear() {
        val anchor = pickerInitialYear(LocalDate(1604, 5, 4))
        assertEquals(NO_YEAR_PICKER_ANCHOR_YEAR, anchor)
        assertEquals(LocalDate(anchor, 5, 4), LocalDate(2000, 5, 4))
    }

    @Test
    fun datedLeapDayKeepsItsOwnYear() {
        assertEquals(2024, pickerInitialYear(LocalDate(2024, 2, 29)))
    }

    @Test
    fun datedOrdinaryDateKeepsItsOwnYear() {
        assertEquals(1990, pickerInitialYear(LocalDate(1990, 5, 4)))
    }
}
