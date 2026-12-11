package com.vayunmathur.code.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import com.vayunmathur.code.R
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.code.Route
import com.vayunmathur.code.data.EditorPrefs
import com.vayunmathur.code.domain.extractSymbols
import com.vayunmathur.code.domain.syntax.EditorThemes
import com.vayunmathur.code.platform.EditorViewModel
import com.vayunmathur.code.platform.gitCreateBranch
import com.vayunmathur.code.ui.dialogs.ChoiceDialog
import com.vayunmathur.code.ui.dialogs.DeleteNodeDialog
import com.vayunmathur.code.ui.dialogs.DiscardTabDialog
import com.vayunmathur.code.ui.dialogs.ExitGuardDialog
import com.vayunmathur.code.ui.dialogs.FuzzyPickerDialog
import com.vayunmathur.code.ui.dialogs.GoToLineDialog
import com.vayunmathur.code.ui.dialogs.MergeResolverDialog
import com.vayunmathur.code.ui.dialogs.NameDialog
import com.vayunmathur.code.ui.dialogs.NewBranchDialog
import com.vayunmathur.code.ui.dialogs.SnippetEditDialog
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.NavBackStack

/**
 * Dialog destinations for code: every dialog is a [Route] with `DialogPage()`
 * metadata, its identity in the route arguments, and stateless content under
 * `ui/dialogs/` rendered unconditionally here — never `show…` state in the
 * screen that asked. ConfirmDialog-based contents dismiss before confirming,
 * so their `onConfirm` only runs the action; AlertDialog-based contents call
 * `onConfirm`/`onSelect` themselves, so those entries pop after the action.
 */
