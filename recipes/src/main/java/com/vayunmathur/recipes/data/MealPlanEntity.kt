package com.vayunmathur.recipes.data

import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Upsert
import com.vayunmathur.recipes.domain.MealPlanMath
import com.vayunmathur.recipes.domain.MealSlot
import com.vayunmathur.recipes.domain.PlannedMeal
import com.vayunmathur.recipes.domain.RecipeItem
import kotlinx.coroutines.flow.Flow

/**
 * Room 3 entity storing one recipe assigned to a `(dateIso, mealSlot)` on the Weekly Meal Planner.
 */
@Entity(
    tableName = "meal_plan_entries",
    indices = [Index(value = ["dateIso", "mealSlot"])],
)
data class MealPlanEntry(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val dateIso: String,
    val mealSlot: String,
    val recipeKey: String,
    val recipeTitle: String,
    val servingsMultiplier: Double = 1.0,
    val createdAtMillis: Long = 0L,
) {
    /** Converts this Room row into a domain [PlannedMeal] paired with its resolved [recipe]. */
    fun toPlannedMeal(recipe: RecipeItem?): PlannedMeal =
        PlannedMeal(
            id = id,
            dateIso = dateIso,
            slot = MealSlot.fromWireValue(mealSlot),
            recipeKey = recipeKey,
            recipeTitle = recipe?.title ?: recipeTitle,
            servingsMultiplier = MealPlanMath.sanitizeMultiplier(servingsMultiplier),
            recipe = recipe,
        )
}

/** Room 3 DAO for Weekly Meal Planner entries. */
@Dao
interface MealPlanDao {
    @Query("SELECT * FROM meal_plan_entries ORDER BY dateIso ASC, id ASC")
    fun getAllFlow(): Flow<List<MealPlanEntry>>

    @Query(
        "SELECT * FROM meal_plan_entries " +
            "WHERE dateIso BETWEEN :startIso AND :endIso ORDER BY dateIso ASC, id ASC",
    )
    fun getForDateRangeFlow(
        startIso: String,
        endIso: String,
    ): Flow<List<MealPlanEntry>>

    @Query("SELECT * FROM meal_plan_entries WHERE id = :id")
    suspend fun getById(id: Long): MealPlanEntry?

    @Upsert
    suspend fun upsert(entry: MealPlanEntry): Long

    @Query("DELETE FROM meal_plan_entries WHERE id = :id")
    suspend fun deleteById(id: Long): Int

    @Query("DELETE FROM meal_plan_entries WHERE dateIso BETWEEN :startIso AND :endIso")
    suspend fun deleteDateRange(
        startIso: String,
        endIso: String,
    ): Int
}
