package com.vayunmathur.files.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.files.R
import com.vayunmathur.files.platform.FileBrowserItem
import com.vayunmathur.files.platform.FilesActions
import com.vayunmathur.files.platform.SortBy
import com.vayunmathur.files.platform.ViewMode
import com.vayunmathur.files.platform.optimizeKindForSelection
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconArchive
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconContentCut
import com.vayunmathur.library.ui.IconCopy
import com.vayunmathur.library.ui.IconEdit
import com.vayunmathur.library.ui.IconGrid
import com.vayunmathur.library.ui.IconInfo
import com.vayunmathur.library.ui.IconList
import com.vayunmathur.library.ui.IconNewFile
import com.vayunmathur.library.ui.IconNewFolder
import com.vayunmathur.library.ui.IconPressure
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.IconShare
import com.vayunmathur.library.ui.IconStar
import com.vayunmathur.library.ui.IconUnarchive
import com.vayunmathur.library.ui.IconVisibilityOff
import com.vayunmathur.library.ui.IconVisible
import com.vayunmathur.library.ui.Text

/** Menu items for the selection overflow menu in [DirectoryTopActions]. */
@Composable
internal fun ColumnScope.DirectorySelectionMenuItems(
    selectedPaths: Set<FileBrowserItem>,
    zipToUnzip: FileBrowserItem?,
    hasIncomingUris: Boolean,
    canModifyHere: Boolean,
    actions: FilesActions,
    onRename: (FileBrowserItem) -> Unit,
    onShowProperties: (FileBrowserItem) -> Unit,
    onArchive: () -> Unit,
    onPickUnzipDestination: () -> Unit,
    onDismiss: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(stringResource(R.string.copy)) },
        leadingIcon = { IconCopy() },
        onClick = {
            onDismiss()
            actions.copySelection()
        },
    )
    DropdownMenuItem(
        text = { Text(stringResource(R.string.cut)) },
        leadingIcon = { IconContentCut() },
        onClick = {
            onDismiss()
            actions.cutSelection()
        },
    )
    if (selectedPaths.any { !it.isDirectory && it.realFile != null }) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.share)) },
            leadingIcon = { IconShare() },
            onClick = {
                onDismiss()
                actions.shareSelection()
            },
        )
    }
    val single = selectedPaths.singleOrNull()
    if (single != null && !single.isDirectory) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.open_with)) },
            leadingIcon = { IconShare() },
            onClick = {
                onDismiss()
                actions.openWith(single)
            },
        )
    }
    if (single != null) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.rename)) },
            leadingIcon = { IconEdit() },
            onClick = {
                onDismiss()
                onRename(single)
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.properties)) },
            leadingIcon = { IconInfo() },
            onClick = {
                onDismiss()
                onShowProperties(single)
            },
        )
    }
    if (single != null && single.isDirectory && single.realFile != null) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.add_bookmark)) },
            leadingIcon = { IconStar() },
            onClick = {
                onDismiss()
                actions.addBookmark(single)
            },
        )
    }
    if (canModifyHere) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.archive)) },
            leadingIcon = { IconArchive() },
            onClick = {
                onDismiss()
                onArchive()
            },
        )
    }
    // Only a uniform photo, video or audio selection can be optimized; mixed
    // selections, folders and zip entries hide the item entirely.
    if (optimizeKindForSelection(selectedPaths) != null) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.optimize_space)) },
            leadingIcon = { IconPressure() },
            onClick = {
                onDismiss()
                actions.requestOptimizeSpace()
            },
        )
    }
    if (zipToUnzip != null) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.extract)) },
            leadingIcon = { IconUnarchive() },
            onClick = {
                onDismiss()
                onPickUnzipDestination()
            },
        )
    }
    if (hasIncomingUris && canModifyHere) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.save)) },
            leadingIcon = { IconSave() },
            onClick = {
                onDismiss()
                actions.saveIncomingUris()
            },
        )
    }
}

/** Menu items for the directory sort/view/create overflow menu in [DirectoryTopActions]. */
@Composable
internal fun ColumnScope.DirectoryOverflowMenuItems(
    sortBy: SortBy,
    sortAscending: Boolean,
    viewMode: ViewMode,
    showHidden: Boolean,
    canModifyHere: Boolean,
    isReadOnly: Boolean,
    actions: FilesActions,
    onShowNewFolder: () -> Unit,
    onShowNewFile: () -> Unit,
    onDismiss: () -> Unit,
) {
    SortBy.entries.forEach { option ->
        DropdownMenuItem(
            text = { Text(sortLabel(option)) },
            leadingIcon = { if (sortBy == option) IconCheck() },
            onClick = {
                onDismiss()
                actions.setSortBy(option)
            },
        )
    }
    HorizontalDivider()
    DropdownMenuItem(
        text = { Text(stringResource(R.string.sort_ascending)) },
        leadingIcon = { if (sortAscending) IconCheck() },
        onClick = {
            onDismiss()
            actions.setSortAscending(true)
        },
    )
    DropdownMenuItem(
        text = { Text(stringResource(R.string.sort_descending)) },
        leadingIcon = { if (!sortAscending) IconCheck() },
        onClick = {
            onDismiss()
            actions.setSortAscending(false)
        },
    )
    DropdownMenuItem(
        text = {
            Text(
                stringResource(
                    if (viewMode == ViewMode.LIST) {
                        R.string.grid_view
                    } else {
                        R.string.list_view
                    },
                ),
            )
        },
        leadingIcon = {
            if (viewMode == ViewMode.LIST) IconGrid() else IconList()
        },
        onClick = {
            onDismiss()
            actions.toggleViewMode()
        },
    )
    DropdownMenuItem(
        text = {
            Text(
                stringResource(
                    if (showHidden) R.string.hide_hidden else R.string.show_hidden,
                ),
            )
        },
        leadingIcon = { if (showHidden) IconVisibilityOff() else IconVisible() },
        onClick = {
            onDismiss()
            actions.toggleHidden()
        },
    )
    if (!isReadOnly) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.select_all)) },
            onClick = {
                onDismiss()
                actions.selectAll()
            },
        )
    }
    if (canModifyHere) {
        HorizontalDivider()
        DropdownMenuItem(
            text = { Text(stringResource(R.string.new_folder)) },
            leadingIcon = { IconNewFolder() },
            onClick = {
                onDismiss()
                onShowNewFolder()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.new_file)) },
            leadingIcon = { IconNewFile() },
            onClick = {
                onDismiss()
                onShowNewFile()
            },
        )
    }
}
