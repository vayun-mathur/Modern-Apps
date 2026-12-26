package com.vayunmathur.library.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

/**
 * [SelectDropdown] for several values at once: each option toggles in place and the menu stays
 * open, and the new selection is applied once, when the menu closes.
 *
 * Applying on close rather than per toggle is the point: picking three options should cost one
 * reload, not three. An empty selection is discarded, since "none of them" is never a valid filter.
 */
@Composable
fun <T> MultiSelectDropdown(
    label: String,
    options: List<T>,
    selected: List<T>,
    itemLabel: @Composable (T) -> String,
    onApply: (List<T>) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var stagedIndices by rememberSaveable { mutableStateOf(emptyList<Int>()) }
    val currentOptions by rememberUpdatedState(options)
    val currentSelected by rememberUpdatedState(selected)
    val currentOnApply by rememberUpdatedState(onApply)
    DropdownTrigger(
        label = label,
        expanded = expanded,
        onExpandedChange = { open ->
            if (open) {
                val selSet = currentSelected.toSet()
                stagedIndices = currentOptions.indices.filter { currentOptions[it] in selSet }
            } else {
                // Read stagedIndices live inside the callback: on API 33+, Compose's PopupLayout
                // caches its initial OnBackInvokedCallback, so a value captured at open time would
                // miss toggles made before dismissing with Back.
                val staged = stagedIndices.mapNotNull { currentOptions.getOrNull(it) }.toSet()
                if (staged.isNotEmpty() && staged != currentSelected.toSet()) {
                    currentOnApply(currentOptions.filter { it in staged })
                }
            }
            expanded = open
        },
        modifier = modifier,
    ) {
        options.forEachIndexed { index, option ->
            CheckableDropdownMenuItem(
                checked = index in stagedIndices,
                onCheckedChange = { checked ->
                    stagedIndices = if (checked) (stagedIndices + index).distinct() else stagedIndices - index
                },
                text = { Text(itemLabel(option)) },
                checkedLeadingIcon = { IconCheck() },
            )
        }
    }
}
