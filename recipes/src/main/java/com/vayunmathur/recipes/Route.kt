package com.vayunmathur.recipes

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/** Navigation destinations for `:recipes`. Every dialog is modeled as a `DialogPage()` route. */
@Serializable
sealed interface Route : NavKey {
    /** Startup placeholder shown while Room and archive status hydrate. */
    @Serializable
    data object Loading : Route

    /** Primary recipe browse and search screen. */
    @Serializable
    data object RecipeList : Route

    /** Weekly 7-day meal planner with daily/weekly nutrition totals and `:todo` grocery sync. */
    @Serializable
    data object MealPlan : Route

    /** Recipe detail screen with serving scaler, nutrition macros, Health logging, and groceries. */
    @Serializable
    data class RecipeDetail(
        val recipeKey: String,
    ) : Route

    /** Dedicated hands-free Cook Mode with `FLAG_KEEP_SCREEN_ON` and inline step countdown timers. */
    @Serializable
    data class CookMode(
        val recipeKey: String,
        val scaleFactor: Double = 1.0,
    ) : Route

    /** Create (`recipeId == null`) or edit (`recipeId != null`) a custom user recipe. */
    @Serializable
    data class RecipeEditor(
        val recipeId: Long? = null,
    ) : Route

    /** Offline `.marecipes` SQLite + FTS5 archive download and status manager. */
    @Serializable
    data object Archive : Route

    /** Confirmation dialog before permanently deleting a user recipe. */
    @Serializable
    data class DeleteRecipeDialog(
        val recipeId: Long,
        val title: String,
    ) : Route

    /** Format picker dialog for exporting a recipe (Cooklang, JSON-LD, or Paprika). */
    @Serializable
    data class ExportFormatDialog(
        val recipeKey: String,
    ) : Route

    /** Dialog for assigning a 1-5 star rating and personal kitchen notes. */
    @Serializable
    data class RatingNotesDialog(
        val recipeKey: String,
    ) : Route

    /** Dialog for entering a custom serving count on [RecipeDetail]. */
    @Serializable
    data class CustomServingsDialog(
        val recipeKey: String,
        val currentServings: Double,
    ) : Route

    /** Dialog for assigning a recipe to a `(dateIso, mealSlotWire)` on [MealPlan]. */
    @Serializable
    data class AddMealPlanDialog(
        val dateIso: String,
        val mealSlotWire: String,
        val preselectedRecipeKey: String? = null,
    ) : Route

    /** Dialog for moving, rescaling, logging, or removing an existing planned meal entry. */
    @Serializable
    data class EditMealPlanDialog(
        val entryId: Long,
    ) : Route
}
