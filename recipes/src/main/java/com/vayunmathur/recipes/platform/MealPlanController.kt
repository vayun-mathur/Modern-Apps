package com.vayunmathur.recipes.platform

import android.app.Application
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.recipes.R
import com.vayunmathur.recipes.data.MealPlanEntry
import com.vayunmathur.recipes.data.RecipeAnnotation
import com.vayunmathur.recipes.data.RecipesRepository
import com.vayunmathur.recipes.data.UserRecipe
import com.vayunmathur.recipes.domain.GroceryMerger
import com.vayunmathur.recipes.domain.MealPlanMath
import com.vayunmathur.recipes.domain.MealSlot
import com.vayunmathur.recipes.domain.PlannedMeal
import com.vayunmathur.recipes.domain.RecipeFilter
import com.vayunmathur.recipes.domain.RecipeItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/**
 * Coordinates Weekly Meal Planner state, week navigation, Room CRUD, and weekly grocery merging
 * on behalf of [RecipesViewModel].
 */
internal class MealPlanController(
    private val app: Application,
    private val scope: CoroutineScope,
    private val repository: RecipesRepository,
    archiveVersionBump: StateFlow<Long>,
) {
    private val weekStartFlow = MutableStateFlow(currentWeekStart())
    private val latestUsers = MutableStateFlow<List<UserRecipe>>(emptyList())
    private val latestAnnotations = MutableStateFlow<Map<String, RecipeAnnotation>>(emptyMap())

    private val _state = MutableStateFlow(MealPlanUiState(weekStart = weekStartFlow.value))
    val state: StateFlow<MealPlanUiState> = _state.asStateFlow()

    init {
        scope.launch {
            combine(
                repository.mealPlanFlow,
                repository.userRecipesFlow,
                repository.annotationsFlow,
                weekStartFlow,
                archiveVersionBump,
            ) { entries, users, annotations, weekStart, _ ->
                MealPlanInputs(entries, users, annotations.associateBy { it.recipeKey }, weekStart)
            }.collect { inputs ->
                latestUsers.value = inputs.users
                latestAnnotations.value = inputs.annotations
                val weekDates = MealPlanMath.weekDates(inputs.weekStart).map { it.toString() }.toSet()
                val weekEntries = inputs.entries.filter { it.dateIso in weekDates }
                val resolved =
                    repository.resolvePlannedMeals(
                        entries = weekEntries,
                        userRecipes = inputs.users,
                        annotations = inputs.annotations,
                    )
                val summary = MealPlanMath.summarizeWeek(inputs.weekStart, resolved)
                val groceries = GroceryMerger.mergePlannedMeals(resolved)
                _state.value =
                    MealPlanUiState(
                        weekStart = inputs.weekStart,
                        weekSummary = summary,
                        weekMeals = resolved,
                        mergedGroceries = groceries,
                    )
            }
        }
    }

    fun previousWeek() {
        weekStartFlow.value = MealPlanMath.shiftWeek(weekStartFlow.value, -1)
    }

    fun nextWeek() {
        weekStartFlow.value = MealPlanMath.shiftWeek(weekStartFlow.value, 1)
    }

    fun goToCurrentWeek() {
        weekStartFlow.value = currentWeekStart()
    }

    fun addPlannedMeal(
        dateIso: String,
        slot: MealSlot,
        recipe: RecipeItem,
        servingsMultiplier: Double,
    ) {
        scope.launch {
            repository.addMealPlanEntry(dateIso, slot, recipe, servingsMultiplier)
            AppMessages.show(app.getString(R.string.status_meal_planned, recipe.title))
        }
    }

    fun updatePlannedMeal(
        entryId: Long,
        dateIso: String,
        slot: MealSlot,
        servingsMultiplier: Double,
    ) {
        scope.launch {
            repository.updateMealPlanEntry(entryId, dateIso, slot, servingsMultiplier)
            AppMessages.show(app.getString(R.string.status_meal_updated))
        }
    }

    fun removePlannedMeal(entryId: Long) {
        scope.launch {
            repository.deleteMealPlanEntry(entryId)
            AppMessages.show(app.getString(R.string.status_meal_removed))
        }
    }

    /** Searches saved, starter, and installed archive recipes for the meal-plan picker dialog. */
    suspend fun searchRecipesForPicker(query: String): List<RecipeItem> =
        repository.searchRecipes(
            query = query,
            filter = RecipeFilter.ALL,
            userRecipes = latestUsers.value,
            annotations = latestAnnotations.value,
        )

    fun findMealInCurrentWeek(entryId: Long): PlannedMeal? = _state.value.weekMeals.firstOrNull { it.id == entryId }

    private fun currentWeekStart(): LocalDate {
        val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
        return MealPlanMath.startOfWeek(today)
    }

    private data class MealPlanInputs(
        val entries: List<MealPlanEntry>,
        val users: List<UserRecipe>,
        val annotations: Map<String, RecipeAnnotation>,
        val weekStart: LocalDate,
    )
}
