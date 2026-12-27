package com.vayunmathur.recipes.domain

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/** Meal slot within a calendar day on the Weekly Meal Planner. */
enum class MealSlot(
    val wireValue: String,
) {
    BREAKFAST("breakfast"),
    LUNCH("lunch"),
    DINNER("dinner"),
    SNACK("snack"),
    ;

    /** Non-throwing wire decoding helpers for [MealSlot]. */
    companion object {
        /** Decodes a persisted slot string without throwing; unrecognised values map to [DINNER]. */
        fun fromWireValue(raw: String?): MealSlot {
            val normalized = raw?.trim()?.lowercase() ?: return DINNER
            return entries.firstOrNull { it.wireValue == normalized } ?: DINNER
        }
    }
}

/** One planned meal entry resolved with its optional catalog/user [recipe]. */
data class PlannedMeal(
    val id: Long,
    val dateIso: String,
    val slot: MealSlot,
    val recipeKey: String,
    val recipeTitle: String,
    val servingsMultiplier: Double = 1.0,
    val recipe: RecipeItem? = null,
) {
    /** Total servings represented by this planned entry (`baseServings * servingsMultiplier`). */
    val effectiveServings: Double
        get() {
            val base = recipe?.servings?.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
            val mult = servingsMultiplier.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
            return (base * mult).coerceAtLeast(MIN_SERVINGS)
        }

    /** Constants for [PlannedMeal]. */
    companion object {
        private const val MIN_SERVINGS = 0.1
    }
}

/** Aggregate calorie and macro totals (kcal, protein, carbs, fat) for a meal, day, or week. */
data class NutritionTotals(
    val caloriesKcal: Double = 0.0,
    val proteinGrams: Double = 0.0,
    val carbsGrams: Double = 0.0,
    val fatGrams: Double = 0.0,
) {
    /** True when all four tracked totals are zero. */
    val isZero: Boolean
        get() = caloriesKcal == 0.0 && proteinGrams == 0.0 && carbsGrams == 0.0 && fatGrams == 0.0

    /** Returns the element-wise sum of this total and [other]. */
    operator fun plus(other: NutritionTotals): NutritionTotals =
        NutritionTotals(
            caloriesKcal = caloriesKcal + other.caloriesKcal,
            proteinGrams = proteinGrams + other.proteinGrams,
            carbsGrams = carbsGrams + other.carbsGrams,
            fatGrams = fatGrams + other.fatGrams,
        )
}

/** Grouped planned meals and computed macro totals for one calendar day. */
data class DayMealSummary(
    val date: LocalDate,
    val entriesBySlot: Map<MealSlot, List<PlannedMeal>>,
    val totals: NutritionTotals,
) {
    /** ISO-8601 `YYYY-MM-DD` key for [date]. */
    val dateIso: String get() = date.toString()

    /** Total number of planned meals on this day across all slots. */
    val mealCount: Int get() = entriesBySlot.values.sumOf { it.size }
}

/** 7-day weekly meal plan breakdown with daily and weekly nutrition totals. */
data class WeekMealSummary(
    val weekStart: LocalDate,
    val days: List<DayMealSummary>,
    val weeklyTotals: NutritionTotals,
    val totalMealCount: Int,
) {
    /** Final day (Sunday) of the 7-day window. */
    val weekEnd: LocalDate get() = weekStart.plus(DAYS_PER_WEEK - 1, DateTimeUnit.DAY)

    /** Constants for [WeekMealSummary]. */
    companion object {
        const val DAYS_PER_WEEK = 7
    }
}

/**
 * Pure date and nutrition math for `:recipes`'s Weekly Meal Planner.
 *
 * Every planned entry scales a recipe's base servings by `servingsMultiplier` (matching
 * `RecipeDetailScreen`), so both nutrition totals and merged grocery quantities scale in lockstep.
 */
object MealPlanMath {
    /** Quick-pick serving multiplier presets offered in the planner UI. */
    val PRESET_MULTIPLIERS: List<Double> = listOf(0.5, 1.0, 2.0, 3.0)

