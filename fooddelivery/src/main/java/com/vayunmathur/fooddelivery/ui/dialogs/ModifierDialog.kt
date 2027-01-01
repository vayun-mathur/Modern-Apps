package com.vayunmathur.fooddelivery.ui.dialogs

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.fooddelivery.data.SelectedModifier
import com.vayunmathur.fooddelivery.data.toValidationRules
import com.vayunmathur.fooddelivery.domain.ModifierValidation
import com.vayunmathur.fooddelivery.domain.MoneyFormat
import com.vayunmathur.fooddelivery.network.FoodDish
import com.vayunmathur.fooddelivery.network.FoodModifierGroup
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Checkbox
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.RadioButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

private const val ENTRY_SEP = "\u001F"
private const val VALUE_SEP = "\u001E"

private val modifierSelectionsSaver =
    Saver<SnapshotStateMap<String, MutableSet<String>>, List<String>>(
        save = { map ->
            map.entries.map { (groupId, ids) -> "$groupId$ENTRY_SEP${ids.joinToString(VALUE_SEP)}" }
        },
        restore = { entries ->
            mutableStateMapOf<String, MutableSet<String>>().apply {
                entries.forEach { entry ->
                    val sep = entry.indexOf(ENTRY_SEP)
                    if (sep <= 0) return@forEach
                    val groupId = entry.substring(0, sep)
                    val rawIds = entry.substring(sep + 1)
                    val ids =
                        if (rawIds.isEmpty()) {
                            mutableSetOf()
                        } else {
                            rawIds.split(VALUE_SEP).filter { it.isNotEmpty() }.toMutableSet()
                        }
                    put(groupId, ids)
                }
            }
        },
    )

/**
 * Customizes required/optional modifiers and an optional free-form kitchen note for [dish].
 */
@Composable
fun ModifierDialog(
    dish: FoodDish,
    onDismiss: () -> Unit,
    onConfirm: (List<SelectedModifier>, String) -> Unit,
    initialSelection: List<SelectedModifier> = emptyList(),
    initialNote: String = "",
    loadingModifiers: Boolean = false,
    errorMessage: String? = null,
    confirmLabel: String? = null,
) {
    val selections =
        rememberSaveable(dish.id, initialSelection, saver = modifierSelectionsSaver) {
            mutableStateMapOf<String, MutableSet<String>>().apply {
                initialSelection.forEach { sel ->
                    getOrPut(sel.groupId) { mutableSetOf() }.add(sel.optionId)
                }
                dish.modifierGroups.forEach { group ->
                    val defaults =
                        if (initialSelection.isEmpty()) {
                            group.options.filter { it.defaultSelected }.mapTo(mutableSetOf()) { it.id }
                        } else {
                            mutableSetOf()
                        }
                    getOrPut(group.id) { defaults }
                }
            }
        }
    var note by rememberSaveable(dish.id, initialNote) { mutableStateOf(initialNote) }

    val selectedModifiers =
        dish.modifierGroups.flatMap { group ->
            val selected = selections[group.id] ?: emptySet()
            group.options
                .filter { it.id in selected }
                .map { opt ->
                    SelectedModifier(
                        groupId = group.id,
                        optionId = opt.id,
                        title = opt.title,
                        priceCents = opt.priceCents,
                    )
                }
        }
    val totalCents =
        ModifierValidation.lineTotalCents(
            basePriceCents = dish.priceCents,
            modifierTotalsCents = selectedModifiers.map { it.totalCents },
            lineQuantity = 1,
        )
    val requiredMet =
        !loadingModifiers &&
            ModifierValidation.areGroupSelectionsValid(
                rules = dish.modifierGroups.toValidationRules(),
                selectedByGroup = selections.mapValues { it.value.toSet() },
            )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                dish.title,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (dish.description.isNotEmpty()) {
                    Text(
                        dish.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                Text(
                    MoneyFormat.formatCents(dish.priceCents),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                if (loadingModifiers) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        stringResource(R.string.loading_options),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (errorMessage != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                dish.modifierGroups.forEach { group ->
                    ModifierGroupSection(
                        group = group,
                        selected = selections[group.id] ?: emptySet(),
                        onUpdate = { next -> selections[group.id] = next.toMutableSet() },
                    )
                }
                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text(stringResource(R.string.kitchen_note_label)) },
                    maxLines = 3,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(selectedModifiers, note) },
                enabled = requiredMet,
            ) {
                Text(confirmLabel ?: stringResource(R.string.add_with_price, MoneyFormat.formatCents(totalCents)))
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
private fun ModifierGroupSection(
    group: FoodModifierGroup,
    selected: Set<String>,
    onUpdate: (Set<String>) -> Unit,
) {
    Spacer(Modifier.height(12.dp))
    HorizontalDivider()
    Spacer(Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            group.title,
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false).semantics { heading() },
        )
        if (group.required) {
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(R.string.required),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                maxLines = 1,
            )
        }
    }
    if (group.maxSelect > 0 && (group.maxSelect > 1 || !group.required)) {
        Text(
            stringResource(R.string.select_up_to, group.maxSelect),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Spacer(Modifier.height(4.dp))
    val isSingleSelect = group.maxSelect == 1

    group.options.forEach { opt ->
        val isSelected = opt.id in selected
        val onToggle = {
            if (isSingleSelect) {
                if (!group.required && group.minSelect == 0 && isSelected) {
                    onUpdate(emptySet())
                } else {
                    onUpdate(setOf(opt.id))
                }
            } else {
                val next = selected.toMutableSet()
                if (!isSelected && (group.maxSelect <= 0 || next.size < group.maxSelect)) {
                    next.add(opt.id)
                } else if (isSelected) {
                    next.remove(opt.id)
                }
                onUpdate(next)
            }
        }
        val rowModifier =
            if (isSingleSelect) {
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .selectable(selected = isSelected, onClick = onToggle, role = Role.RadioButton)
                    .padding(vertical = 4.dp)
            } else {
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .toggleable(value = isSelected, onValueChange = { onToggle() }, role = Role.Checkbox)
                    .padding(vertical = 4.dp)
            }
        Row(modifier = rowModifier, verticalAlignment = Alignment.CenterVertically) {
            if (isSingleSelect) {
                RadioButton(selected = isSelected, onClick = null)
            } else {
                Checkbox(checked = isSelected, onCheckedChange = null)
            }
            Spacer(Modifier.width(8.dp))
            Text(
                opt.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (opt.priceCents > 0L) {
                Spacer(Modifier.width(8.dp))
                Text(
                    "+${MoneyFormat.formatCents(opt.priceCents)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
