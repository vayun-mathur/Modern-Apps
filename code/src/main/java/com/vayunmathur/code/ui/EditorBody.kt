package com.vayunmathur.code.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vayunmathur.code.R
import com.vayunmathur.code.platform.CodeActions
import com.vayunmathur.code.platform.CodeUiState
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCode
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/** The tab strip / toolbar / editor column shared by the drawer and Expanded layouts. */
@Composable
internal fun EditorBody(
    state: CodeUiState,
    actions: CodeActions,
    onOpenFolder: () -> Unit,
    onOpenFile: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenGit: () -> Unit,
    onOpenTerminal: () -> Unit,
    onOpenPreview: () -> Unit,
    onOpenQuickOpen: () -> Unit,
    onOpenPalette: () -> Unit,
    onOpenOutline: () -> Unit,
    onResolveConflicts: () -> Unit,
    onOpenProblems: () -> Unit,
    onToggleFind: () -> Unit,
    onGoToLine: () -> Unit,
    showFind: Boolean,
    onCloseFind: () -> Unit,
    initialFind: String?,
    modifier: Modifier = Modifier,
    onOpenDiscardTab: (Int) -> Unit = {},
) {
    Column(modifier) {
        val tab = state.currentTab
        if (tab == null) {
            EmptyEditorState(onOpenFolder = onOpenFolder, onOpenFile = onOpenFile)
        } else {
            TabStrip(state, actions, onOpenDiscardTab)
            HorizontalDivider()
            EditorToolbar(
                state = state,
                actions = actions,
                onToggleFind = onToggleFind,
                onGoToLine = onGoToLine,
                onOpenSearch = onOpenSearch,
                onOpenGit = onOpenGit,
                onOpenTerminal = onOpenTerminal,
                onOpenPreview = onOpenPreview,
                onOpenQuickOpen = onOpenQuickOpen,
                onOpenPalette = onOpenPalette,
                onOpenOutline = onOpenOutline,
                onResolveConflicts = onResolveConflicts,
                onOpenProblems = onOpenProblems,
            )
            HorizontalDivider()
            if (tab.changedOnDisk) {
                DiskChangedBanner(
                    onReload = { actions.reloadFromDisk() },
                    onKeep = { actions.dismissDiskChange() },
                )
                HorizontalDivider()
            }
            val secondaryTab = state.secondaryTab
            if (secondaryTab != null) {
                SplitEditors(
                    state = state,
                    actions = actions,
                    primary = tab,
                    secondary = secondaryTab,
                    showFind = showFind,
                    onCloseFind = onCloseFind,
                    initialQuery = initialFind.orEmpty(),
                    modifier = Modifier.weight(1f),
                )
            } else {
                if (state.experimentalEditor) {
                    CodeEditorView(
                        tab = tab,
                        actions = actions,
                        fontSize = state.fontSize,
                        editorTheme = state.editorTheme,
                        modifier = Modifier.weight(1f),
                        tabWidth = state.tabWidth,
                        softWrap = state.softWrap,
                        showWhitespace = state.showWhitespace,
                        showIndentGuides = state.showIndentGuides,
                        showMinimap = state.showMinimap,
                        showFind = showFind,
                        onCloseFind = onCloseFind,
                        initialQuery = initialFind.orEmpty(),
                        completions = state.completions,
                        showCompletions = state.showCompletions,
                        diagnostics = state.diagnostics,
                    )
                } else {
                    CodeEditor(
                        tab = tab,
                        actions = actions,
                        softWrap = state.softWrap,
                        fontSize = state.fontSize,
                        showFind = showFind,
                        onCloseFind = onCloseFind,
                        modifier = Modifier.weight(1f),
                        initialQuery = initialFind.orEmpty(),
                        completions = state.completions,
                        showCompletions = state.showCompletions,
                        editorTheme = state.editorTheme,
                        diagnostics = state.diagnostics,
                    )
                }
            }
        }
    }
}

