package com.vayunmathur.library.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

/**
 * A settings row that opens a menu of actions: a title, optional supporting
 * text and a dropdown arrow, in the same shape as [SettingsRow] and
 * [SettingsSelectRow].
 *
 * This is for “tap to do something” rows whose menu items are actions, not a
 * persistent value: there is no current selection to show or tick. Picking one
 * of [items] is picking a value — use [SettingsSelectRow] there.
 */
@Composable
fun <T> SettingsMenuRow(
    title: String,
    items: List<T>,
    itemLabel: (T) -> String,
    onItemClick: (T) -> Unit,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    enabled: Boolean = true,
    leadingContent: @Composable (() -> Unit)? = null,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Box {
        SettingsRow(
            title = title,
            modifier = modifier,
            supportingText = supportingText,
            enabled = enabled,
            onClick = { expanded = true },
            leadingContent = leadingContent,
            trailingContent = { IconArrowDropDown() },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            items.forEach { item ->
                DropdownMenuItem(
                    text = { Text(itemLabel(item)) },
                    onClick = {
                        expanded = false
                        onItemClick(item)
                    },
                )
            }
        }
    }
}
