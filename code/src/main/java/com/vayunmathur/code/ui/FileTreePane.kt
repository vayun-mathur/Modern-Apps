package com.vayunmathur.code.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.code.R
import com.vayunmathur.code.platform.CodeActions
import com.vayunmathur.code.platform.CodeUiState
import com.vayunmathur.code.platform.TreeRowUiState
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconChevronRight
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconEdit
import com.vayunmathur.library.ui.IconFile
import com.vayunmathur.library.ui.IconFolder
import com.vayunmathur.library.ui.IconFolderOpen
import com.vayunmathur.library.ui.IconKeyboardArrowDown
import com.vayunmathur.library.ui.IconMoreVert
import com.vayunmathur.library.ui.IconNewFile
import com.vayunmathur.library.ui.IconNewFolder
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OverflowMenu
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.R as UiR

/**
 * The drawer's file browser: a header with folder/create actions and a lazily-built, flat file
 * tree. Tapping a directory expands/collapses it; tapping a file opens it (and the caller closes
 * the drawer). Each row carries an overflow menu for create/rename/delete. File-management
 * dialogs are routes: the pane only reports which one to open (identity in the route
 * arguments), so the ViewModel stays focused on the model.
 */
@Composable
fun FileTreePane(
    state: CodeUiState,
    actions: CodeActions,
    onOpenFolder: () -> Unit,
    onOpenFile: () -> Unit,
    onFileOpened: () -> Unit,
    onOpenNewFile: (Int?) -> Unit = {},
    onOpenNewFolder: (Int?) -> Unit = {},
    onOpenRename: (Int, String) -> Unit = { _, _ -> },
    onOpenDelete: (Int, String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = state.rootName ?: stringResource(R.string.explorer),
                modifier = Modifier.weight(1f).semantics { heading() },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium,
            )
            if (state.folderOpen) {
                IconButton(onClick = { onOpenNewFile(null) }) { IconNewFile() }
                IconButton(onClick = { onOpenNewFolder(null) }) { IconNewFolder() }
            }
            IconButton(onClick = onOpenFolder) { IconFolderOpen() }
        }
        HorizontalDivider()

        if (!state.folderOpen) {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                IconFolder(Modifier.size(48.dp).clearAndSetSemantics {})
                Spacer(Modifier.size(12.dp))
                Text(
                    stringResource(R.string.no_folder_opened),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.size(12.dp))
                Button(onClick = onOpenFolder) { Text(stringResource(R.string.open_folder)) }
                Spacer(Modifier.size(8.dp))
                TextButton(onClick = onOpenFile) { Text(stringResource(R.string.open_file)) }
            }
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                // Positional keys: the flat tree can hold two files with the same name at the
                // same depth, and the rows themselves carry no state worth preserving.
                itemsIndexed(state.nodes) { index, node ->
                    TreeRow(
                        node = node,
                        onClick = {
                            val wasFile = !node.isDirectory
                            actions.toggleNode(index)
                            if (wasFile) onFileOpened()
                        },
                        onOpenNewFile = onOpenNewFile,
                        onOpenNewFolder = onOpenNewFolder,
                        onOpenRename = onOpenRename,
                        onOpenDelete = onOpenDelete,
                        index = index,
                    )
                }
            }
        }
    }
}

@Composable
private fun TreeRow(
    node: TreeRowUiState,
    onClick: () -> Unit,
    onOpenNewFile: (Int?) -> Unit,
    onOpenNewFolder: (Int?) -> Unit,
    onOpenRename: (Int, String) -> Unit,
    onOpenDelete: (Int, String) -> Unit,
    index: Int,
) {
    val expandedDesc = stringResource(if (node.expanded) R.string.state_expanded else R.string.state_collapsed)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .semantics {
                    if (node.isDirectory) stateDescription = expandedDesc
                }.clickable(onClick = onClick)
                .padding(start = (node.depth * 16 + 8).dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (node.isDirectory) {
            if (node.expanded) {
                IconKeyboardArrowDown(Modifier.size(20.dp).clearAndSetSemantics {})
            } else {
                IconChevronRight(Modifier.size(20.dp).clearAndSetSemantics {})
            }
        } else {
            Spacer(Modifier.width(20.dp))
        }
        Spacer(Modifier.width(4.dp))
        when {
            node.isDirectory && node.expanded -> IconFolderOpen(Modifier.size(20.dp).clearAndSetSemantics {})
            node.isDirectory -> IconFolder(Modifier.size(20.dp).clearAndSetSemantics {})
            else -> IconFile(Modifier.size(20.dp).clearAndSetSemantics {})
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = node.name,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        OverflowMenu(icon = { IconMoreVert() }) {
            if (node.isDirectory) {
                Item(text = stringResource(R.string.new_file)) {
                    onOpenNewFile(index)
                }
                Item(text = stringResource(R.string.new_folder)) {
                    onOpenNewFolder(index)
                }
            }
            Item(
                text = stringResource(UiR.string.rename),
                leadingIcon = { IconEdit() },
            ) { onOpenRename(index, node.name) }
            Item(
                text = stringResource(UiR.string.delete),
                leadingIcon = { IconDelete() },
            ) { onOpenDelete(index, node.name) }
        }
    }
}