/** Expanded scaffold: tree beside the editor under one app bar, with an optional docked terminal. */
@Composable
internal fun ExpandedEditorScaffold(
    state: CodeUiState,
    actions: CodeActions,
    onOpenFolder: () -> Unit,
    onOpenFile: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenGit: () -> Unit,
    onOpenTerminal: () -> Unit,
    onOpenPreview: () -> Unit,
    showFind: Boolean,
    onToggleFind: () -> Unit,
    onGoToLine: () -> Unit,
    onOpenQuickOpen: () -> Unit,
    onOpenPalette: () -> Unit,
    onOpenOutline: () -> Unit,
    onResolveConflicts: () -> Unit,
    onOpenProblems: () -> Unit,
    initialFind: String?,
    onCloseFind: () -> Unit = onToggleFind,
    onOpenDiscardTab: (Int) -> Unit = {},
    onOpenNewFile: (Int?) -> Unit = {},
    onOpenNewFolder: (Int?) -> Unit = {},
    onOpenRenameNode: (Int, String) -> Unit = { _, _ -> },
    onOpenDeleteNode: (Int, String) -> Unit = { _, _ -> },
    showTerminalPanel: Boolean = false,
    terminalPanel: (@Composable (Modifier) -> Unit)? = null,
) {
    AppScaffold(
        title = state.currentTab?.name ?: stringResource(R.string.app_name),
        actions = {
            IconButton(onClick = onOpenQuickOpen) { IconSearch() }
            IconButton(onClick = onOpenSettings) { IconSettings() }
        },
    ) { padding ->
        CodeWideLayout(
            tree = { treeModifier ->
                FileTreePane(
                    state = state,
                    actions = actions,
                    onOpenFolder = onOpenFolder,
                    onOpenFile = onOpenFile,
                    onFileOpened = {},
                    onOpenNewFile = onOpenNewFile,
                    onOpenNewFolder = onOpenNewFolder,
                    onOpenRename = onOpenRenameNode,
                    onOpenDelete = onOpenDeleteNode,
                    modifier = treeModifier,
                )
            },
            editor = { editorModifier ->
                EditorBody(
                    state = state,
                    actions = actions,
                    onOpenFolder = onOpenFolder,
                    onOpenFile = onOpenFile,
                    onOpenSearch = onOpenSearch,
                    onOpenGit = onOpenGit,
                    onOpenTerminal = onOpenTerminal,
                    onOpenPreview = onOpenPreview,
                    onOpenQuickOpen = onOpenQuickOpen,
                    onOpenPalette = onOpenPalette,
                    onOpenOutline = onOpenOutline,
                    onResolveConflicts = onResolveConflicts,
                    onOpenProblems = onOpenProblems,
                    onToggleFind = onToggleFind,
                    onGoToLine = onGoToLine,
                    onOpenDiscardTab = onOpenDiscardTab,
                    showFind = showFind,
                    onCloseFind = onCloseFind,
                    initialFind = initialFind,
                    modifier = editorModifier,
                )
            },
            terminal = { panelModifier -> terminalPanel?.invoke(panelModifier) },
            showTerminal = showTerminalPanel && terminalPanel != null,
            modifier = Modifier.fillMaxSize().padding(padding),
        )
    }
}

/** Shown when nothing is open: prompts the user to open a folder or a single file. */
@Composable
internal fun EmptyEditorState(
    onOpenFolder: () -> Unit,
    onOpenFile: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        IconCode(
            Modifier.size(64.dp).clearAndSetSemantics {},
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.size(16.dp))
        Text(stringResource(R.string.no_file_open), style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.size(8.dp))
        Text(
            stringResource(R.string.open_a_folder_to_browse_your_project_or),
            modifier = Modifier.widthIn(max = 480.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.size(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onOpenFolder) { Text(stringResource(R.string.open_folder)) }
            Button(onClick = onOpenFile) { Text(stringResource(R.string.open_file)) }
        }
    }
}