fun EntryProviderScope<Route>.codeDialogEntries(
    backStack: NavBackStack<Route>,
    viewModel: EditorViewModel,
    onShowFind: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenFolder: () -> Unit,
    onOpenFile: () -> Unit,
    onOpenGit: () -> Unit,
    onOpenTerminal: () -> Unit,
    onOpenPreview: () -> Unit,
) {
    entry<Route.QuickOpenDialog>(metadata = DialogPage()) {
        val state = viewModel.uiState
        FuzzyPickerDialog(
            title = stringResource(R.string.quick_open),
            placeholder = stringResource(UiR.string.search),
            items = quickOpenItems(state) { path ->
                viewModel.actions.openPath(path)
                backStack.pop()
            },
            emptyQueryItems = recentOpenItems(state) { path ->
                viewModel.actions.openPath(path)
                backStack.pop()
            },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.CommandPaletteDialog>(metadata = DialogPage()) {
        // A palette command that opens another destination replaces this dialog
        // (pop, then push); ordinary commands just pop after running.
        var replaced = false
        fun replaceWith(route: Route) {
            replaced = true
            backStack.pop()
            backStack.add(route)
        }
        val commands = editorCommands(
            actions = viewModel.actions,
            onToggleFind = {
                replaced = true
                backStack.pop()
                onShowFind()
            },
            onGoToLine = { replaceWith(Route.GoToLineDialog) },
            onQuickOpen = {
                viewModel.actions.refreshProjectFiles()
                replaceWith(Route.QuickOpenDialog)
            },
            onOutline = { replaceWith(Route.OutlineDialog) },
            onResolveConflicts = { replaceWith(Route.MergeResolverDialog) },
            onProblems = { replaceWith(Route.ProblemsDialog) },
            onOpenSearch = {
                replaced = true
                backStack.pop()
                onOpenSearch()
            },
            onOpenGit = { replaced = true; backStack.pop(); onOpenGit() },
            onOpenTerminal = { replaced = true; backStack.pop(); onOpenTerminal() },
            onOpenPreview = { replaced = true; backStack.pop(); onOpenPreview() },
            onOpenSettings = { replaced = true; backStack.pop(); onOpenSettings() },
            onOpenFolder = { replaced = true; backStack.pop(); onOpenFolder() },
            onOpenFile = { replaced = true; backStack.pop(); onOpenFile() },
        )
        FuzzyPickerDialog(
            title = stringResource(R.string.command_palette),
            placeholder = stringResource(UiR.string.search),
            items = commands.map { item ->
                PickerItem(item.primary, item.secondary, item.matchKey) {
                    replaced = false
                    item.onSelect()
                    if (!replaced) backStack.pop()
                }
            },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.GoToLineDialog>(metadata = DialogPage()) {
        GoToLineDialog(
            onGo = { viewModel.actions.goToLine(it) },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.OutlineDialog>(metadata = DialogPage()) {
        val state = viewModel.uiState
        val tab = state.activeTab
        val symbols = remember(tab?.value?.text, tab?.language) {
            if (tab == null) emptyList() else extractSymbols(tab.value.text, tab.language)
        }
        FuzzyPickerDialog(
            title = stringResource(R.string.go_to_symbol),
            placeholder = stringResource(UiR.string.search),
            items = symbols.map { symbol ->
                PickerItem(
                    primary = symbol.name,
                    secondary = "${symbol.kind.name.lowercase()} \u00B7 ${symbol.line}",
                    matchKey = symbol.name,
                ) {
                    viewModel.actions.goToLine(symbol.line)
                    backStack.pop()
                }
            },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.MergeResolverDialog>(metadata = DialogPage()) {
        val text = viewModel.uiState.activeTab?.value?.text.orEmpty()
        MergeResolverDialog(
            text = text,
            onResolve = { viewModel.actions.resolveConflicts(it) },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.ProblemsDialog>(metadata = DialogPage()) {
        val state = viewModel.uiState
        FuzzyPickerDialog(
            title = stringResource(R.string.problems),
            placeholder = stringResource(UiR.string.search),
            items = state.diagnostics.map { d ->
                PickerItem(
                    primary = d.message,
                    secondary = "${d.severity.name.lowercase()} \u00B7 ${d.line + 1}",
                    matchKey = d.message,
                ) {
                    viewModel.actions.goToLine(d.line + 1)
                    backStack.pop()
                }
            },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.ExitGuardDialog>(metadata = DialogPage()) {
        ExitGuardHost(backStack, viewModel)
    }
    entry<Route.DiscardTabDialog>(metadata = DialogPage()) { route ->
        DiscardTabDialog(
            onConfirm = { viewModel.actions.closeTab(route.index) },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.NewFileDialog>(metadata = DialogPage()) { route ->
        NameDialog(
            title = stringResource(R.string.new_file),
            confirmLabel = stringResource(UiR.string.create),
            onConfirm = { name ->
                viewModel.actions.createFile(route.parentIndex, name)
                backStack.pop()
            },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.NewFolderDialog>(metadata = DialogPage()) { route ->
        NameDialog(
            title = stringResource(R.string.new_folder),
            confirmLabel = stringResource(UiR.string.create),
            onConfirm = { name ->
                viewModel.actions.createFolder(route.parentIndex, name)
                backStack.pop()
            },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.RenameNodeDialog>(metadata = DialogPage()) { route ->
        NameDialog(
            title = stringResource(UiR.string.rename),
            confirmLabel = stringResource(UiR.string.rename),
            initial = route.current,
            onConfirm = { name ->
                viewModel.actions.renameNode(route.index, name)
                backStack.pop()
            },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.DeleteNodeDialog>(metadata = DialogPage()) { route ->
        DeleteNodeDialog(
            name = route.name,
            onConfirm = { viewModel.actions.deleteNode(route.index) },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.NewBranchDialog>(metadata = DialogPage()) {
        NewBranchDialog(
            onCreate = { name ->
                viewModel.gitCreateBranch(name)
                backStack.pop()
            },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.ThemeChoiceDialog>(metadata = DialogPage()) {
        ChoiceDialog(
            title = stringResource(R.string.theme),
            options = listOf(
                EditorPrefs.THEME_SYSTEM to stringResource(R.string.theme_system),
                EditorPrefs.THEME_LIGHT to stringResource(R.string.theme_light),
                EditorPrefs.THEME_DARK to stringResource(R.string.theme_dark),
            ),
            selected = viewModel.themeMode,
            onSelect = { mode ->
                viewModel.actions.setThemeMode(mode)
                backStack.pop()
            },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.TabWidthChoiceDialog>(metadata = DialogPage()) {
        ChoiceDialog(
            title = stringResource(R.string.tab_width),
            options = listOf(2, 4, 8).map { it to it.toString() },
            selected = viewModel.tabWidth,
            onSelect = { width ->
                viewModel.actions.setTabWidth(width)
                backStack.pop()
            },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.EditorThemeChoiceDialog>(metadata = DialogPage()) {
        ChoiceDialog(
            title = stringResource(R.string.editor_theme),
            options = EditorThemes.ALL,
            selected = viewModel.editorTheme,
            onSelect = { theme ->
                viewModel.setEditorTheme(theme)
                backStack.pop()
            },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.SnippetEditDialog>(metadata = DialogPage()) { route ->
        val existing = if (route.index >= 0) viewModel.userSnippets.getOrNull(route.index) else null
        SnippetEditDialog(
            initial = existing,
            onSave = { snippet ->
                if (route.index >= 0) viewModel.updateSnippet(route.index, snippet) else viewModel.addSnippet(snippet)
                backStack.pop()
            },
            onDismiss = { backStack.pop() },
        )
    }
}

/** Exit guard host: leaving the editor finishes the activity after popping this dialog. */
@Composable
private fun ExitGuardHost(backStack: NavBackStack<Route>, viewModel: EditorViewModel) {
    val activity = LocalActivity.current
    ExitGuardDialog(
        onSaveAllAndExit = {
            viewModel.actions.saveAll()
            backStack.pop()
            activity?.finish()
        },
        onDiscardAndExit = {
            backStack.pop()
            activity?.finish()
        },
        onDismiss = { backStack.pop() },
    )
}
