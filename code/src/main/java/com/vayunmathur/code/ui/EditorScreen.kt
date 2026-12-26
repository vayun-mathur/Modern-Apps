package com.vayunmathur.code.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import com.vayunmathur.code.R
import com.vayunmathur.code.platform.CodeActions
import com.vayunmathur.code.platform.CodeUiState
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DrawerValue
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconMenu
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.ModalDrawerSheet
import com.vayunmathur.library.ui.ModalNavigationDrawer
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.rememberDrawerState
import kotlinx.coroutines.launch

/**
 * Top-level editor scaffold: a navigation drawer holding the [FileTreePane], a top bar to
 * open it, then a tab strip, toolbar, optional find bar and the [CodeEditor] itself. Opening a
 * folder navigates to the in-app folder browser; single files still use the system file picker.
 *
 * Dialogs (quick-open, command palette, go-to-line, outline, merge resolver, problems,
 * exit guard, tab/tree confirmations) are navigation routes, not local state here: this
 * screen only reports which dialog to open through the `onOpen…Dialog` callbacks, and the
 * route entries render the dialog content. The find bar is in-screen sub-state and stays.
 *
 * No dependency on the ViewModel, so it can be rendered from a `@Preview` — see
 * `src/screenshotTest`, which is where the store listing images come from.
 */
