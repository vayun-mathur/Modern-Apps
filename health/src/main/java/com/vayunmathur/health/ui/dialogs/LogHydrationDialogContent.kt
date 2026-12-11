package com.vayunmathur.health.ui.dialogs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vayunmathur.health.R
import com.vayunmathur.health.ui.HydrationUnit
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconArrowDropDown
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.SelectableDropdownMenuItem
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.R as UiR

/** Stateless hydration logging dialog: a quantity and a unit, reporting the chosen values. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogHydrationDialogContent(
    quantity: String,
    onQuantityChange: (String) -> Unit,
    selectedUnit: HydrationUnit,
    onUnitChange: (HydrationUnit) -> Unit,
    onConfirm: (Double, HydrationUnit) -> Unit,
    onDismiss: () -> Unit,
) {
    var unitExpanded by remember { mutableStateOf(false) }
    val parsed = quantity.trim().toDoubleOrNull()
    val isValid = parsed != null && parsed.isFinite() && parsed > 0
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.log_hydration)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = quantity,
                    onValueChange = onQuantityChange,
                    label = { Text(stringResource(R.string.quantity)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Decimal,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = { if (isValid && parsed != null) onConfirm(parsed, selectedUnit) },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                    trailingIcon = {
                        val unitLabel = stringResource(selectedUnit.displayName)
                        val unitDescription = stringResource(R.string.a11y_select_unit, unitLabel)
                        Row(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clickable { unitExpanded = true }
                                .padding(horizontal = 8.dp)
                                .semantics {
                                    role = Role.DropdownList
                                    contentDescription = unitDescription
                                },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                unitLabel,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            IconArrowDropDown()
                        }
                        DropdownMenu(
                            expanded = unitExpanded,
                            onDismissRequest = { unitExpanded = false },
                        ) {
                            HydrationUnit.entries.forEach { unit ->
                                SelectableDropdownMenuItem(
                                    selected = unit == selectedUnit,
                                    onClick = {
                                        onUnitChange(unit)
                                        unitExpanded = false
                                    },
                                    text = { Text(stringResource(unit.displayName)) },
                                    selectedLeadingIcon = { IconCheck() },
                                )
                            }
                        }
                    },
                )
            }
        },
        confirmButton = {
            Button(
                enabled = isValid,
                onClick = { if (parsed != null) onConfirm(parsed, selectedUnit) },
            ) { Text(stringResource(UiR.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.cancel)) } },
    )
}
