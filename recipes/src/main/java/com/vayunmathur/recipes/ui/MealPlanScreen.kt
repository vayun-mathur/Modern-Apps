package com.vayunmathur.recipes.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconShoppingCart
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.recipes.R
import com.vayunmathur.recipes.domain.MealSlot
import com.vayunmathur.recipes.domain.PlannedMeal
import com.vayunmathur.recipes.platform.MealPlanUiState
import com.vayunmathur.recipes.ui.components.MealPlanDayActions
import com.vayunmathur.recipes.ui.components.MealPlanDayCard
import com.vayunmathur.recipes.ui.components.MealPlanWeekSummaryCard

/** Callbacks surfaced by [MealPlanScreen]. */
data class MealPlanScreenActions(
    val onPreviousWeek: () -> Unit,
    val onNextWeek: () -> Unit,
    val onGoToToday: () -> Unit,
    val onAddToSlot: (dateIso: String, slot: MealSlot) -> Unit,
    val onEditMeal: (PlannedMeal) -> Unit,
    val onLogMealToHealth: (PlannedMeal) -> Unit,
    val onRemoveMeal: (PlannedMeal) -> Unit,
    val onAddWeekGroceries: () -> Unit,
)

/**
 * Weekly Meal Planner screen showing a 7-day weekly grid/agenda with previous/next week
 * navigation, daily and weekly nutrition macro totals, 1-tap "Log to Health" per planned meal,
 * and 1-tap "Add Week's Groceries to Todo" syncing merged ingredients into `:todo`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MealPlanScreen(
    state: MealPlanUiState,
    actions: MealPlanScreenActions,
) {
    val expanded = isExpandedWidth()
    val hasGroceries = state.mergedGroceries.isNotEmpty()
    val dayActions =
        MealPlanDayActions(
            onAddToSlot = actions.onAddToSlot,
            onEditMeal = actions.onEditMeal,
            onLogMealToHealth = actions.onLogMealToHealth,
            onRemoveMeal = actions.onRemoveMeal,
        )

    LazyListScaffold(
        title = stringResource(R.string.meal_plan_title),
        actions = {
            IconButton(
                onClick = actions.onAddWeekGroceries,
                enabled = hasGroceries,
            ) {
                IconShoppingCart()
            }
        },
        horizontalPadding = 16.dp,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        refreshEnabled = false,
    ) {
        item(key = "week-summary") {
            MealPlanWeekSummaryCard(
                summary = state.weekSummary,
                hasGroceries = hasGroceries,
                onPreviousWeek = actions.onPreviousWeek,
                onNextWeek = actions.onNextWeek,
                onGoToToday = actions.onGoToToday,
                onAddWeekGroceries = actions.onAddWeekGroceries,
            )
        }

        if (expanded) {
            val rows = state.weekSummary.days.chunked(2)
            items(rows, key = { pair -> pair.joinToString("|") { it.dateIso } }) { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    pair.forEach { day ->
                        MealPlanDayCard(
                            day = day,
                            actions = dayActions,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (pair.size == 1) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        } else {
            items(state.weekSummary.days, key = { it.dateIso }) { day ->
                MealPlanDayCard(
                    day = day,
                    actions = dayActions,
                )
            }
        }
    }
}
