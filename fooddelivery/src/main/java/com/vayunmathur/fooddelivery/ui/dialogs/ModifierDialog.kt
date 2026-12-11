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
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.fooddelivery.data.MenuItem
import com.vayunmathur.fooddelivery.data.SelectedModifier
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Checkbox
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.RadioButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import java.util.Locale
import com.vayunmathur.library.ui.R as UiR

private val modifierSelectionsSaver =
    Saver<SnapshotStateMap<Int, MutableSet<Int>>, List<String>>(
        save = { map ->
            map.entries.map { (groupId, ids) -> "$groupId:${ids.joinToString(",")}" }
        },
        restore = { entries ->
            mutableStateMapOf<Int, MutableSet<Int>>().apply {
                entries.forEach { entry ->
                    val colon = entry.indexOf(':')
                    if (colon <= 0) return@forEach
                    val groupId = entry.substring(0, colon).toIntOrNull() ?: return@forEach
                    val rawIds = entry.substring(colon + 1)
                    val ids =
                        if (rawIds.isEmpty()) {
                            mutableSetOf()
                        } else {
                            rawIds.split(',').mapNotNull { it.toIntOrNull() }.toMutableSet()
                        }
                    put(groupId, ids)
                }
            }
        },
    )

/**
 * Pick modifiers for [item]. Pass [initialSelection] to reopen it over an existing choice
 * (editing a cart line) instead of starting empty.
 */
@Composable
fun ModifierDialog(
    item: MenuItem,
    onDismiss: () -> Unit,
    onConfirm: (List<SelectedModifier>) -> Unit,
    initialSelection: List<SelectedModifier> = emptyList(),
    confirmLabel: String? = null,
) {
    val selections =
        rememberSaveable(item.id, initialSelection, saver = modifierSelectionsSaver) {
            mutableStateMapOf<Int, MutableSet<Int>>().apply {
                initialSelection.forEach { sel ->
                    getOrPut(sel.modifierGroupId) { mutableSetOf() }.add(sel.modifierId)
                }
                // Seeded here rather than written back during composition, which would dirty the
                // map it had just been read from and force another pass.
                item.modifierGroups.forEach { group -> getOrPut(group.id) { mutableSetOf() } }
            }
        }

    // Capture each pick together with the group it came from, so checkout never has to
    // reconstruct modifierGroupId by searching the menu (which silently fell back to 0).
    val allModifiers =
        item.modifierGroups.flatMap { group ->
            val selected = selections[group.id] ?: emptySet()
            group.modifiers
                .filter { it.id in selected }
                .map { mod ->
                    SelectedModifier(
                        modifierGroupId = group.id,
                        modifierId = mod.id,
                        name = mod.name,
                        price = mod.price,
                    )
                }
        }
    val extrasTotal = allModifiers.sumOf { it.priceDollars }
    val totalPrice = item.priceDollars + extrasTotal

    // A required group needs at least one pick even when the server sends
    // minSelections = 0 for it (the model default) — same rule the assistant-side
    // cart validation applies. An optional group may be left empty, but a partial
    // pick still has to reach its minimum.
    val requiredMet =
        item.modifierGroups.all { group ->
            val count = selections[group.id]?.size ?: 0
            if (group.required) {
                count >= maxOf(group.minSelections, 1)
            } else {
                count == 0 || count >= group.minSelections
            }
        }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                item.name,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (item.description.isNotEmpty()) {
                    Text(
                        item.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                Text(
                    "$%.2f".format(Locale.US, item.priceDollars),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                item.modifierGroups.forEach { group ->
                    Spacer(Modifier.height(12.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            group.name,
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
                    if (group.maxSelections > 0 && (group.maxSelections > 1 || !group.required)) {
                        Text(
                            stringResource(R.string.select_up_to, group.maxSelections),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    val selected = selections[group.id] ?: mutableSetOf()
                    val isSingleSelect = group.maxSelections == 1

                    group.modifiers.forEach { mod ->
                        val isSelected = mod.id in selected
                        val onToggle = {
                            if (isSingleSelect) {
                                selections[group.id] =
                                    if (!group.required && group.minSelections == 0 && isSelected) {
                                        mutableSetOf()
                                    } else {
                                        mutableSetOf(mod.id)
                                    }
                            } else {
                                val set = selections.getOrPut(group.id) { mutableSetOf() }
                                if (!isSelected && set.size < group.maxSelections) {
                                    set.add(mod.id)
                                } else if (isSelected) {
                                    set.remove(mod.id)
                                }
                                selections[group.id] = set.toMutableSet()
                            }
                        }
                        val rowModifier =
                            if (isSingleSelect) {
                                Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .selectable(
                                        selected = isSelected,
                                        onClick = onToggle,
                                        role = Role.RadioButton,
                                    ).padding(vertical = 4.dp)
                            } else {
                                Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .toggleable(
                                        value = isSelected,
                                        onValueChange = { onToggle() },
                                        role = Role.Checkbox,
                                    ).padding(vertical = 4.dp)
                            }
                        Row(
                            modifier = rowModifier,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (isSingleSelect) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = null,
                                )
                            } else {
                                Checkbox(
                                    checked = isSelected,
                                    onCheckedChange = null,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                mod.name,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (mod.price > 0) {
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "+$%.2f".format(Locale.US, mod.priceDollars),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(allModifiers) },
                enabled = requiredMet,
            ) {
                Text(confirmLabel ?: "Add $%.2f".format(Locale.US, totalPrice))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(UiR.string.cancel))
            }
        },
    )
}
