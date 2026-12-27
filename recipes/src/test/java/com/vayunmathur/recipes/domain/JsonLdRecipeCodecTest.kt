package com.vayunmathur.recipes.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonLdRecipeCodecTest {
    @Test
    fun parsesGraphWithHowToSectionIsoDurationsAndNutrition() {
        val recipes = JsonLdRecipeCodec.parseAll(SAMPLE_GRAPH_JSON)
        assertEquals(1, recipes.size)
        val r = recipes.first()
        assertEquals("Roasted Tomato Soup", r.title)
        assertEquals("Chef Test", r.source)
        assertEquals("Italian", r.cuisine)
        assertEquals(15, r.prepMinutes)
        assertEquals(70, r.cookMinutes)
        assertEquals(85, r.effectiveTotalMinutes)
        assertEquals(4.0, r.servings, 0.001)
        assertEquals(3, r.ingredients.size)
        assertEquals(2, r.steps.size)
        assertEquals(210.0, r.nutrition.caloriesKcal!!, 0.001)
        assertEquals(6.5, r.nutrition.proteinGrams!!, 0.001)
        assertEquals(490.0, r.nutrition.sodiumMg!!, 0.001)
        assertEquals(4.8, r.catalogRating!!, 0.001)
        assertEquals(120, r.reviewCount)
    }

    @Test
    fun roundTripsSerializedRecipe() {
        val original = StarterRecipes.ALL.first()
        val jsonLd = JsonLdRecipeCodec.serialize(original)
        assertTrue(jsonLd.contains("\"@type\": \"Recipe\""))
        assertTrue(jsonLd.contains("\"prepTime\": \"PT8M\""))

        val parsed = JsonLdRecipeCodec.parseAll(jsonLd)
        assertEquals(1, parsed.size)
        assertEquals(original.title, parsed[0].title)
        assertEquals(original.ingredients, parsed[0].ingredients)
        assertEquals(original.steps, parsed[0].steps)
        assertEquals(original.nutrition.caloriesKcal!!, parsed[0].nutrition.caloriesKcal!!, 0.01)
    }

    @Test
    fun handlesInvalidJsonGracefully() {
        assertTrue(JsonLdRecipeCodec.parseAll("{not json").isEmpty())
    }

    private companion object {
        val SAMPLE_GRAPH_JSON =
            """
            {
              "@context": "https://schema.org",
              "@graph": [
                { "@type": "WebPage", "name": "Ignore Me" },
                {
                  "@type": ["Recipe"],
                  "name": "Roasted Tomato Soup",
                  "description": "Velvety oven-roasted tomato soup.",
                  "author": { "@type": "Person", "name": "Chef Test" },
                  "recipeCuisine": ["Italian"],
                  "recipeCategory": "Lunch",
                  "keywords": "vegetarian, soup, cozy",
                  "prepTime": "PT15M",
                  "cookTime": "PT1H10M",
                  "recipeYield": "4 bowls",
                  "recipeIngredient": ["1 kg Roma tomatoes", "4 cloves garlic", "2 cups broth"],
                  "recipeInstructions": [
                    {
                      "@type": "HowToSection",
                      "name": "Roast",
                      "itemListElement": [
                        { "@type": "HowToStep", "text": "Roast tomatoes for 45 minutes." },
                        { "@type": "HowToStep", "text": "Blend with warm broth for 2 minutes." }
                      ]
                    }
                  ],
                  "nutrition": {
                    "@type": "NutritionInformation",
                    "calories": "210 calories",
                    "proteinContent": "6.5 g",
                    "carbohydrateContent": "28 g",
                    "fatContent": "8 g",
                    "fiberContent": "5 g",
                    "sugarContent": "12 g",
                    "sodiumContent": "490 mg"
                  },
                  "aggregateRating": {
                    "@type": "AggregateRating",
                    "ratingValue": "4.8",
                    "ratingCount": "120"
                  }
                }
              ]
            }
            """.trimIndent()
    }
}