@Composable
fun EditorScreen(
    state: CodeUiState,
    actions: CodeActions,
    onOpenFolder: () -> Unit = {},
    onOpenFile: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenSearch: () -> Unit = {},
    onOpenGit: () -> Unit = {},
    onOpenTerminal: () -> Unit = {},
    onOpenPreview: () -> Unit = {},
    onOpenQuickOpenDialog: () -> Unit = {},
    onOpenCommandPaletteDialog: () -> Unit = {},
    onOpenGoToLineDialog: () -> Unit = {},
    onOpenOutlineDialog: () -> Unit = {},
    onOpenMergeResolverDialog: () -> Unit = {},
    onOpenProblemsDialog: () -> Unit = {},
    onOpenExitGuardDialog: () -> Unit = {},
    onOpenDiscardTabDialog: (Int) -> Unit = {},
    onOpenNewFileDialog: (Int?) -> Unit = {},
    onOpenNewFolderDialog: (Int?) -> Unit = {},
    onOpenRenameNodeDialog: (Int, String) -> Unit = { _, _ -> },
    onOpenDeleteNodeDialog: (Int, String) -> Unit = { _, _ -> },
    /**
     * Incremented by the command-palette route entry when its Find command is chosen:
     * each new value opens the in-screen find bar once.
     */
    findRequest: Int = 0,
    /**
     * Seeds for the screen's own UI-only state (is the drawer showing, is the find bar open
     * and on what query). The app always takes the defaults; previews set them so a given
     * screen can be captured without driving the UI to get there.
     */
    initialDrawerOpen: Boolean = false,
    initialFind: String? = null,
    showTerminalPanel: Boolean = false,
    terminalPanel: (@Composable (Modifier) -> Unit)? = null,
) {
    val drawerState =
        rememberDrawerState(
            if (initialDrawerOpen) DrawerValue.Open else DrawerValue.Closed,
        )
    val scope = rememberCoroutineScope()
    var showFind by rememberSaveable(initialFind) { mutableStateOf(initialFind != null) }
    val anyDirty = state.tabs.any { it.isDirty }

    LaunchedEffect(findRequest) {
        if (findRequest > 0) showFind = true
    }

    // Guard back/close when there are unsaved changes; the guard is a dialog route
    // offering Save all / Discard / Cancel.
    BackHandler(enabled = anyDirty) { onOpenExitGuardDialog() }

    // Expanded windows keep the tree beside the editor instead of in a drawer.
    val expanded = isExpandedWidth()

    Box(
        Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || !event.isCtrlPressed) {
                    return@onPreviewKeyEvent false
                }
                when (event.key) {
                    Key.P -> {
                        if (event.isShiftPressed) {
                            onOpenCommandPaletteDialog()
                        } else {
                            actions.refreshProjectFiles()
                            onOpenQuickOpenDialog()
                        }
                        true
                    }
                    Key.O -> {
                        if (event.isShiftPressed) {
                            onOpenOutlineDialog()
                            true
                        } else {
                            false
                        }
                    }
                    else -> false
                }
            },
    ) {
        if (expanded) {
            ExpandedEditorScaffold(
                state = state,
                actions = actions,
                onOpenFolder = onOpenFolder,
                onOpenFile = onOpenFile,
                onOpenSettings = onOpenSettings,
                onOpenSearch = onOpenSearch,
                onOpenGit = onOpenGit,
                onOpenTerminal = onOpenTerminal,
                onOpenPreview = onOpenPreview,
                showFind = showFind,
                onToggleFind = { showFind = !showFind },
                onCloseFind = { showFind = false },
                onGoToLine = onOpenGoToLineDialog,
                onOpenQuickOpen = {
                    actions.refreshProjectFiles()
                    onOpenQuickOpenDialog()
                },
                onOpenPalette = onOpenCommandPaletteDialog,
                onOpenOutline = onOpenOutlineDialog,
                onResolveConflicts = onOpenMergeResolverDialog,
                onOpenProblems = onOpenProblemsDialog,
                onOpenDiscardTab = onOpenDiscardTabDialog,
                onOpenNewFile = onOpenNewFileDialog,
                onOpenNewFolder = onOpenNewFolderDialog,
                onOpenRenameNode = onOpenRenameNodeDialog,
                onOpenDeleteNode = onOpenDeleteNodeDialog,
                initialFind = initialFind,
                showTerminalPanel = showTerminalPanel,
                terminalPanel = terminalPanel,
            )
        } else {
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    ModalDrawerSheet {
                        FileTreePane(
                            state = state,
                            actions = actions,
                            onOpenFolder = {
                                scope.launch { drawerState.close() }
                                onOpenFolder()
                            },
                            onOpenFile = onOpenFile,
                            onFileOpened = { scope.launch { drawerState.close() } },
                            onOpenNewFile = onOpenNewFileDialog,
                            onOpenNewFolder = onOpenNewFolderDialog,
                            onOpenRename = onOpenRenameNodeDialog,
                            onOpenDelete = onOpenDeleteNodeDialog,
                        )
                    }
                },
            ) {
                AppScaffold(
                    title = state.currentTab?.name ?: stringResource(R.string.app_name),
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) { IconMenu() }
                    },
                    actions = {
                        IconButton(
                            onClick = {
                                actions.refreshProjectFiles()
                                onOpenQuickOpenDialog()
                            },
                        ) { IconSearch() }
                        IconButton(onClick = onOpenSettings) { IconSettings() }
                    },
                ) { padding ->
                    EditorBody(
                        state = state,
                        actions = actions,
                        onOpenFolder = onOpenFolder,
                        onOpenFile = onOpenFile,
                        onOpenSearch = onOpenSearch,
                        onOpenGit = onOpenGit,
                        onOpenTerminal = onOpenTerminal,
                        onOpenPreview = onOpenPreview,
                        onOpenQuickOpen = {
                            actions.refreshProjectFiles()
                            onOpenQuickOpenDialog()
                        },
                        onOpenPalette = onOpenCommandPaletteDialog,
                        onOpenOutline = onOpenOutlineDialog,
                        onResolveConflicts = onOpenMergeResolverDialog,
                        onOpenProblems = onOpenProblemsDialog,
                        onToggleFind = { showFind = !showFind },
                        onGoToLine = onOpenGoToLineDialog,
                        onOpenDiscardTab = onOpenDiscardTabDialog,
                        showFind = showFind,
                        onCloseFind = { showFind = false },
                        initialFind = initialFind,
                        modifier = Modifier.fillMaxSize().padding(padding),
                    )
                }
            }
        }
    }
}
