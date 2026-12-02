package com.vayunmathur.code.ui

import com.vayunmathur.code.platform.CodeUiState

/**
 * One selectable row in the fuzzy picker. [matchKey] is what the query is scored against (the file
 * path for quick-open, the command title for the palette); [primary]/[secondary] are what is drawn.
 * The row's [onSelect] is responsible for closing the picker dialog it sits in (the route entry
 * wraps it with the back-stack pop, so a row can also replace the picker with the next destination).
 */
data class PickerItem(
    val primary: String,
    val secondary: String? = null,
    val matchKey: String = primary,
    val onSelect: () -> Unit,
)

/** Quick-open rows: every project file, each opening its path when chosen. */
fun quickOpenItems(state: CodeUiState, onOpenPath: (String) -> Unit): List<PickerItem> =
    state.projectFiles.map { file ->
        PickerItem(file.name, file.relativePath, file.relativePath) { onOpenPath(file.path) }
    }

/** Recent-file rows shown by quick-open when the query is empty. */
fun recentOpenItems(state: CodeUiState, onOpenPath: (String) -> Unit): List<PickerItem> =
    state.recentFiles.map { file ->
        PickerItem(file.name, file.relativePath, file.relativePath) { onOpenPath(file.path) }
    }
