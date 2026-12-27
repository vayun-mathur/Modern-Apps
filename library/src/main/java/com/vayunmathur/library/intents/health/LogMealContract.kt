package com.vayunmathur.library.intents.health

import android.content.Intent

/**
 * Cross-app intent contract for logging a meal into `:health` (and Health Connect).
 *
 * Callers (such as `:recipes`) build an explicit-package [Intent] with [buildIntent] carrying
 * the meal's title, serving count, total nutrition macros for that serving count, and optional
 * meal type. `:health` validates every incoming intent via [parseIntent] before pre-filling
 * its meal-logging confirmation flow.
 */
object LogMealContract {
    /** Package name of the `:health` app that receives [ACTION_LOG_MEAL]. */
    const val HEALTH_PACKAGE = "com.vayunmathur.health"

    /** Implicit/package-addressed action handled by `:health`'s `MainActivity`. */
    const val ACTION_LOG_MEAL = "com.vayunmathur.health.action.LOG_MEAL"

    /** Meal title (non-blank string, max [MAX_TITLE_LENGTH] chars). */
    const val EXTRA_TITLE = "com.vayunmathur.health.extra.TITLE"

    /** Number of servings represented by the macro totals (> 0, <= [MAX_SERVINGS]). */
    const val EXTRA_SERVINGS = "com.vayunmathur.health.extra.SERVINGS"

    /** Total energy in kilocalories for [EXTRA_SERVINGS] servings. */
    const val EXTRA_CALORIES_KCAL = "com.vayunmathur.health.extra.CALORIES_KCAL"

    /** Total protein in grams for [EXTRA_SERVINGS] servings. */
    const val EXTRA_PROTEIN_GRAMS = "com.vayunmathur.health.extra.PROTEIN_GRAMS"

    /** Total carbohydrates in grams for [EXTRA_SERVINGS] servings. */
    const val EXTRA_CARBS_GRAMS = "com.vayunmathur.health.extra.CARBS_GRAMS"

    /** Total fat in grams for [EXTRA_SERVINGS] servings. */
    const val EXTRA_FAT_GRAMS = "com.vayunmathur.health.extra.FAT_GRAMS"

    /** Total dietary fiber in grams for [EXTRA_SERVINGS] servings. */
    const val EXTRA_FIBER_GRAMS = "com.vayunmathur.health.extra.FIBER_GRAMS"

    /** Total sugar in grams for [EXTRA_SERVINGS] servings. */
    const val EXTRA_SUGAR_GRAMS = "com.vayunmathur.health.extra.SUGAR_GRAMS"

    /** Total sodium in milligrams for [EXTRA_SERVINGS] servings. */
    const val EXTRA_SODIUM_MG = "com.vayunmathur.health.extra.SODIUM_MG"

    /** Optional meal type wire token (`unknown`, `breakfast`, `lunch`, `dinner`, `snack`). */
    const val EXTRA_MEAL_TYPE = "com.vayunmathur.health.extra.MEAL_TYPE"

    private const val MAX_TITLE_LENGTH = 200
    private const val MAX_SERVINGS = 100.0
    private const val MAX_CALORIES_KCAL = 50_000.0
    private const val MAX_MACRO_GRAMS = 10_000.0
    private const val MAX_SODIUM_MG = 100_000.0

    /** Meal classification aligned with Health Connect's `MealType` constants. */
    enum class MealType(
        val wireValue: String,
    ) {
        UNKNOWN("unknown"),
        BREAKFAST("breakfast"),
        LUNCH("lunch"),
        DINNER("dinner"),
        SNACK("snack"),
        ;

        /** Lookup helpers for [MealType]. */
        companion object {
            /** Decodes a wire string without throwing; unrecognised values map to [UNKNOWN]. */
            fun fromWireValue(raw: String?): MealType {
                val normalized = raw?.trim()?.lowercase() ?: return UNKNOWN
                return entries.firstOrNull { it.wireValue == normalized } ?: UNKNOWN
            }
        }
    }

    /**
     * Validated meal-logging payload. Nutrient values are the totals for [servings] servings.
     */
    data class Payload(
        val title: String,
        val servings: Double = 1.0,
        val caloriesKcal: Double = 0.0,
        val proteinGrams: Double = 0.0,
        val carbsGrams: Double = 0.0,
        val fatGrams: Double = 0.0,
        val fiberGrams: Double = 0.0,
        val sugarGrams: Double = 0.0,
        val sodiumMg: Double = 0.0,
        val mealType: MealType = MealType.UNKNOWN,
    ) {
        /** Returns a copy with all macro fields linearly scaled to [newServings]. */
        fun scaledToServings(newServings: Double): Payload {
            if (!newServings.isFinite() || newServings <= 0.0 || servings <= 0.0) return this
            val factor = newServings / servings
            return copy(
                servings = newServings,
                caloriesKcal = caloriesKcal * factor,
                proteinGrams = proteinGrams * factor,
                carbsGrams = carbsGrams * factor,
                fatGrams = fatGrams * factor,
                fiberGrams = fiberGrams * factor,
                sugarGrams = sugarGrams * factor,
                sodiumMg = sodiumMg * factor,
            )
        }
    }

