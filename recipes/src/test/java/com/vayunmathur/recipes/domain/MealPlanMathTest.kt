package com.vayunmathur.recipes.domain

import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MealPlanMathTest {
    private val salmon = StarterRecipes.ALL[0] // 2 servings, 370 kcal, 35P, 3C, 24F per serving
    private val yogurt = StarterRecipes.ALL[2] // 1 serving, 415 kcal, 36P, 46C, 10.5F per serving

    @Test
    fun startOfWeekAlwaysResolvesToMonday() {
        assertEquals(LocalDate(2026, 12, 21), MealPlanMath.startOfWeek(LocalDate(2026, 12, 21))) // Mon
        assertEquals(LocalDate(2026, 12, 21), MealPlanMath.startOfWeek(LocalDate(2026, 12, 24))) // Thu
        assertEquals(LocalDate(2026, 12, 21), MealPlanMath.startOfWeek(LocalDate(2026, 12, 27))) // Sun
    }

    @Test
    fun weekDatesAndShiftWeekProduceExact7DayWindows() {
        val start = LocalDate(2026, 12, 21)
        val dates = MealPlanMath.weekDates(start)
        assertEquals(7, dates.size)
        assertEquals(LocalDate(2026, 12, 21), dates.first())
        assertEquals(LocalDate(2026, 12, 27), dates.last())

        assertEquals(LocalDate(2026, 12, 14), MealPlanMath.shiftWeek(start, -1))
        assertEquals(LocalDate(2026, 12, 28), MealPlanMath.shiftWeek(start, 1))
    }

    @Test
    fun entryNutritionScalesByRecipeServingsAndMultiplier() {
        // Salmon: 2 servings * 1.5x = 3 servings -> 3 * 370 = 1110 kcal, 105g P, 9g C, 72g F
        val totals = MealPlanMath.entryNutrition(salmon, servingsMultiplier = 1.5)
        assertEquals(1110.0, totals.caloriesKcal, 0.01)
        assertEquals(105.0, totals.proteinGrams, 0.01)
        assertEquals(9.0, totals.carbsGrams, 0.01)
        assertEquals(72.0, totals.fatGrams, 0.01)

        // Missing recipe yields zero totals cleanly
        assertTrue(MealPlanMath.entryNutrition(null, 2.0).isZero)
    }

    @Test
    fun sanitizeMultiplierGuardsNonFiniteAndExtremeValues() {
        assertEquals(1.0, MealPlanMath.sanitizeMultiplier(Double.NaN), 0.001)
        assertEquals(1.0, MealPlanMath.sanitizeMultiplier(-2.0), 0.001)
        assertEquals(0.25, MealPlanMath.sanitizeMultiplier(0.01), 0.001)
        assertEquals(20.0, MealPlanMath.sanitizeMultiplier(99.0), 0.001)
        assertEquals(2.0, MealPlanMath.sanitizeMultiplier(2.0), 0.001)
    }

    @Test
    fun summarizeWeekComputesDailySlotGroupingAndWeeklyTotals() {
        val weekStart = LocalDate(2026, 12, 21)
        val meals =
            listOf(
                PlannedMeal(
                    id = 1L,
                    dateIso = "2026-12-21",
                    slot = MealSlot.BREAKFAST,
                    recipeKey = yogurt.key,
                    recipeTitle = yogurt.title,
                    servingsMultiplier = 1.0,
                    recipe = yogurt,
                ),
                PlannedMeal(
                    id = 2L,
                    dateIso = "2026-12-21",
                    slot = MealSlot.DINNER,
                    recipeKey = salmon.key,
                    recipeTitle = salmon.title,
                    servingsMultiplier = 0.5, // 1 serving = 370 kcal
                    recipe = salmon,
                ),
                PlannedMeal(
                    id = 3L,
                    dateIso = "2026-12-23",
                    slot = MealSlot.DINNER,
                    recipeKey = salmon.key,
                    recipeTitle = salmon.title,
                    servingsMultiplier = 2.0, // 4 servings = 1480 kcal
                    recipe = salmon,
                ),
                // Outside this week -> ignored
                PlannedMeal(
                    id = 4L,
                    dateIso = "2026-12-28",
                    slot = MealSlot.LUNCH,
                    recipeKey = yogurt.key,
                    recipeTitle = yogurt.title,
                    servingsMultiplier = 1.0,
                    recipe = yogurt,
                ),
            )

        val summary = MealPlanMath.summarizeWeek(weekStart, meals)
        assertEquals(3, summary.totalMealCount)
        assertEquals(7, summary.days.size)

        val monday = summary.days[0]
        assertEquals(2, monday.mealCount)
        assertEquals(1, monday.entriesBySlot[MealSlot.BREAKFAST]?.size)
        assertEquals(1, monday.entriesBySlot[MealSlot.DINNER]?.size)
        assertEquals(415.0 + 370.0, monday.totals.caloriesKcal, 0.01)
        assertEquals(36.0 + 35.0, monday.totals.proteinGrams, 0.01)

        val tuesday = summary.days[1]
        assertEquals(0, tuesday.mealCount)
        assertTrue(tuesday.totals.isZero)

        val wednesday = summary.days[2]
        assertEquals(1480.0, wednesday.totals.caloriesKcal, 0.01)

        assertFalse(summary.weeklyTotals.isZero)
        assertEquals(415.0 + 370.0 + 1480.0, summary.weeklyTotals.caloriesKcal, 0.01)
        assertEquals(36.0 + 35.0 + 140.0, summary.weeklyTotals.proteinGrams, 0.01)
    }

    @Test
    fun mealSlotFromWireValueNeverThrows() {
        assertEquals(MealSlot.BREAKFAST, MealSlot.fromWireValue("breakfast"))
        assertEquals(MealSlot.LUNCH, MealSlot.fromWireValue(" LUNCH "))
        assertEquals(MealSlot.SNACK, MealSlot.fromWireValue("snack"))
        assertEquals(MealSlot.DINNER, MealSlot.fromWireValue("unknown_slot"))
        assertEquals(MealSlot.DINNER, MealSlot.fromWireValue(null))
    }
}
