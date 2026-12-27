package com.vayunmathur.recipes.platform

import com.vayunmathur.recipes.data.ArchiveInstallInfo
import com.vayunmathur.recipes.domain.ArchiveManifest
import com.vayunmathur.recipes.domain.MealPlanMath
import com.vayunmathur.recipes.domain.PlannedMeal
import com.vayunmathur.recipes.domain.RecipeFilter
import com.vayunmathur.recipes.domain.RecipeItem
import com.vayunmathur.recipes.domain.RecipeNutrition
import com.vayunmathur.recipes.domain.RecipeSourceKind
import com.vayunmathur.recipes.domain.WeekMealSummary
import kotlinx.datetime.LocalDate

/** Live state of an in-flight Cook Mode countdown timer. */
data class ActiveCookTimer(
    val id: String,
    val label: String,
    val totalSeconds: Long,
    val remainingSeconds: Long,
    val isRunning: Boolean,
) {
    val isFinished: Boolean get() = remainingSeconds <= 0L
}

/** Progress and status of checking/downloading the offline `.marecipes` archive. */
data class ArchiveDownloadState(
    val installedInfo: ArchiveInstallInfo = ArchiveInstallInfo(),
    val latestManifest: ArchiveManifest? = null,
    val isChecking: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
) {
    val progressFraction: Float?
        get() =
            if (isDownloading && totalBytes > 0L) {
                (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            } else {
                null
            }
}

/** Immutable top-level UI state rendered by `:recipes` screens. */
data class RecipesUiState(
    val hasLoaded: Boolean = false,
    val isSearching: Boolean = false,
    val query: String = "",
    val selectedFilter: RecipeFilter = RecipeFilter.ALL,
    val recipes: List<RecipeItem> = emptyList(),
    val archiveAvailable: Boolean = false,
    val archiveRecipeCount: Long = 0L,
    val activeTimers: List<ActiveCookTimer> = emptyList(),
)

/** Immutable state rendered by `MealPlanScreen` and its add/edit dialogs. */
data class MealPlanUiState(
    val weekStart: LocalDate,
    val weekSummary: WeekMealSummary = MealPlanMath.summarizeWeek(weekStart, emptyList()),
    val weekMeals: List<PlannedMeal> = emptyList(),
    val mergedGroceries: List<String> = emptyList(),
)

/** Editable form state for creating or updating a custom user recipe. */
data class RecipeEditorDraft(
    val recipeId: Long? = null,
    val title: String = "",
    val description: String = "",
    val cuisine: String = "",
    val category: String = "",
    val tagsText: String = "",
    val prepMinutesText: String = "",
    val cookMinutesText: String = "",
    val servingsText: String = "2",
    val ingredientsText: String = "",
    val stepsText: String = "",
    val caloriesText: String = "",
    val proteinText: String = "",
    val carbsText: String = "",
    val fatText: String = "",
    val fiberText: String = "",
    val sugarText: String = "",
    val sodiumText: String = "",
) {
    val isValid: Boolean
        get() =
            title.trim().isNotEmpty() &&
                ingredientsText.lines().any { it.isNotBlank() } &&
                stepsText.lines().any { it.isNotBlank() }

    /** Converts this validated draft into a domain [RecipeItem] ready for Room persistence. */
    fun toRecipeItem(): RecipeItem {
        val prep = prepMinutesText.trim().toIntOrNull()?.coerceAtLeast(0) ?: 0
        val cook = cookMinutesText.trim().toIntOrNull()?.coerceAtLeast(0) ?: 0
        val servings = servingsText.trim().toDoubleOrNull()?.takeIf { it > 0.0 } ?: 1.0
        val tags =
            tagsText
                .split(',')
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() }
                .distinct()
        return RecipeItem(
            key = RecipeItem.userKey(recipeId ?: 0L),
            sourceKind = RecipeSourceKind.USER,
            rawId = recipeId ?: 0L,
            title = title.trim(),
            description = description.trim(),
            cuisine = cuisine.trim(),
            category = category.trim(),
            tags = tags,
            prepMinutes = prep,
            cookMinutes = cook,
            totalMinutes = prep + cook,
            servings = servings,
            ingredients = ingredientsText.lines().map { it.trim() }.filter { it.isNotEmpty() },
            steps = stepsText.lines().map { it.trim() }.filter { it.isNotEmpty() },
            nutrition =
                RecipeNutrition(
                    caloriesKcal = caloriesText.trim().toDoubleOrNull()?.takeIf { it >= 0.0 },
                    proteinGrams = proteinText.trim().toDoubleOrNull()?.takeIf { it >= 0.0 },
                    carbsGrams = carbsText.trim().toDoubleOrNull()?.takeIf { it >= 0.0 },
                    fatGrams = fatText.trim().toDoubleOrNull()?.takeIf { it >= 0.0 },
                    fiberGrams = fiberText.trim().toDoubleOrNull()?.takeIf { it >= 0.0 },
                    sugarGrams = sugarText.trim().toDoubleOrNull()?.takeIf { it >= 0.0 },
                    sodiumMg = sodiumText.trim().toDoubleOrNull()?.takeIf { it >= 0.0 },
                ),
        )
    }

    /** Builds a [RecipeEditorDraft] pre-filled from an existing [RecipeItem]. */
    companion object {
        fun fromRecipe(recipe: RecipeItem): RecipeEditorDraft =
            RecipeEditorDraft(
                recipeId = if (recipe.isEditable) recipe.rawId else null,
                title = recipe.title,
                description = recipe.description,
                cuisine = recipe.cuisine,
                category = recipe.category,
                tagsText = recipe.tags.joinToString(", "),
                prepMinutesText =
                    recipe.prepMinutes
                        .takeIf { it > 0 }
                        ?.toString()
                        .orEmpty(),
                cookMinutesText =
                    recipe.cookMinutes
                        .takeIf { it > 0 }
                        ?.toString()
                        .orEmpty(),
                servingsText = formatEditableNumber(recipe.servings),
                ingredientsText = recipe.ingredients.joinToString("\n"),
                stepsText = recipe.steps.joinToString("\n"),
                caloriesText =
                    recipe.nutrition.caloriesKcal
                        ?.let(::formatEditableNumber)
                        .orEmpty(),
                proteinText =
                    recipe.nutrition.proteinGrams
                        ?.let(::formatEditableNumber)
                        .orEmpty(),
                carbsText =
                    recipe.nutrition.carbsGrams
                        ?.let(::formatEditableNumber)
                        .orEmpty(),
                fatText =
                    recipe.nutrition.fatGrams
                        ?.let(::formatEditableNumber)
                        .orEmpty(),
                fiberText =
                    recipe.nutrition.fiberGrams
                        ?.let(::formatEditableNumber)
                        .orEmpty(),
                sugarText =
                    recipe.nutrition.sugarGrams
                        ?.let(::formatEditableNumber)
                        .orEmpty(),
                sodiumText =
                    recipe.nutrition.sodiumMg
                        ?.let(::formatEditableNumber)
                        .orEmpty(),
            )

        private fun formatEditableNumber(value: Double): String {
            val asInt = value.toInt()
            return if (value == asInt.toDouble()) asInt.toString() else value.toString()
        }
    }
}
