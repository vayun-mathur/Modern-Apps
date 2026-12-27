package com.vayunmathur.health.intents

import android.content.Intent
import com.vayunmathur.library.intents.health.LogMealContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LogMealIntentTest {
    @Test
    fun roundTripsValidPayloadThroughHealthIntentContract() {
        val original =
            LogMealContract.Payload(
                title = "Grilled Chicken Bowl",
                servings = 1.5,
                caloriesKcal = 630.0,
                proteinGrams = 54.0,
                carbsGrams = 48.0,
                fatGrams = 22.5,
                fiberGrams = 7.5,
                sugarGrams = 4.5,
                sodiumMg = 690.0,
                mealType = LogMealContract.MealType.LUNCH,
            )
        val intent = LogMealContract.buildIntent(original)
        assertEquals(LogMealContract.HEALTH_PACKAGE, intent.`package`)
        assertEquals(LogMealContract.ACTION_LOG_MEAL, intent.action)

        val parsed = HealthIntentContract.parseLogMealIntent(intent)
        assertNotNull(parsed)
        assertEquals(original, parsed)
    }

    @Test
    fun rejectsWrongActionBlankTitleAndInvalidNumbers() {
        assertNull(HealthIntentContract.parseLogMealIntent(null))
        assertNull(HealthIntentContract.parseLogMealIntent(Intent(Intent.ACTION_VIEW)))

        val blankTitle = Intent(LogMealContract.ACTION_LOG_MEAL).putExtra(LogMealContract.EXTRA_TITLE, "   ")
        assertNull(HealthIntentContract.parseLogMealIntent(blankTitle))

        val controlChars = Intent(LogMealContract.ACTION_LOG_MEAL).putExtra(LogMealContract.EXTRA_TITLE, "Soup\u0007")
        assertNull(HealthIntentContract.parseLogMealIntent(controlChars))

        val negativeCalories =
            Intent(LogMealContract.ACTION_LOG_MEAL)
                .putExtra(LogMealContract.EXTRA_TITLE, "Salad")
                .putExtra(LogMealContract.EXTRA_CALORIES_KCAL, -10.0)
        assertNull(HealthIntentContract.parseLogMealIntent(negativeCalories))

        val zeroServings =
            Intent(LogMealContract.ACTION_LOG_MEAL)
                .putExtra(LogMealContract.EXTRA_TITLE, "Salad")
                .putExtra(LogMealContract.EXTRA_SERVINGS, 0.0)
        assertNull(HealthIntentContract.parseLogMealIntent(zeroServings))

        val nanProtein =
            Intent(LogMealContract.ACTION_LOG_MEAL)
                .putExtra(LogMealContract.EXTRA_TITLE, "Salad")
                .putExtra(LogMealContract.EXTRA_PROTEIN_GRAMS, Double.NaN)
        assertNull(HealthIntentContract.parseLogMealIntent(nanProtein))
    }

    @Test
    fun scalesPayloadMacrosProportionallyToServings() {
        val base =
            LogMealContract.Payload(
                title = "Oatmeal",
                servings = 2.0,
                caloriesKcal = 500.0,
                proteinGrams = 20.0,
                carbsGrams = 80.0,
                fatGrams = 10.0,
                fiberGrams = 8.0,
                sugarGrams = 12.0,
                sodiumMg = 200.0,
                mealType = LogMealContract.MealType.BREAKFAST,
            )
        val scaled = base.scaledToServings(1.0)
        assertEquals(1.0, scaled.servings, 0.0001)
        assertEquals(250.0, scaled.caloriesKcal, 0.0001)
        assertEquals(10.0, scaled.proteinGrams, 0.0001)
        assertEquals(40.0, scaled.carbsGrams, 0.0001)
        assertEquals(5.0, scaled.fatGrams, 0.0001)
        assertEquals(4.0, scaled.fiberGrams, 0.0001)
        assertEquals(6.0, scaled.sugarGrams, 0.0001)
        assertEquals(100.0, scaled.sodiumMg, 0.0001)
    }

    @Test
    fun mealTypeFromWireValueDefaultsToUnknown() {
        assertEquals(LogMealContract.MealType.DINNER, LogMealContract.MealType.fromWireValue(" DINNER "))
        assertEquals(LogMealContract.MealType.UNKNOWN, LogMealContract.MealType.fromWireValue("brunch"))
        assertEquals(LogMealContract.MealType.UNKNOWN, LogMealContract.MealType.fromWireValue(null))
    }
}
