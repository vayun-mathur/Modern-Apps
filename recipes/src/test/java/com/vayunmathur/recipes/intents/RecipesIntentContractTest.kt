package com.vayunmathur.recipes.intents

import android.content.Intent
import android.net.Uri
import com.vayunmathur.library.intents.health.LogMealContract
import com.vayunmathur.library.intents.todo.AddGroceryItemsContract
import com.vayunmathur.recipes.domain.MealSlot
import com.vayunmathur.recipes.domain.StarterRecipes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RecipesIntentContractTest {
    @Test
    fun buildsValidatedLogMealIntentForHealthConnect() {
        val salmon = StarterRecipes.ALL.first()
        val intent = RecipesIntentContract.buildLogMealIntent(salmon, scaledServings = 2.0)

        val parsed = LogMealContract.parseIntent(intent)
        assertNotNull(parsed)
        assertEquals(salmon.title, parsed!!.title)
        assertEquals(2.0, parsed.servings, 0.001)
        assertEquals(740.0, parsed.caloriesKcal, 0.01)
        assertEquals(70.0, parsed.proteinGrams, 0.01)
        assertEquals(LogMealContract.MealType.DINNER, parsed.mealType)
    }

    @Test
    fun buildsGroceryShareIntentWithScaledChecklist() {
        val salmon = StarterRecipes.ALL.first()
        val intent = RecipesIntentContract.buildGroceryShareIntent(salmon, scaleFactor = 2.0)
        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals("text/plain", intent.type)
        val body = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        assertTrue(body.contains("4 servings"))
        assertTrue(body.contains("- [ ] 4 salmon fillets"))
    }

    @Test
    fun validatesIncomingImportUrisAndRejectsDisallowedSchemes() {
        val validView = Intent(Intent.ACTION_VIEW, Uri.parse("content://docs/recipe.cook"))
        assertNotNull(RecipesIntentContract.parseImportUri(validView))

        val validSend =
            Intent(Intent.ACTION_SEND).apply {
                putExtra(Intent.EXTRA_STREAM, Uri.parse("content://docs/archive.paprikarecipes"))
            }
        assertNotNull(RecipesIntentContract.parseImportUri(validSend))

        val badScheme = Intent(Intent.ACTION_VIEW, Uri.parse("https://evil.example/recipe.cook"))
        assertNull(RecipesIntentContract.parseImportUri(badScheme))
    }

    @Test
    fun buildsValidatedTodoGroceryAndFallbackShareIntents() {
        val todoIntent =
            RecipesIntentContract.buildTodoGroceryIntent(
                items = listOf("3 cups flour", "2 lemons"),
                sourceLabel = "Meal Plan (Dec 21 – Dec 27)",
            )
        val parsed = AddGroceryItemsContract.parseIntent(todoIntent)
        assertNotNull(parsed)
        assertEquals(listOf("3 cups flour", "2 lemons"), parsed!!.items)
        assertEquals("Meal Plan (Dec 21 – Dec 27)", parsed.sourceLabel)

        val fallback =
            RecipesIntentContract.buildMergedGroceryShareIntent(
                title = "Meal Plan (Dec 21 – Dec 27)",
                items = listOf("3 cups flour", "2 lemons"),
            )
        assertEquals(Intent.ACTION_SEND, fallback.action)
        val body = fallback.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        assertTrue(body.contains("- [ ] 3 cups flour"))
        assertTrue(body.contains("- [ ] 2 lemons"))
    }

    @Test
    fun mapsMealSlotsToHealthConnectMealTypes() {
        assertEquals(LogMealContract.MealType.BREAKFAST, RecipesIntentContract.mealTypeForSlot(MealSlot.BREAKFAST))
        assertEquals(LogMealContract.MealType.LUNCH, RecipesIntentContract.mealTypeForSlot(MealSlot.LUNCH))
        assertEquals(LogMealContract.MealType.DINNER, RecipesIntentContract.mealTypeForSlot(MealSlot.DINNER))
        assertEquals(LogMealContract.MealType.SNACK, RecipesIntentContract.mealTypeForSlot(MealSlot.SNACK))
    }
}
