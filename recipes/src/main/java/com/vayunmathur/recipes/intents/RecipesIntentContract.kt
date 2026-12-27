package com.vayunmathur.recipes.intents

import android.content.Intent
import android.net.Uri
import android.os.Build
import com.vayunmathur.library.intents.health.LogMealContract
import com.vayunmathur.library.intents.todo.AddGroceryItemsContract
import com.vayunmathur.recipes.domain.GroceryFormatter
import com.vayunmathur.recipes.domain.IngredientScaler
import com.vayunmathur.recipes.domain.MealSlot
import com.vayunmathur.recipes.domain.RecipeItem

/**
 * Validated intent contracts for `:recipes` entry points and outbound cross-app handoffs
 * (`:health` meal logging via [LogMealContract] and `:todo` grocery checklist sharing).
 */
object RecipesIntentContract {
    /** Supported incoming URI schemes for recipe file imports. */
    private val ALLOWED_SCHEMES = setOf("content", "file")

    /** Extracts a validated recipe import [Uri] from an incoming `ACTION_VIEW` or `ACTION_SEND` intent. */
    fun parseImportUri(intent: Intent?): Uri? {
        if (intent == null) return null
        val uri =
            when (intent.action) {
                Intent.ACTION_VIEW -> intent.data
                Intent.ACTION_SEND -> readStreamUri(intent)
                else -> null
            } ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        return uri.takeIf { scheme in ALLOWED_SCHEMES }
    }

    /**
     * Builds a validated [LogMealContract] intent targeting `:health` using the recipe's
     * scaled serving count and total scaled nutrition macros.
     */
    fun buildLogMealIntent(
        recipe: RecipeItem,
        scaledServings: Double,
        mealTypeOverride: LogMealContract.MealType? = null,
    ): Intent {
        val safeServings = scaledServings.takeIf { it.isFinite() && it > 0.0 } ?: recipe.servings
        val scaledMacros = recipe.nutrition.scaledBy(safeServings)
        val payload =
            LogMealContract.Payload(
                title = recipe.title,
                servings = safeServings,
                caloriesKcal = (scaledMacros.caloriesKcal ?: 0.0).coerceAtLeast(0.0),
                proteinGrams = (scaledMacros.proteinGrams ?: 0.0).coerceAtLeast(0.0),
                carbsGrams = (scaledMacros.carbsGrams ?: 0.0).coerceAtLeast(0.0),
                fatGrams = (scaledMacros.fatGrams ?: 0.0).coerceAtLeast(0.0),
                fiberGrams = (scaledMacros.fiberGrams ?: 0.0).coerceAtLeast(0.0),
                sugarGrams = (scaledMacros.sugarGrams ?: 0.0).coerceAtLeast(0.0),
                sodiumMg = (scaledMacros.sodiumMg ?: 0.0).coerceAtLeast(0.0),
                mealType = mealTypeOverride ?: inferMealType(recipe.category, recipe.tags),
            )
        return LogMealContract.buildIntent(payload)
    }

    /** Maps a Weekly Meal Planner [MealSlot] to Health Connect's [LogMealContract.MealType]. */
    fun mealTypeForSlot(slot: MealSlot): LogMealContract.MealType =
        when (slot) {
            MealSlot.BREAKFAST -> LogMealContract.MealType.BREAKFAST
            MealSlot.LUNCH -> LogMealContract.MealType.LUNCH
            MealSlot.DINNER -> LogMealContract.MealType.DINNER
            MealSlot.SNACK -> LogMealContract.MealType.SNACK
        }

    /** Builds a validated [AddGroceryItemsContract] intent targeting `:todo`'s Grocery smart view. */
    fun buildTodoGroceryIntent(
        items: List<String>,
        sourceLabel: String = "",
    ): Intent? =
        AddGroceryItemsContract.buildIntent(
            AddGroceryItemsContract.Payload(items = items, sourceLabel = sourceLabel),
        )

    /** Builds a plain-text `ACTION_SEND` fallback intent for an already-merged grocery list. */
    fun buildMergedGroceryShareIntent(
        title: String,
        items: List<String>,
    ): Intent {
        val body = GroceryFormatter.formatMergedChecklist(title = title, mergedItems = items)
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, body)
        }
    }

    /** Builds an `ACTION_SEND` plain-text grocery checklist intent ready for `:todo`. */
    fun buildGroceryShareIntent(
        recipe: RecipeItem,
        scaleFactor: Double,
    ): Intent {
        val scaledServings =
            (recipe.servings * scaleFactor).takeIf { it.isFinite() && it > 0.0 }
                ?: recipe.servings
        val scaledIngredients = IngredientScaler.scaleIngredients(recipe.ingredients, scaleFactor)
        val text =
            GroceryFormatter.formatChecklist(
                title = recipe.title,
                servings = scaledServings,
                scaledIngredients = scaledIngredients,
            )
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, recipe.title)
            putExtra(Intent.EXTRA_TEXT, text)
        }
    }

    /** Infers a default [LogMealContract.MealType] from a recipe's category and tags. */
    fun inferMealType(
        category: String,
        tags: List<String>,
    ): LogMealContract.MealType {
        val haystack = (listOf(category) + tags).map { it.trim().lowercase() }
        return when {
            haystack.any { "breakfast" in it || "brunch" in it } -> LogMealContract.MealType.BREAKFAST
            haystack.any { "lunch" in it } -> LogMealContract.MealType.LUNCH
            haystack.any { "dinner" in it || "supper" in it || "main" in it } -> LogMealContract.MealType.DINNER
            haystack.any { "snack" in it || "dessert" in it || "appetizer" in it } -> LogMealContract.MealType.SNACK
            else -> LogMealContract.MealType.UNKNOWN
        }
    }

    @Suppress("DEPRECATION")
    private fun readStreamUri(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
}