    private const val MIN_MULTIPLIER = 0.25
    private const val MAX_MULTIPLIER = 20.0

    /** Returns the Monday starting the ISO week containing [date]. */
    fun startOfWeek(date: LocalDate): LocalDate {
        val offsetDays = date.dayOfWeek.isoDayNumber - 1
        return date.minus(offsetDays, DateTimeUnit.DAY)
    }

    /** Returns the 7 consecutive calendar dates starting on [weekStart]. */
    fun weekDates(weekStart: LocalDate): List<LocalDate> =
        List(WeekMealSummary.DAYS_PER_WEEK) { offset -> weekStart.plus(offset, DateTimeUnit.DAY) }

    /** Shifts [weekStart] forward or backward by [weeksDelta] weeks. */
    fun shiftWeek(
        weekStart: LocalDate,
        weeksDelta: Int,
    ): LocalDate = weekStart.plus(weeksDelta * WeekMealSummary.DAYS_PER_WEEK, DateTimeUnit.DAY)

    /** Clamps a user-supplied servings multiplier to a finite safe range. */
    fun sanitizeMultiplier(multiplier: Double): Double =
        if (!multiplier.isFinite() || multiplier <= 0.0) {
            1.0
        } else {
            multiplier.coerceIn(MIN_MULTIPLIER, MAX_MULTIPLIER)
        }

    /**
     * Computes total calories and macros for one planned meal entry.
     *
     * Because [RecipeItem.nutrition] stores per-serving values, total entry macros multiply each
     * populated per-serving field by `recipe.servings * servingsMultiplier`.
     */
    fun entryNutrition(
        recipe: RecipeItem?,
        servingsMultiplier: Double,
    ): NutritionTotals {
        if (recipe == null) return NutritionTotals()
        val mult = sanitizeMultiplier(servingsMultiplier)
        val totalServings = (recipe.servings.takeIf { it.isFinite() && it > 0.0 } ?: 1.0) * mult
        val n = recipe.nutrition
        return NutritionTotals(
            caloriesKcal = ((n.caloriesKcal ?: 0.0) * totalServings).coerceAtLeast(0.0),
            proteinGrams = ((n.proteinGrams ?: 0.0) * totalServings).coerceAtLeast(0.0),
            carbsGrams = ((n.carbsGrams ?: 0.0) * totalServings).coerceAtLeast(0.0),
            fatGrams = ((n.fatGrams ?: 0.0) * totalServings).coerceAtLeast(0.0),
        )
    }

    /** Computes total calories and macros across [entries]. */
    fun dailyTotals(entries: List<PlannedMeal>): NutritionTotals {
        var acc = NutritionTotals()
        for (entry in entries) {
            acc += entryNutrition(entry.recipe, entry.servingsMultiplier)
        }
        return acc
    }

    /** Groups [entries] into the 7 days starting at [weekStart] and computes daily + weekly totals. */
    fun summarizeWeek(
        weekStart: LocalDate,
        entries: List<PlannedMeal>,
    ): WeekMealSummary {
        val dates = weekDates(weekStart)
        val byDate = entries.groupBy { it.dateIso }
        val daySummaries =
            dates.map { date ->
                val dayEntries = byDate[date.toString()].orEmpty()
                val grouped =
                    MealSlot.entries.associateWith { slot ->
                        dayEntries.filter { it.slot == slot }
                    }
                DayMealSummary(
                    date = date,
                    entriesBySlot = grouped,
                    totals = dailyTotals(dayEntries),
                )
            }
        var weeklyTotals = NutritionTotals()
        var mealCount = 0
        for (day in daySummaries) {
            weeklyTotals += day.totals
            mealCount += day.mealCount
        }
        return WeekMealSummary(
            weekStart = weekStart,
            days = daySummaries,
            weeklyTotals = weeklyTotals,
            totalMealCount = mealCount,
        )
    }
}
