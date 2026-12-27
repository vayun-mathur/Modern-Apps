package com.vayunmathur.health.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vayunmathur.health.R
import com.vayunmathur.library.intents.health.LogMealContract
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.util.round

/**
 * Confirmation dialog pre-filled from an incoming [LogMealContract.ACTION_LOG_MEAL] intent.
 * Displays the meal name, lets the user tweak servings and meal type, previews scaled
 * calories/macros live, and saves straight into `:health` and Health Connect on confirm.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExternalLogMealDialogContent(
    payload: LogMealContract.Payload,
    onConfirm: (Double, LogMealContract.MealType) -> Unit,
    onDismiss: () -> Unit,
) {
    var servingsText by rememberSaveable(payload.title, payload.servings) {
        mutableStateOf(formatServingsInput(payload.servings))
    }
    var selectedMealType by rememberSaveable(payload.title, payload.mealType) {
        mutableStateOf(payload.mealType)
    }

    val parsedServings = servingsText.trim().toDoubleOrNull()
    val validServings = parsedServings?.takeIf { it.isFinite() && it > 0.0 }
    val isValid = validServings != null
    val preview = if (validServings != null) payload.scaledToServings(validServings) else payload

    fun submit() {
        val servings = parsedServings
        if (servings != null && servings.isFinite() && servings > 0.0) {
            onConfirm(servings, selectedMealType)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.log_meal)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = payload.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                OutlinedTextField(
                    value = servingsText,
                    onValueChange = { servingsText = it },
                    label = { Text(stringResource(R.string.servings)) },
                    singleLine = true,
                    keyboardOptions =
                        KeyboardOptions(
                            keyboardType = KeyboardType.Decimal,
                            imeAction = ImeAction.Done,
                        ),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    MEAL_TYPE_OPTIONS.forEach { (type, label) ->
                        FilterChip(
                            selected = selectedMealType == type,
                            onClick = { selectedMealType = type },
                            label = { Text(label) },
                        )
                    }
                }
                MacroPreviewRows(preview)
            }
        },
        confirmButton = {
            Button(enabled = isValid, onClick = { submit() }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun MacroPreviewRows(preview: LogMealContract.Payload) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        MacroLine(
            label = stringResource(R.string.calories),
            value = "${preview.caloriesKcal.round(0).toInt()} ${stringResource(R.string.kcal_2)}",
        )
        MacroLine(label = "Protein", value = "${preview.proteinGrams.round(1)} g")
        MacroLine(label = "Carbs", value = "${preview.carbsGrams.round(1)} g")
        MacroLine(label = "Fat", value = "${preview.fatGrams.round(1)} g")
        if (preview.fiberGrams > 0.0) {
            MacroLine(label = "Fiber", value = "${preview.fiberGrams.round(1)} g")
        }
        if (preview.sugarGrams > 0.0) {
            MacroLine(label = "Sugar", value = "${preview.sugarGrams.round(1)} g")
        }
        if (preview.sodiumMg > 0.0) {
            MacroLine(label = "Sodium", value = "${preview.sodiumMg.round(0).toInt()} mg")
        }
    }
}

@Composable
private fun MacroLine(
    label: String,
    value: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
        )
    }
}

private fun formatServingsInput(servings: Double): String {
    val asInt = servings.toInt()
    return if (servings == asInt.toDouble()) asInt.toString() else servings.round(2).toString()
}

private val MEAL_TYPE_OPTIONS: List<Pair<LogMealContract.MealType, String>> =
    listOf(
        LogMealContract.MealType.BREAKFAST to "Breakfast",
        LogMealContract.MealType.LUNCH to "Lunch",
        LogMealContract.MealType.DINNER to "Dinner",
        LogMealContract.MealType.SNACK to "Snack",
    )
