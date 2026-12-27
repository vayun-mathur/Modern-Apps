package com.vayunmathur.recipes.data

import androidx.room3.Entity
import androidx.room3.PrimaryKey
import com.vayunmathur.recipes.domain.RecipeItem
import com.vayunmathur.recipes.domain.RecipeNutrition
import com.vayunmathur.recipes.domain.RecipeSourceKind

/** Room 3 entity storing a user-created or imported recipe. */
@Entity(tableName = "UserRecipe")
data class UserRecipe(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val title: String,
    val description: String = "",
    val source: String = "",
    val cuisine: String = "",
    val category: String = "",
    val tags: List<String> = emptyList(),
    val prepMinutes: Int = 0,
    val cookMinutes: Int = 0,
    val totalMinutes: Int = 0,
    val servings: Double = 1.0,
    val ingredients: List<String> = emptyList(),
    val steps: List<String> = emptyList(),
    val caloriesKcal: Double? = null,
    val proteinGrams: Double? = null,
    val carbsGrams: Double? = null,
    val fatGrams: Double? = null,
    val fiberGrams: Double? = null,
    val sugarGrams: Double? = null,
    val sodiumMg: Double? = null,
    val updatedAtMillis: Long = 0L,
) {
    /** Converts this Room entity into the unified domain [RecipeItem]. */
    fun toRecipeItem(annotation: RecipeAnnotation? = null): RecipeItem =
        RecipeItem(
            key = RecipeItem.userKey(id),
            sourceKind = RecipeSourceKind.USER,
            rawId = id,
            title = title,
            description = description,
            source = source,
            cuisine = cuisine,
            category = category,
            tags = tags,
            prepMinutes = prepMinutes,
            cookMinutes = cookMinutes,
            totalMinutes = totalMinutes,
            servings = servings.takeIf { it > 0.0 } ?: 1.0,
            ingredients = ingredients,
            steps = steps,
            nutrition =
                RecipeNutrition(
                    caloriesKcal = caloriesKcal,
                    proteinGrams = proteinGrams,
                    carbsGrams = carbsGrams,
                    fatGrams = fatGrams,
                    fiberGrams = fiberGrams,
                    sugarGrams = sugarGrams,
                    sodiumMg = sodiumMg,
                ),
            isFavorite = annotation?.isFavorite ?: false,
            userRating = annotation?.rating,
            userNotes = annotation?.notes.orEmpty(),
        )

    /** Factory methods for converting domain models into [UserRecipe] rows. */
    companion object {
        fun fromRecipeItem(
            item: RecipeItem,
            nowMillis: Long,
        ): UserRecipe =
            UserRecipe(
                id = if (item.sourceKind == RecipeSourceKind.USER) item.rawId else 0L,
                title = item.title.trim(),
                description = item.description.trim(),
                source = item.source.trim(),
                cuisine = item.cuisine.trim(),
                category = item.category.trim(),
                tags =
                    item.tags
                        .map { it.trim().lowercase() }
                        .filter { it.isNotEmpty() }
                        .distinct(),
                prepMinutes = item.prepMinutes.coerceAtLeast(0),
                cookMinutes = item.cookMinutes.coerceAtLeast(0),
                totalMinutes = item.effectiveTotalMinutes.coerceAtLeast(0),
                servings = item.servings.takeIf { it.isFinite() && it > 0.0 } ?: 1.0,
                ingredients = item.ingredients.map { it.trim() }.filter { it.isNotEmpty() },
                steps = item.steps.map { it.trim() }.filter { it.isNotEmpty() },
                caloriesKcal = item.nutrition.caloriesKcal,
                proteinGrams = item.nutrition.proteinGrams,
                carbsGrams = item.nutrition.carbsGrams,
                fatGrams = item.nutrition.fatGrams,
                fiberGrams = item.nutrition.fiberGrams,
                sugarGrams = item.nutrition.sugarGrams,
                sodiumMg = item.nutrition.sodiumMg,
                updatedAtMillis = nowMillis,
            )
    }
}

/**
 * Room 3 entity storing per-recipe favorite status, 1-5 star rating, and personal kitchen notes.
 * Keyed by [RecipeItem.key] so annotations work identically across starter, archive, and user recipes.
 */
@Entity(tableName = "RecipeAnnotation")
data class RecipeAnnotation(
    @PrimaryKey
    val recipeKey: String,
    val isFavorite: Boolean = false,
    val rating: Int? = null,
    val notes: String = "",
    val updatedAtMillis: Long = 0L,
)
