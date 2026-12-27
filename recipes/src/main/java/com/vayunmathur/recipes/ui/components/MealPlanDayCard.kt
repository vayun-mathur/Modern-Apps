package com.vayunmathur.recipes.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconHealth
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.recipes.R
import com.vayunmathur.recipes.domain.DayMealSummary
import com.vayunmathur.recipes.domain.IngredientScaler
import com.vayunmathur.recipes.domain.MealPlanMath
import com.vayunmathur.recipes.domain.MealSlot
import com.vayunmathur.recipes.domain.PlannedMeal
import kotlin.math.roundToInt

/** Callbacks surfaced by [MealPlanDayCard]. */
data class MealPlanDayActions(
    val onAddToSlot: (dateIso: String, slot: MealSlot) -> Unit,
    val onEditMeal: (PlannedMeal) -> Unit,
    val onLogMealToHealth: (PlannedMeal) -> Unit,
    val onRemoveMeal: (PlannedMeal) -> Unit,
)

/**
 * Single calendar day card on `MealPlanScreen`: displays the day header, daily calorie and macro
 * totals, and the four meal slots (`Breakfast`, `Lunch`, `Dinner`, `Snack`) with 1-tap Health
 * logging, edit/move, and removal.
 */
@Composable
fun MealPlanDayCard(
    day: DayMealSummary,
    actions: MealPlanDayActions,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DayCardHeader(day = day)
            HorizontalDivider()
            MealSlot.entries.forEach { slot ->
                val entries = day.entriesBySlot[slot].orEmpty()
                MealSlotSection(
                    dateIso = day.dateIso,
                    slot = slot,
                    entries = entries,
                    actions = actions,
                )
            }
        }
    }
}

@Composable
private fun DayCardHeader(day: DayMealSummary) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = MealPlanFormatting.formatDayHeader(day.date),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        val totalsText =
            if (day.totals.isZero) {
                stringResource(R.string.meal_plan_no_meals_day)
            } else {
                stringResource(
                    R.string.meal_plan_day_macros,
                    day.totals.caloriesKcal.roundToInt(),
                    day.totals.proteinGrams.roundToInt(),
                    day.totals.carbsGrams.roundToInt(),
                    day.totals.fatGrams.roundToInt(),
                )
            }
        Text(
            text = totalsText,
            style = MaterialTheme.typography.bodySmall,
            color =
                if (day.totals.isZero) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.primary
                },
        )
    }
}

@Composable
private fun MealSlotSection(
    dateIso: String,
    slot: MealSlot,
    entries: List<PlannedMeal>,
    actions: MealPlanDayActions,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(MealPlanFormatting.slotLabelRes(slot)),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = { actions.onAddToSlot(dateIso, slot) }) {
                IconAdd()
                Text(stringResource(R.string.meal_plan_add_slot))
            }
        }
        entries.forEach { meal ->
            PlannedMealRow(
                meal = meal,
                onEdit = { actions.onEditMeal(meal) },
                onLogToHealth = { actions.onLogMealToHealth(meal) },
                onRemove = { actions.onRemoveMeal(meal) },
            )
        }
    }
}

@Composable
private fun PlannedMealRow(
    meal: PlannedMeal,
    onEdit: () -> Unit,
    onLogToHealth: () -> Unit,
    onRemove: () -> Unit,
) {
    val nutrition = MealPlanMath.entryNutrition(meal.recipe, meal.servingsMultiplier)
    val logDesc = stringResource(R.string.a11y_log_planned_meal)
    val removeDesc = stringResource(R.string.a11y_remove_planned_meal)

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onEdit),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = meal.recipeTitle,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text =
                        stringResource(
                            R.string.meal_plan_multiplier_badge,
                            IngredientScaler.formatQuantity(meal.servingsMultiplier),
                            nutrition.caloriesKcal.roundToInt(),
                        ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (meal.recipe != null) {
                IconButton(
                    onClick = onLogToHealth,
                    modifier = Modifier.semantics { contentDescription = logDesc },
                ) {
                    IconHealth()
                }
            }
            IconButton(
                onClick = onRemove,
                modifier = Modifier.semantics { contentDescription = removeDesc },
            ) {
                IconDelete()
            }
        }
    }
}
