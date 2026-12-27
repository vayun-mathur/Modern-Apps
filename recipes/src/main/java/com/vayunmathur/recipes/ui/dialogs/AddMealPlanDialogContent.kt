package com.vayunmathur.recipes.ui.dialogs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.recipes.R
import com.vayunmathur.recipes.domain.MealSlot
import com.vayunmathur.recipes.domain.RecipeItem
import com.vayunmathur.recipes.ui.components.MealPlanFormatting
import kotlinx.datetime.LocalDate
import kotlin.math.abs

/** Inputs for [AddMealPlanDialogContent]. */
data class AddMealPlanDialogState(
    val initialDateIso: String,
    val initialSlot: MealSlot,
    val weekDates: List<LocalDate>,
    val recipes: List<RecipeItem>,
    val query: String,
    val preselectedRecipeKey: String? = null,
)

/** Callbacks for [AddMealPlanDialogContent]. */
data class AddMealPlanDialogActions(
    val onQueryChange: (String) -> Unit,
    val onConfirm: (dateIso: String, slot: MealSlot, recipe: RecipeItem, multiplier: Double) -> Unit,
    val onDismiss: () -> Unit,
)

/**
 * Dialog for assigning any saved, starter, or archive recipe to a `(date, mealSlot)` with a
 * customizable servings multiplier (`0.5×`, `1×`, `2×`, `3×`).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddMealPlanDialogContent(
    state: AddMealPlanDialogState,
    actions: AddMealPlanDialogActions,
) {
    var selectedDateIso by rememberSaveable(state.initialDateIso) { mutableStateOf(state.initialDateIso) }
    var selectedSlot by rememberSaveable(state.initialSlot) { mutableStateOf(state.initialSlot) }
    var selectedMultiplier by rememberSaveable { mutableDoubleStateOf(1.0) }
    var selectedRecipeKey by rememberSaveable(state.preselectedRecipeKey) {
        mutableStateOf(state.preselectedRecipeKey ?: state.recipes.firstOrNull()?.key)
    }
    LaunchedEffect(state.recipes, state.preselectedRecipeKey) {
        if (selectedRecipeKey == null || state.recipes.none { it.key == selectedRecipeKey }) {
            selectedRecipeKey =
                state.preselectedRecipeKey?.takeIf { key -> state.recipes.any { it.key == key } }
                    ?: state.recipes.firstOrNull()?.key
        }
    }
    val chosenRecipe = state.recipes.firstOrNull { it.key == selectedRecipeKey }

    AlertDialog(
        onDismissRequest = actions.onDismiss,
        title = { Text(stringResource(R.string.dialog_add_meal_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (state.weekDates.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.field_meal_day),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        state.weekDates.forEach { day ->
                            val iso = day.toString()
                            FilterChip(
                                selected = selectedDateIso == iso,
                                onClick = { selectedDateIso = iso },
                                label = { Text(MealPlanFormatting.formatChipDay(day)) },
                            )
                        }
                    }
                }

                Text(
                    text = stringResource(R.string.field_meal_slot),
                    style = MaterialTheme.typography.labelLarge,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    MealSlot.entries.forEach { slot ->
                        FilterChip(
                            selected = selectedSlot == slot,
                            onClick = { selectedSlot = slot },
                            label = { Text(stringResource(MealPlanFormatting.slotLabelRes(slot))) },
                        )
                    }
                }

                Text(
                    text = stringResource(R.string.field_servings_multiplier),
                    style = MaterialTheme.typography.labelLarge,
                )
                MultiplierChipsRow(
                    selectedMultiplier = selectedMultiplier,
                    onSelect = { selectedMultiplier = it },
                )

                OutlinedTextField(
                    value = state.query,
                    onValueChange = actions.onQueryChange,
                    label = { Text(stringResource(R.string.field_filter_recipes)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                LazyColumn(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 180.dp),
                ) {
                    items(state.recipes, key = { it.key }) { recipe ->
                        val isSelected = recipe.key == selectedRecipeKey
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { selectedRecipeKey = recipe.key }
                                    .padding(vertical = 8.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = recipe.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                color =
                                    if (isSelected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (isSelected) {
                                IconCheck(tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = chosenRecipe != null,
                onClick = {
                    val recipe = chosenRecipe ?: return@Button
                    actions.onConfirm(selectedDateIso, selectedSlot, recipe, selectedMultiplier)
                },
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MultiplierChipsRow(
    selectedMultiplier: Double,
    onSelect: (Double) -> Unit,
) {
    val presets =
        listOf(
            0.5 to R.string.scale_half,
            1.0 to R.string.scale_one,
            2.0 to R.string.scale_double,
            3.0 to R.string.scale_triple,
        )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        presets.forEach { (value, labelRes) ->
            FilterChip(
                selected = abs(selectedMultiplier - value) < 0.01,
                onClick = { onSelect(value) },
                label = { Text(stringResource(labelRes)) },
            )
        }
    }
}
