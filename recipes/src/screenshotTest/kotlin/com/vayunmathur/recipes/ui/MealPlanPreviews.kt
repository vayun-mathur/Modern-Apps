package com.vayunmathur.recipes.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.recipes.R
import com.vayunmathur.recipes.Route
import com.vayunmathur.recipes.domain.GroceryMerger
import com.vayunmathur.recipes.domain.MealPlanMath
import com.vayunmathur.recipes.domain.MealSlot
import com.vayunmathur.recipes.domain.PlannedMeal
import com.vayunmathur.recipes.domain.StarterRecipes
import com.vayunmathur.recipes.platform.MealPlanUiState
import com.vayunmathur.recipes.ui.dialogs.AddMealPlanDialogActions
import com.vayunmathur.recipes.ui.dialogs.AddMealPlanDialogContent
import com.vayunmathur.recipes.ui.dialogs.AddMealPlanDialogState
import com.vayunmathur.recipes.ui.dialogs.EditMealPlanDialogActions
import com.vayunmathur.recipes.ui.dialogs.EditMealPlanDialogContent
import kotlinx.datetime.LocalDate

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val TALL_PHONE = "spec:width=411dp,height=1400dp,dpi=420"
private const val EXPANDED = "spec:width=1280dp,height=800dp,dpi=240"

private val FIXED_WEEK_START = LocalDate(2026, 12, 21)

/**
 * Store listing and translation screenshot previews for the Weekly Meal Planner, bottom nav bar,
 * meal-plan dialogs, and `:todo` grocery sync messages.
 */
class MealPlanPreviews {
    private val sampleMeals =
        listOf(
            PlannedMeal(
                id = 1L,
                dateIso = "2026-12-21",
                slot = MealSlot.BREAKFAST,
                recipeKey = StarterRecipes.ALL[2].key,
                recipeTitle = StarterRecipes.ALL[2].title,
                servingsMultiplier = 1.0,
                recipe = StarterRecipes.ALL[2],
            ),
            PlannedMeal(
                id = 2L,
                dateIso = "2026-12-21",
                slot = MealSlot.DINNER,
                recipeKey = StarterRecipes.ALL[0].key,
                recipeTitle = StarterRecipes.ALL[0].title,
                servingsMultiplier = 2.0,
                recipe = StarterRecipes.ALL[0],
            ),
            PlannedMeal(
                id = 3L,
                dateIso = "2026-12-22",
                slot = MealSlot.LUNCH,
                recipeKey = StarterRecipes.ALL[4].key,
                recipeTitle = StarterRecipes.ALL[4].title,
                servingsMultiplier = 1.0,
                recipe = StarterRecipes.ALL[4],
            ),
        )

    private val populatedState =
        MealPlanUiState(
            weekStart = FIXED_WEEK_START,
            weekSummary = MealPlanMath.summarizeWeek(FIXED_WEEK_START, sampleMeals),
            weekMeals = sampleMeals,
            mergedGroceries = GroceryMerger.mergePlannedMeals(sampleMeals),
        )

    private val noopActions =
        MealPlanScreenActions(
            onPreviousWeek = {},
            onNextWeek = {},
            onGoToToday = {},
            onAddToSlot = { _, _ -> },
            onEditMeal = {},
            onLogMealToHealth = {},
            onRemoveMeal = {},
            onAddWeekGroceries = {},
        )

    @PreviewTest
    @Preview(name = "6b-meal-plan", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview6bMealPlanStore() {
        DynamicTheme(darkTheme = true) {
            val backStack = rememberNavBackStack<Route>(Route.MealPlan)
            Box(Modifier.fillMaxSize()) {
                MealPlanScreen(state = populatedState, actions = noopActions)
                Box(Modifier.align(Alignment.BottomCenter)) {
                    RecipesBottomBar(backStack = backStack, currentPage = Route.MealPlan)
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "98-meal-plan-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98MealPlanEmpty() {
        DynamicTheme(darkTheme = true) {
            MealPlanScreen(
                state = MealPlanUiState(weekStart = FIXED_WEEK_START),
                actions = noopActions,
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-meal-plan-tablet", device = EXPANDED, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99MealPlanTablet() {
        DynamicTheme(darkTheme = true) {
            MealPlanScreen(state = populatedState, actions = noopActions)
        }
    }

    @PreviewTest
    @Preview(name = "100-add-meal-plan-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview100AddMealPlanDialog() {
        DynamicTheme(darkTheme = true) {
            AddMealPlanDialogContent(
                state =
                    AddMealPlanDialogState(
                        initialDateIso = "2026-12-21",
                        initialSlot = MealSlot.DINNER,
                        weekDates = MealPlanMath.weekDates(FIXED_WEEK_START),
                        recipes = StarterRecipes.ALL.take(4),
                        query = "",
                        preselectedRecipeKey = StarterRecipes.ALL.first().key,
                    ),
                actions =
                    AddMealPlanDialogActions(
                        onQueryChange = {},
                        onConfirm = { _, _, _, _ -> },
                        onDismiss = {},
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "101-edit-meal-plan-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview101EditMealPlanDialog() {
        DynamicTheme(darkTheme = true) {
            EditMealPlanDialogContent(
                meal = sampleMeals[1],
                weekDates = MealPlanMath.weekDates(FIXED_WEEK_START),
                actions =
                    EditMealPlanDialogActions(
                        onSave = { _, _, _ -> },
                        onLogToHealth = {},
                        onOpenRecipe = {},
                        onRemove = {},
                        onDismiss = {},
                    ),
            )
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @PreviewTest
    @Preview(name = "102-meal-plan-statuses", device = TALL_PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview102MealPlanStatuses() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.meal_plan_title)) { padding ->
                Column(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Snackbar { Text(pluralStringResource(R.plurals.meal_plan_meals_count, 1, 1)) }
                    Snackbar { Text(pluralStringResource(R.plurals.meal_plan_meals_count, 6, 6)) }
                    Snackbar { Text(stringResource(R.string.status_meal_planned, "Lemon Salmon")) }
                    Snackbar { Text(stringResource(R.string.status_meal_updated)) }
                    Snackbar { Text(stringResource(R.string.status_meal_removed)) }
                    Snackbar { Text(stringResource(R.string.error_meal_plan_empty_groceries)) }
                    Snackbar { Text(stringResource(R.string.status_todo_not_installed_fallback)) }
                }
            }
        }
    }
}
