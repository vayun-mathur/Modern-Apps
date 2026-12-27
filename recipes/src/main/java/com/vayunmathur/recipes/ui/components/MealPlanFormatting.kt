package com.vayunmathur.recipes.ui.components

import com.vayunmathur.recipes.R
import com.vayunmathur.recipes.domain.IngredientScaler
import com.vayunmathur.recipes.domain.MealSlot
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month

/** Short display formatting helpers shared by the Weekly Meal Planner UI components and dialogs. */
internal object MealPlanFormatting {
    /** Formats a [LocalDate] as `"Dec 21"`. */
    fun formatMonthDay(date: LocalDate): String = "${shortMonth(date.month)} ${date.day}"

    /** Formats a [LocalDate] as `"Mon, Dec 21"`. */
    fun formatDayHeader(date: LocalDate): String = "${shortDayOfWeek(date.dayOfWeek)}, ${formatMonthDay(date)}"

    /** Formats a [LocalDate] as `"Mon 21"` for compact day selector chips. */
    fun formatChipDay(date: LocalDate): String = "${shortDayOfWeek(date.dayOfWeek)} ${date.day}"

    /** Formats a preset or custom multiplier chip label (e.g. `0.5×`, `1×`, `2×`, `3×`). */
    fun formatMultiplier(multiplier: Double): String = "${IngredientScaler.formatQuantity(multiplier)}×"

    /** Returns the string resource ID for [slot]. */
    fun slotLabelRes(slot: MealSlot): Int =
        when (slot) {
            MealSlot.BREAKFAST -> R.string.meal_slot_breakfast
            MealSlot.LUNCH -> R.string.meal_slot_lunch
            MealSlot.DINNER -> R.string.meal_slot_dinner
            MealSlot.SNACK -> R.string.meal_slot_snack
        }

    private fun shortDayOfWeek(dow: DayOfWeek): String =
        when (dow) {
            DayOfWeek.MONDAY -> "Mon"
            DayOfWeek.TUESDAY -> "Tue"
            DayOfWeek.WEDNESDAY -> "Wed"
            DayOfWeek.THURSDAY -> "Thu"
            DayOfWeek.FRIDAY -> "Fri"
            DayOfWeek.SATURDAY -> "Sat"
            DayOfWeek.SUNDAY -> "Sun"
        }

    private fun shortMonth(month: Month): String =
        when (month) {
            Month.JANUARY -> "Jan"
            Month.FEBRUARY -> "Feb"
            Month.MARCH -> "Mar"
            Month.APRIL -> "Apr"
            Month.MAY -> "May"
            Month.JUNE -> "Jun"
            Month.JULY -> "Jul"
            Month.AUGUST -> "Aug"
            Month.SEPTEMBER -> "Sep"
            Month.OCTOBER -> "Oct"
            Month.NOVEMBER -> "Nov"
            Month.DECEMBER -> "Dec"
        }
}
