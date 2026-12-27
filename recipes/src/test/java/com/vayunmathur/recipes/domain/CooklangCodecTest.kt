package com.vayunmathur.recipes.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CooklangCodecTest {
    @Test
    fun parsesYamlFrontmatterIngredientsCookwareTimersAndComments() {
        val raw =
            """
            ---
            title: Garlic Butter Shrimp
            cuisine: Italian
            course: Dinner
            tags: quick, seafood, high-protein
            prep time: 5 minutes
            cook time: 10 minutes
            servings: 2
            calories: 320 kcal
            protein: 34 g
            ---

            -- Melt butter first
            Heat @olive oil{1%tbsp} and @butter{2%tbsp} in a #large skillet{}.

            Add @garlic cloves{4} and @shrimp{350%g}, season with @salt, and cook for ~{4%minutes} [- until pink -].
            """.trimIndent()

        val parsed = CooklangCodec.parse(raw)
        assertNotNull(parsed)
        val recipe = parsed!!
        assertEquals("Garlic Butter Shrimp", recipe.title)
        assertEquals("Italian", recipe.cuisine)
        assertEquals("Dinner", recipe.category)
        assertEquals(5, recipe.prepMinutes)
        assertEquals(10, recipe.cookMinutes)
        assertEquals(15, recipe.effectiveTotalMinutes)
        assertEquals(2.0, recipe.servings, 0.001)
        assertEquals(320.0, recipe.nutrition.caloriesKcal!!, 0.001)
        assertEquals(34.0, recipe.nutrition.proteinGrams!!, 0.001)
        assertTrue(recipe.ingredients.contains("1 tbsp olive oil"))
        assertTrue(recipe.ingredients.contains("2 tbsp butter"))
        assertTrue(recipe.ingredients.contains("4 garlic cloves"))
        assertTrue(recipe.ingredients.contains("350 g shrimp"))
        assertTrue(recipe.ingredients.contains("salt"))
        assertEquals(2, recipe.steps.size)
        assertTrue(recipe.steps[0].contains("large skillet"))
        assertTrue(recipe.steps[1].contains("4 minutes"))
        assertTrue(!recipe.steps[1].contains("until pink"))
    }

    @Test
    fun parsesLegacyDoubleArrowMetadataAndRoundTrips() {
        val legacy =
            """
            >> title: Simple Toast
            >> servings: 1
            Toast @bread{2%slices} for ~{2%minutes} and spread @butter{1%tbsp}.
            """.trimIndent()
        val parsed = CooklangCodec.parse(legacy)!!
        assertEquals("Simple Toast", parsed.title)
        assertEquals(1.0, parsed.servings, 0.001)

        val serialized = CooklangCodec.serialize(StarterRecipes.ALL.first())
        assertTrue(serialized.contains("@olive oil{1 1/2%tbsp}"))
        assertTrue(serialized.contains("~{14%minutes}"))

        val reparsed = CooklangCodec.parse(serialized)!!
        assertEquals(StarterRecipes.ALL.first().title, reparsed.title)
        assertEquals(StarterRecipes.ALL.first().servings, reparsed.servings, 0.001)
        assertEquals(
            StarterRecipes.ALL
                .first()
                .nutrition.caloriesKcal!!,
            reparsed.nutrition.caloriesKcal!!,
            0.01,
        )
    }

    @Test
    fun returnsNullForBlankInput() {
        assertNull(CooklangCodec.parse("   \n  "))
    }
}
