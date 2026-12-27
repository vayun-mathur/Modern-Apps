package com.vayunmathur.recipes.ui.dialogs

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.IconHealth
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.recipes.R
import com.vayunmathur.recipes.domain.MealSlot
import com.vayunmathur.recipes.domain.PlannedMeal
import com.vayunmathur.recipes.ui.components.MealPlanFormatting
import kotlinx.datetime.LocalDate

/** Callbacks for [EditMealPlanDialogContent]. */
data class EditMealPlanDialogActions(
    val onSave: (dateIso: String, slot: MealSlot, multiplier: Double) -> Unit,
    val onLogToHealth: () -> Unit,
    val onOpenRecipe: () -> Unit,
    val onRemove: () -> Unit,
    val onDismiss: () -> Unit,
)

/**
 * Dialog for editing an existing planned meal: move to another day or slot in the week, adjust
 * the servings multiplier (`0.5×`..`3×`), log directly to `:health`, open the recipe, or remove.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditMealPlanDialogContent(
    meal: PlannedMeal,
    weekDates: List<LocalDate>,
    actions: EditMealPlanDialogActions,
) {
    var selectedDateIso by rememberSaveable(meal.id) { mutableStateOf(meal.dateIso) }
    var selectedSlot by rememberSaveable(meal.id) { mutableStateOf(meal.slot) }
    var selectedMultiplier by rememberSaveable(meal.id) { mutableDoubleStateOf(meal.servingsMultiplier) }

    AlertDialog(
        onDismissRequest = actions.onDismiss,
        title = { Text(stringResource(R.string.dialog_edit_meal_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = meal.recipeTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )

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
                    weekDates.forEach { day ->
                        val iso = day.toString()
                        FilterChip(
                            selected = selectedDateIso == iso,
                            onClick = { selectedDateIso = iso },
                            label = { Text(MealPlanFormatting.formatChipDay(day)) },
                        )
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

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (meal.recipe != null) {
                        FilledTonalButton(onClick = actions.onLogToHealth) {
                            IconHealth()
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.action_log_to_health))
                        }
                    }
                    OutlinedButton(onClick = actions.onOpenRecipe) {
                        Text(stringResource(R.string.action_open_recipe))
                    }
                    OutlinedButton(onClick = actions.onRemove) {
                        Text(stringResource(R.string.action_remove_meal))
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    actions.onSave(selectedDateIso, selectedSlot, selectedMultiplier)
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
