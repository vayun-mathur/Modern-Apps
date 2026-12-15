package com.vayunmathur.files.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.vayunmathur.files.R
import com.vayunmathur.files.platform.FileBrowserItem
import com.vayunmathur.files.platform.FilesActions
import com.vayunmathur.files.platform.FilesUiState
import com.vayunmathur.files.platform.SortBy
import com.vayunmathur.files.platform.ViewMode
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClear
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconMoreVert
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.IconSearch

/** Top-bar action slot for [DirectoryScreen]: search / selection / overflow menus. */
@Composable
internal fun DirectoryTopActions(
    state: FilesUiState,
    actions: FilesActions,
    canModifyHere: Boolean,
    isReadOnly: Boolean,
    onRename: (FileBrowserItem) -> Unit,
    onShowProperties: (FileBrowserItem) -> Unit,
    onArchive: () -> Unit,
    onPickUnzipDestination: () -> Unit,
    onShowNewFolder: () -> Unit,
    onShowNewFile: () -> Unit,
) {
    DirectoryTopActions(
        selectedPaths = state.selectedPaths,
        isSearchActive = state.isSearchActive,
        hasIncomingUris = state.hasIncomingUris,
        sortBy = state.sortBy,
        sortAscending = state.sortAscending,
        viewMode = state.viewMode,
        showHidden = state.showHidden,
        actions = actions,
        canModifyHere = canModifyHere,
        isReadOnly = isReadOnly,
        onRename = onRename,
        onShowProperties = onShowProperties,
        onArchive = onArchive,
        onPickUnzipDestination = onPickUnzipDestination,
        onShowNewFolder = onShowNewFolder,
        onShowNewFile = onShowNewFile,
    )
}

@Composable
internal fun DirectoryTopActions(
    selectedPaths: Set<FileBrowserItem>,
    isSearchActive: Boolean,
    hasIncomingUris: Boolean,
    sortBy: SortBy,
    sortAscending: Boolean,
    viewMode: ViewMode,
    showHidden: Boolean,
    actions: FilesActions,
    canModifyHere: Boolean,
    isReadOnly: Boolean,
    onRename: (FileBrowserItem) -> Unit,
    onShowProperties: (FileBrowserItem) -> Unit,
    onArchive: () -> Unit,
    onPickUnzipDestination: () -> Unit,
    onShowNewFolder: () -> Unit,
    onShowNewFile: () -> Unit,
) {
    var showOverflow by remember { mutableStateOf(false) }
    var showSelectionOverflow by remember { mutableStateOf(false) }

    val zipToUnzip =
        remember(selectedPaths) {
            selectedPaths.singleOrNull()?.takeIf {
                !it.isDirectory && it.realFile != null && it.name.endsWith(".zip", ignoreCase = true)
            }
        }

    if (isSearchActive) {
        IconButton(onClick = { actions.setSearchActive(false) }) {
            IconClear(contentDescription = stringResource(R.string.cd_close_search))
        }
    } else if (selectedPaths.isNotEmpty()) {
        IconButton(onClick = { actions.clearSelection() }) {
            IconClear(contentDescription = stringResource(R.string.cd_clear_selection))
        }
        IconButton(onClick = { actions.deleteSelection() }) { IconDelete() }
        IconButton(onClick = { showSelectionOverflow = true }) { IconMoreVert() }
        DropdownMenu(
            expanded = showSelectionOverflow,
            onDismissRequest = { showSelectionOverflow = false },
        ) {
            DirectorySelectionMenuItems(
                selectedPaths = selectedPaths,
                zipToUnzip = zipToUnzip,
                hasIncomingUris = hasIncomingUris,
                canModifyHere = canModifyHere,
                actions = actions,
                onRename = onRename,
                onShowProperties = onShowProperties,
                onArchive = onArchive,
                onPickUnzipDestination = onPickUnzipDestination,
                onDismiss = { showSelectionOverflow = false },
            )
        }
    } else {
        if (hasIncomingUris && canModifyHere) {
            IconButton(onClick = { actions.saveIncomingUris() }) { IconSave() }
        }
        IconButton(onClick = { actions.setSearchActive(true) }) { IconSearch() }
        IconButton(onClick = { showOverflow = true }) { IconMoreVert() }
        DropdownMenu(
            expanded = showOverflow,
            onDismissRequest = { showOverflow = false },
        ) {
            DirectoryOverflowMenuItems(
                sortBy = sortBy,
                sortAscending = sortAscending,
                viewMode = viewMode,
                showHidden = showHidden,
                canModifyHere = canModifyHere,
                isReadOnly = isReadOnly,
                actions = actions,
                onShowNewFolder = onShowNewFolder,
                onShowNewFile = onShowNewFile,
                onDismiss = { showOverflow = false },
            )
        }
    }
}