    /** Builds a package-addressed [Intent] targeting `:health` for [payload]. */
    fun buildIntent(payload: Payload): Intent =
        Intent(ACTION_LOG_MEAL).apply {
            setPackage(HEALTH_PACKAGE)
            putExtra(EXTRA_TITLE, payload.title.trim().take(MAX_TITLE_LENGTH))
            putExtra(EXTRA_SERVINGS, payload.servings)
            putExtra(EXTRA_CALORIES_KCAL, payload.caloriesKcal)
            putExtra(EXTRA_PROTEIN_GRAMS, payload.proteinGrams)
            putExtra(EXTRA_CARBS_GRAMS, payload.carbsGrams)
            putExtra(EXTRA_FAT_GRAMS, payload.fatGrams)
            putExtra(EXTRA_FIBER_GRAMS, payload.fiberGrams)
            putExtra(EXTRA_SUGAR_GRAMS, payload.sugarGrams)
            putExtra(EXTRA_SODIUM_MG, payload.sodiumMg)
            putExtra(EXTRA_MEAL_TYPE, payload.mealType.wireValue)
        }

    /**
     * Validates an incoming [ACTION_LOG_MEAL] intent and returns a sanitised [Payload],
     * or `null` if the action does not match or required/numeric fields are invalid.
     */
    fun parseIntent(intent: Intent?): Payload? {
        if (intent == null || intent.action != ACTION_LOG_MEAL) return null
        val title = sanitizeTitle(intent.getStringExtra(EXTRA_TITLE)) ?: return null
        val servings =
            readPositiveBounded(intent, EXTRA_SERVINGS, default = 1.0, max = MAX_SERVINGS)
                ?: return null
        val calories =
            readNonNegativeBounded(intent, EXTRA_CALORIES_KCAL, MAX_CALORIES_KCAL)
                ?: return null
        val protein =
            readNonNegativeBounded(intent, EXTRA_PROTEIN_GRAMS, MAX_MACRO_GRAMS)
                ?: return null
        val carbs =
            readNonNegativeBounded(intent, EXTRA_CARBS_GRAMS, MAX_MACRO_GRAMS)
                ?: return null
        val fat =
            readNonNegativeBounded(intent, EXTRA_FAT_GRAMS, MAX_MACRO_GRAMS)
                ?: return null
        val fiber =
            readNonNegativeBounded(intent, EXTRA_FIBER_GRAMS, MAX_MACRO_GRAMS)
                ?: return null
        val sugar =
            readNonNegativeBounded(intent, EXTRA_SUGAR_GRAMS, MAX_MACRO_GRAMS)
                ?: return null
        val sodium =
            readNonNegativeBounded(intent, EXTRA_SODIUM_MG, MAX_SODIUM_MG)
                ?: return null
        val mealType = MealType.fromWireValue(intent.getStringExtra(EXTRA_MEAL_TYPE))
        return Payload(
            title = title,
            servings = servings,
            caloriesKcal = calories,
            proteinGrams = protein,
            carbsGrams = carbs,
            fatGrams = fat,
            fiberGrams = fiber,
            sugarGrams = sugar,
            sodiumMg = sodium,
            mealType = mealType,
        )
    }

    private fun sanitizeTitle(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty() || trimmed.length > MAX_TITLE_LENGTH) return null
        if (trimmed.any { it.isISOControl() }) return null
        return trimmed
    }

    private fun readPositiveBounded(
        intent: Intent,
        key: String,
        default: Double,
        max: Double,
    ): Double? {
        if (!intent.hasExtra(key)) return default
        val value = intent.getDoubleExtra(key, Double.NaN)
        return value.takeIf { it.isFinite() && it > 0.0 && it <= max }
    }

    private fun readNonNegativeBounded(
        intent: Intent,
        key: String,
        max: Double,
    ): Double? {
        if (!intent.hasExtra(key)) return 0.0
        val value = intent.getDoubleExtra(key, Double.NaN)
        return value.takeIf { it.isFinite() && it >= 0.0 && it <= max }
    }
}
