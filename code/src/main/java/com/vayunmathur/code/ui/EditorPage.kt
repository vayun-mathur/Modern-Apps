package com.vayunmathur.code.ui

import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.vayunmathur.code.platform.EditorViewModel
import com.vayunmathur.code.platform.openExternal

/**
 * Binds [EditorViewModel] to the stateless [EditorScreen].
 *
 * The two document pickers stay here: they need an activity result launcher, which is
 * exactly what a `@Preview` cannot provide. Dialogs are routes: the `onOpen…Dialog`
 * callbacks push them, and the route entries render them.
 */
@Composable
fun EditorPage(
    viewModel: EditorViewModel,
    onOpenSettings: () -> Unit = {},
    onOpenSearch: () -> Unit = {},
    onOpenFolder: () -> Unit = {},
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
    findRequest: Int = 0,
    fileRequest: Int = 0,
) {
    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(viewModel::openExternal) }
    val activity = LocalActivity.current

    // The command palette (a dialog route) asks for the system file picker by
    // bumping this counter; the launcher itself must live in this entry.
    LaunchedEffect(fileRequest) {
        if (fileRequest > 0) fileLauncher.launch(arrayOf("*/*"))
    }

    EditorScreen(
        state = viewModel.uiState,
        actions = viewModel.actions,
        onOpenFolder = onOpenFolder,
        onOpenFile = { fileLauncher.launch(arrayOf("*/*")) },
        onOpenSettings = onOpenSettings,
        onOpenSearch = onOpenSearch,
        onOpenGit = onOpenGit,
        onOpenTerminal = onOpenTerminal,
        onOpenPreview = onOpenPreview,
        onExitApp = { activity?.finish() },
        onOpenQuickOpenDialog = onOpenQuickOpenDialog,
        onOpenCommandPaletteDialog = onOpenCommandPaletteDialog,
        onOpenGoToLineDialog = onOpenGoToLineDialog,
        onOpenOutlineDialog = onOpenOutlineDialog,
        onOpenMergeResolverDialog = onOpenMergeResolverDialog,
        onOpenProblemsDialog = onOpenProblemsDialog,
        onOpenExitGuardDialog = onOpenExitGuardDialog,
        onOpenDiscardTabDialog = onOpenDiscardTabDialog,
        onOpenNewFileDialog = onOpenNewFileDialog,
        onOpenNewFolderDialog = onOpenNewFolderDialog,
        onOpenRenameNodeDialog = onOpenRenameNodeDialog,
        onOpenDeleteNodeDialog = onOpenDeleteNodeDialog,
        findRequest = findRequest,
    )
}
