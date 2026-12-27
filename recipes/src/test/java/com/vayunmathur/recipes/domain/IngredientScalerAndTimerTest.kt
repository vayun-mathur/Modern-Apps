package com.vayunmathur.recipes.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IngredientScalerAndTimerTest {
    @Test
    fun scalesFractionsUnicodeFractionsRangesAndDecimals() {
        assertEquals("3 cups flour", IngredientScaler.scaleLine("1 1/2 cups flour", 2.0))
        assertEquals("1/4 tsp salt", IngredientScaler.scaleLine("½ tsp salt", 0.5))
        assertEquals("3 cups milk", IngredientScaler.scaleLine("1½ cups milk", 2.0))
        assertEquals("4-6 cloves garlic", IngredientScaler.scaleLine("2-3 cloves garlic", 2.0))
        assertEquals("salt to taste", IngredientScaler.scaleLine("salt to taste", 2.0))
    }

    @Test
    fun extractsStepTimersInOrderIncludingCompoundAndRanges() {
        val timers =
            StepTimerParser.extractTimers(
                "Simmer for 1 hour 15 minutes, rest 30 seconds, then broil 3-4 mins until crisp.",
            )
        assertEquals(3, timers.size)
        assertEquals(4500L, timers[0].durationSeconds)
        assertEquals("1h 15m", timers[0].label)
        assertEquals(30L, timers[1].durationSeconds)
        assertEquals(240L, timers[2].durationSeconds)
        assertEquals("04:00", StepTimerParser.formatClock(240L))
        assertEquals("1:15:00", StepTimerParser.formatClock(4500L))
    }

    @Test
    fun formatsGroceryChecklistAndIsoDurations() {
        val checklist =
            GroceryFormatter.formatChecklist(
                title = "Lemon Salmon",
                servings = 4.0,
                scaledIngredients = listOf("4 salmon fillets", "3 tbsp olive oil"),
            )
        assertTrue(checklist.startsWith("Groceries — Lemon Salmon (4 servings)"))
        assertTrue(checklist.contains("- [ ] 4 salmon fillets"))
        assertTrue(checklist.contains("- [ ] 3 tbsp olive oil"))

        assertEquals(90, IsoDurationParser.parseToMinutes("PT1H30M"))
        assertEquals(45, IsoDurationParser.parseToMinutes("P0DT0H45M"))
        assertEquals("PT1H30M", IsoDurationParser.formatFromMinutes(90))
        assertEquals("PT25M", IsoDurationParser.formatFromMinutes(25))
    }
}
