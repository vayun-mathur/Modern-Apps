package com.vayunmathur.code.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.code.R
import com.vayunmathur.code.platform.EditorViewModel
import com.vayunmathur.code.platform.clearTerminal
import com.vayunmathur.code.platform.openExternal
import com.vayunmathur.code.platform.startTerminal
import com.vayunmathur.code.platform.terminalInterrupt
import com.vayunmathur.code.platform.terminalSend
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconStop
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.util.AppMessages

private const val EDITOR_PAGE_TAG = "EditorPage"

/**
 * Binds [EditorViewModel] to the stateless [EditorScreen].
 *
 * The document picker stays here: it needs an activity result launcher, which is
 * exactly what a `@Preview` cannot provide. Dialogs are routes: the `onOpen…Dialog`
 * callbacks push them, and the route entries render them. On expanded windows with an open
 * folder, the terminal can also dock inline below the editor via [CodeWideLayout].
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
    val expanded = isExpandedWidth()
    val noFilePickerMessage = stringResource(R.string.error_no_file_picker)
    var showDockedTerminal by rememberSaveable { mutableStateOf(false) }
    val fileLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument(),
        ) { uri -> uri?.let(viewModel::openExternal) }

    val launchFilePicker = {
        try {
            fileLauncher.launch(arrayOf("*/*"))
        } catch (e: ActivityNotFoundException) {
            Log.error(EDITOR_PAGE_TAG, "No activity available for OpenDocument", e)
            AppMessages.show(noFilePickerMessage)
        }
    }

    // The command palette (a dialog route) asks for the system file picker by
    // bumping this counter; the launcher itself must live in this entry.
    LaunchedEffect(fileRequest) {
        if (fileRequest > 0) launchFilePicker()
    }

    val hasFolder = viewModel.rootName != null
    LaunchedEffect(expanded, showDockedTerminal, hasFolder) {
        if (expanded && showDockedTerminal && hasFolder) {
            viewModel.startTerminal()
        }
    }

    EditorScreen(
        state = viewModel.uiState,
        actions = viewModel.actions,
        onOpenFolder = onOpenFolder,
        onOpenFile = launchFilePicker,
        onOpenSettings = onOpenSettings,
        onOpenSearch = onOpenSearch,
        onOpenGit = onOpenGit,
        onOpenTerminal = {
            if (expanded && hasFolder) {
                showDockedTerminal = !showDockedTerminal
            } else {
                onOpenTerminal()
            }
        },
        onOpenPreview = onOpenPreview,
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
        showTerminalPanel = expanded && showDockedTerminal && hasFolder,
        terminalPanel = { panelModifier ->
            DockedTerminalPanel(
                lines = viewModel.terminalLines,
                hasFolder = hasFolder,
                onRun = { viewModel.terminalSend(it) },
                onInterrupt = { viewModel.terminalInterrupt() },
                onClear = { viewModel.clearTerminal() },
                onClose = { showDockedTerminal = false },
                modifier = panelModifier,
            )
        },
    )
}

@Composable
internal fun DockedTerminalPanel(
    lines: List<String>,
    hasFolder: Boolean,
    onRun: (String) -> Unit,
    onInterrupt: () -> Unit,
    onClear: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val restartCd = stringResource(R.string.terminal_restart_cd)
    val clearCd = stringResource(R.string.terminal_clear_cd)
    val closeCd = stringResource(R.string.terminal_close_cd)
    Column(modifier) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(start = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.terminal),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            IconButton(
                onClick = onInterrupt,
                enabled = hasFolder,
                modifier = Modifier.semantics { contentDescription = restartCd },
            ) { IconStop(Modifier.clearAndSetSemantics {}) }
            IconButton(
                onClick = onClear,
                modifier = Modifier.semantics { contentDescription = clearCd },
            ) { IconDelete(Modifier.clearAndSetSemantics {}) }
            IconButton(
                onClick = onClose,
                modifier = Modifier.semantics { contentDescription = closeCd },
            ) { IconClose(Modifier.clearAndSetSemantics {}) }
        }
        TerminalContent(
            lines = lines,
            hasFolder = hasFolder,
            onRun = onRun,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )
    }
}
