package com.vayunmathur.recipes.ui

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.recipes.Route
import com.vayunmathur.recipes.domain.MealPlanMath
import com.vayunmathur.recipes.domain.MealSlot
import com.vayunmathur.recipes.domain.RecipeItem
import com.vayunmathur.recipes.platform.RecipesViewModel
import com.vayunmathur.recipes.ui.dialogs.AddMealPlanDialogActions
import com.vayunmathur.recipes.ui.dialogs.AddMealPlanDialogContent
import com.vayunmathur.recipes.ui.dialogs.AddMealPlanDialogState
import com.vayunmathur.recipes.ui.dialogs.CustomServingsDialogContent
import com.vayunmathur.recipes.ui.dialogs.DeleteRecipeDialogContent
import com.vayunmathur.recipes.ui.dialogs.EditMealPlanDialogActions
import com.vayunmathur.recipes.ui.dialogs.EditMealPlanDialogContent
import com.vayunmathur.recipes.ui.dialogs.ExportFormatDialogContent
import com.vayunmathur.recipes.ui.dialogs.RatingNotesDialogContent

/** True when this destination renders as a `DialogPage()` above an underlying screen. */
internal fun Route.isDialogRoute(): Boolean =
    this is Route.DeleteRecipeDialog ||
        this is Route.ExportFormatDialog ||
        this is Route.RatingNotesDialog ||
        this is Route.CustomServingsDialog ||
        this is Route.AddMealPlanDialog ||
        this is Route.EditMealPlanDialog

/** Registers all `DialogPage()` route entries for `:recipes`. */
internal fun EntryProviderScope<Route>.recipesDialogEntries(
    backStack: NavBackStack<Route>,
    viewModel: RecipesViewModel,
    hostActions: RecipesNavHostActions,
) {
    entry<Route.DeleteRecipeDialog>(metadata = DialogPage()) { route ->
        DeleteRecipeDialogContent(
            recipeTitle = route.title,
            onConfirm = {
                viewModel.deleteUserRecipe(route.recipeId) {
                    backStack.pop()
                    if (backStack.last() is Route.RecipeDetail) backStack.pop()
                }
            },
            onDismiss = { backStack.pop() },
        )
    }

    entry<Route.ExportFormatDialog>(metadata = DialogPage()) { route ->
        ExportFormatDialogContent(
            onPickFormat = { format ->
                backStack.pop()
                hostActions.onStartExport(route.recipeKey, format)
            },
            onDismiss = { backStack.pop() },
        )
    }

    entry<Route.RatingNotesDialog>(metadata = DialogPage()) { route ->
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        var loaded by remember(route.recipeKey) {
            mutableStateOf(uiState.recipes.firstOrNull { it.key == route.recipeKey })
        }
        LaunchedEffect(route.recipeKey) {
            if (loaded == null) loaded = viewModel.loadRecipe(route.recipeKey)
        }
        RatingNotesDialogContent(
            initialRating = loaded?.userRating,
            initialNotes = loaded?.userNotes.orEmpty(),
            onSave = { rating, notes ->
                viewModel.saveRatingAndNotes(route.recipeKey, rating, notes)
                backStack.pop()
            },
            onDismiss = { backStack.pop() },
        )
    }

    entry<Route.CustomServingsDialog>(metadata = DialogPage()) { route ->
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        var baseServings by remember(route.recipeKey) {
            mutableDoubleStateOf(uiState.recipes.firstOrNull { it.key == route.recipeKey }?.servings ?: 1.0)
        }
        LaunchedEffect(route.recipeKey) {
            viewModel.loadRecipe(route.recipeKey)?.let { baseServings = it.servings }
        }
        CustomServingsDialogContent(
            currentServings = route.currentServings,
            onApply = { desired ->
                val safeBase = baseServings.takeIf { it > 0.0 } ?: 1.0
                hostActions.setScaleFactor(route.recipeKey, desired / safeBase)
                backStack.pop()
            },
            onDismiss = { backStack.pop() },
        )
    }

    mealPlanDialogEntries(backStack, viewModel, hostActions)
}

private fun EntryProviderScope<Route>.mealPlanDialogEntries(
    backStack: NavBackStack<Route>,
    viewModel: RecipesViewModel,
    hostActions: RecipesNavHostActions,
) {
    entry<Route.AddMealPlanDialog>(metadata = DialogPage()) { route ->
        val mealPlanState by viewModel.mealPlanState.collectAsStateWithLifecycle()
        var pickerQuery by remember(route) { mutableStateOf("") }
        var pickerRecipes by remember(route) { mutableStateOf<List<RecipeItem>>(emptyList()) }
        LaunchedEffect(route, pickerQuery) {
            val found = viewModel.mealPlan.searchRecipesForPicker(pickerQuery)
            val preKey = route.preselectedRecipeKey
            pickerRecipes =
                if (preKey != null && found.none { it.key == preKey }) {
                    val pre = viewModel.loadRecipe(preKey)
                    if (pre != null) listOf(pre) + found else found
                } else {
                    found
                }
        }
        AddMealPlanDialogContent(
            state =
                AddMealPlanDialogState(
                    initialDateIso = route.dateIso,
                    initialSlot = MealSlot.fromWireValue(route.mealSlotWire),
                    weekDates = MealPlanMath.weekDates(mealPlanState.weekStart),
                    recipes = pickerRecipes,
                    query = pickerQuery,
                    preselectedRecipeKey = route.preselectedRecipeKey,
                ),
            actions =
                AddMealPlanDialogActions(
                    onQueryChange = { pickerQuery = it },
                    onConfirm = { dateIso, slot, recipe, multiplier ->
                        viewModel.mealPlan.addPlannedMeal(dateIso, slot, recipe, multiplier)
                        backStack.pop()
                    },
                    onDismiss = { backStack.pop() },
                ),
        )
    }

    entry<Route.EditMealPlanDialog>(metadata = DialogPage()) { route ->
        val mealPlanState by viewModel.mealPlanState.collectAsStateWithLifecycle()
        val meal =
            mealPlanState.weekMeals.firstOrNull { it.id == route.entryId }
                ?: viewModel.mealPlan.findMealInCurrentWeek(route.entryId)
        if (meal == null) {
            LaunchedEffect(route.entryId) { backStack.pop() }
        } else {
            EditMealPlanDialogContent(
                meal = meal,
                weekDates = MealPlanMath.weekDates(mealPlanState.weekStart),
                actions =
                    EditMealPlanDialogActions(
                        onSave = { dateIso, slot, multiplier ->
                            viewModel.mealPlan.updatePlannedMeal(meal.id, dateIso, slot, multiplier)
                            backStack.pop()
                        },
                        onLogToHealth = {
                            backStack.pop()
                            hostActions.onLogPlannedMealToHealth(meal)
                        },
                        onOpenRecipe = {
                            backStack.pop()
                            backStack.add(Route.RecipeDetail(meal.recipeKey))
                        },
                        onRemove = {
                            viewModel.mealPlan.removePlannedMeal(meal.id)
                            backStack.pop()
                        },
                        onDismiss = { backStack.pop() },
                    ),
            )
        }
    }
}
