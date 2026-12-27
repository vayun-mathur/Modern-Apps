package com.vayunmathur.recipes.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GroceryMergerTest {
    @Test
    fun mergesIdenticalUnitsAndPluralizesCleanly() {
        val merged =
            GroceryMerger.mergeLines(
                listOf(
                    "2 cups flour",
                    "1 cup flour",
                    "1/2 cup milk",
                    "½ cup milk",
                ),
            )
        assertEquals(listOf("3 cups flour", "1 cup milk"), merged)
    }

    @Test
    fun normalizesUnitAliasesAndKeepsDistinctUnitsSeparate() {
        val merged =
            GroceryMerger.mergeLines(
                listOf(
                    "1 tablespoon olive oil",
                    "2 tbsp olive oil",
                    "1 cup flour",
                    "200 grams flour",
                    "150 g flour",
                ),
            )
        assertEquals(
            listOf(
                "3 tbsp olive oil",
                "1 cup flour",
                "350 g flour",
            ),
            merged,
        )
    }

    @Test
    fun mergesCountItemsAndDeduplicatesUnquantifiedLines() {
        val merged =
            GroceryMerger.mergeLines(
                listOf(
                    "1 lemon",
                    "2 lemons",
                    "Salt to taste",
                    "salt to taste",
                    "2-3 cloves garlic",
                ),
            )
        assertEquals(
            listOf(
                "3 lemons",
                "Salt to taste",
                "2-3 cloves garlic",
            ),
            merged,
        )
    }

    @Test
    fun scalesAndMergesAcrossMultiplePlannedMeals() {
        val recipeA =
            RecipeItem(
                key = "user:1",
                sourceKind = RecipeSourceKind.USER,
                rawId = 1L,
                title = "Pancakes",
                servings = 2.0,
                ingredients = listOf("1 cup flour", "1 tbsp butter", "2 eggs"),
            )
        val recipeB =
            RecipeItem(
                key = "user:2",
                sourceKind = RecipeSourceKind.USER,
                rawId = 2L,
                title = "Waffles",
                servings = 2.0,
                ingredients = listOf("1 cup flour", "2 tablespoons butter", "1 egg"),
            )
        val meals =
            listOf(
                PlannedMeal(
                    id = 1L,
                    dateIso = "2026-12-21",
                    slot = MealSlot.BREAKFAST,
                    recipeKey = recipeA.key,
                    recipeTitle = recipeA.title,
                    servingsMultiplier = 2.0, // 2 cups flour, 2 tbsp butter, 4 eggs
                    recipe = recipeA,
                ),
                PlannedMeal(
                    id = 2L,
                    dateIso = "2026-12-22",
                    slot = MealSlot.BREAKFAST,
                    recipeKey = recipeB.key,
                    recipeTitle = recipeB.title,
                    servingsMultiplier = 1.0, // 1 cup flour, 2 tbsp butter, 1 egg
                    recipe = recipeB,
                ),
            )

        val merged = GroceryMerger.mergePlannedMeals(meals)
        assertEquals(listOf("3 cups flour", "4 tbsp butter", "5 eggs"), merged)
    }

    @Test
    fun ignoresBlankLinesAndMissingRecipes() {
        val missing =
            PlannedMeal(
                id = 99L,
                dateIso = "2026-12-21",
                slot = MealSlot.DINNER,
                recipeKey = "user:999",
                recipeTitle = "Deleted",
                servingsMultiplier = 1.0,
                recipe = null,
            )
        assertTrue(GroceryMerger.mergePlannedMeals(listOf(missing)).isEmpty())
        assertTrue(GroceryMerger.mergeLines(listOf("", "   ")).isEmpty())
    }
}
