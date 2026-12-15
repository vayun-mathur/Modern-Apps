@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.vayunmathur.health.ui

import kotlin.uuid.Uuid
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.vayunmathur.health.data.Ingredient
import com.vayunmathur.health.data.ServingUnit
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconArrowDropDown
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.SelectableDropdownMenuItem
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vayunmathur.health.R
import com.vayunmathur.health.platform.HealthViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IngredientQuantityDialog(
    viewModel: HealthViewModel,
    ingredient: Ingredient,
    initialQuantity: Double,
    initialUnit: ServingUnit,
    onDismiss: () -> Unit,
    onConfirm: (Double, ServingUnit) -> Unit
) {
    var quantityStr by rememberSaveable(ingredient.id, initialQuantity) { mutableStateOf(initialQuantity.toString()) }
    var selectedUnitName by rememberSaveable(ingredient.id, initialUnit.name) { mutableStateOf(initialUnit.name) }
    var unitExpanded by remember { mutableStateOf(false) }
    var availableUnits by remember { mutableStateOf(listOf<ServingUnit>()) }
    val selectedUnit = remember(availableUnits, selectedUnitName, initialUnit) {
        availableUnits.find { it.name == selectedUnitName } ?: initialUnit
    }
    val parsedQuantity = quantityStr.trim().toDoubleOrNull()
    val isQuantityValid = parsedQuantity != null && parsedQuantity.isFinite() && parsedQuantity > 0

    LaunchedEffect(ingredient.id) {
        val units = viewModel.getUnitsForIngredient(ingredient.id)
        // Ensure the default unit or current unit is in the list
        val unitsWithCurrent = if (units.none { it.name == initialUnit.name }) {
            units + initialUnit
        } else units

        // Add "g" if not present at all
        val finalUnits = if (unitsWithCurrent.none { it.name == "g" }) {
            unitsWithCurrent + ServingUnit(id = Uuid.random().toString(), ingredientId = ingredient.id, name = "g", grams = 1.0)
        } else unitsWithCurrent

        availableUnits = finalUnits
    }

    IngredientQuantityDialogContent(
        ingredientName = ingredient.displayName,
        quantityStr = quantityStr,
        onQuantityChange = { quantityStr = it },
        selectedUnit = selectedUnit,
        availableUnits = availableUnits,
        onUnitSelected = { selectedUnitName = it.name },
        onConfirm = {
            if (isQuantityValid && parsedQuantity != null) {
                onConfirm(parsedQuantity, selectedUnit)
            }
        },
        onDismiss = onDismiss,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun IngredientQuantityDialogContent(
    ingredientName: String,
    quantityStr: String,
    onQuantityChange: (String) -> Unit,
    selectedUnit: ServingUnit,
    availableUnits: List<ServingUnit>,
    onUnitSelected: (ServingUnit) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    var unitExpanded by remember { mutableStateOf(false) }
    val parsedQuantity = quantityStr.trim().toDoubleOrNull()
    val isQuantityValid = parsedQuantity != null && parsedQuantity.isFinite() && parsedQuantity > 0

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.set_quantity_for_format, ingredientName)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                OutlinedTextField(
                    value = quantityStr,
                    onValueChange = onQuantityChange,
                    label = { Text(stringResource(R.string.quantity)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Decimal,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = { if (isQuantityValid) onConfirm() },
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Box(Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = selectedUnit.name,
                        onValueChange = {},
                        readOnly = true,
                        singleLine = true,
                        label = { Text(stringResource(R.string.field_unit)) },
                        trailingIcon = {
                            IconButton(
                                onClick = { unitExpanded = true },
                                modifier = Modifier.clearAndSetSemantics {},
                            ) {
                                IconArrowDropDown()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    DropdownMenu(
                        expanded = unitExpanded,
                        onDismissRequest = { unitExpanded = false }
                    ) {
                        availableUnits.forEach { unit ->
                            SelectableDropdownMenuItem(
                                selected = unit == selectedUnit,
                                onClick = {
                                    onUnitSelected(unit)
                                    unitExpanded = false
                                },
                                text = { Text(unit.name) },
                                selectedLeadingIcon = { IconCheck() },
                            )
                        }
                    }
                    val unitDescription = stringResource(R.string.a11y_select_unit, selectedUnit.name)
                    Box(
                        Modifier
                            .matchParentSize()
                            .clickable { unitExpanded = true }
                            .semantics {
                                role = Role.DropdownList
                                contentDescription = unitDescription
                            },
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = isQuantityValid
            ) { Text(stringResource(R.string.confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}
