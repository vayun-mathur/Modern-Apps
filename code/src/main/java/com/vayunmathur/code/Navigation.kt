package com.vayunmathur.code

import android.os.Environment
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.vayunmathur.code.platform.EditorViewModel
import com.vayunmathur.code.ui.CodeLoadingScreen
import com.vayunmathur.code.ui.EditorPage
import com.vayunmathur.code.ui.FolderBrowserPage
import com.vayunmathur.code.ui.GitPage
import com.vayunmathur.code.ui.PreviewPage
import com.vayunmathur.code.ui.SearchPage
import com.vayunmathur.code.ui.SettingsPage
import com.vayunmathur.code.ui.SnippetsPage
import com.vayunmathur.code.ui.TerminalPage
import com.vayunmathur.code.ui.codeDialogEntries
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.OpenSettingsIfRequested
import com.vayunmathur.library.util.rememberLoadingNavBackStack

@Composable
fun Navigation(viewModel: EditorViewModel) {
    val hasLoaded by viewModel.hasLoaded.collectAsState()
    val backStack = rememberLoadingNavBackStack<Route>(
        loading = Route.Loading,
        ready = hasLoaded,
        target = { Route.Editor },
    )
    // Land on settings when opened from the system App Info page.
    backStack.OpenSettingsIfRequested(Route.Settings)
    // The command palette's Find command opens the editor's in-screen find bar:
    // the palette entry bumps this counter and the editor entry opens the bar.
    var findRequest by remember { mutableIntStateOf(0) }
    var fileRequest by remember { mutableIntStateOf(0) }
    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) {
            CodeLoadingScreen(onOpenSettings = { backStack.add(Route.Settings) })
        }
        entry<Route.Editor> {
            EditorPage(
                viewModel,
                onOpenSettings = { backStack.add(Route.Settings) },
                onOpenSearch = { backStack.add(Route.Search) },
                onOpenFolder = {
                    backStack.add(Route.FolderBrowser(Environment.getExternalStorageDirectory().absolutePath))
                },
                onOpenGit = { backStack.add(Route.Git) },
                onOpenTerminal = { backStack.add(Route.Terminal) },
                onOpenPreview = { backStack.add(Route.Preview) },
                onOpenQuickOpenDialog = { backStack.add(Route.QuickOpenDialog) },
                onOpenCommandPaletteDialog = { backStack.add(Route.CommandPaletteDialog) },
                onOpenGoToLineDialog = { backStack.add(Route.GoToLineDialog) },
                onOpenOutlineDialog = { backStack.add(Route.OutlineDialog) },
                onOpenMergeResolverDialog = { backStack.add(Route.MergeResolverDialog) },
                onOpenProblemsDialog = { backStack.add(Route.ProblemsDialog) },
                onOpenExitGuardDialog = { backStack.add(Route.ExitGuardDialog) },
                onOpenDiscardTabDialog = { backStack.add(Route.DiscardTabDialog(it)) },
                onOpenNewFileDialog = { backStack.add(Route.NewFileDialog(it)) },
                onOpenNewFolderDialog = { backStack.add(Route.NewFolderDialog(it)) },
                onOpenRenameNodeDialog = { index, current ->
                    backStack.add(Route.RenameNodeDialog(index, current))
                },
                onOpenDeleteNodeDialog = { index, name ->
                    backStack.add(Route.DeleteNodeDialog(index, name))
                },
                findRequest = findRequest,
                fileRequest = fileRequest,
            )
        }
        entry<Route.Settings> { SettingsPage(viewModel, backStack) }
        entry<Route.Search> { SearchPage(viewModel, backStack) }
        entry<Route.FolderBrowser> { route -> FolderBrowserPage(viewModel, backStack, route.path) }
        entry<Route.Git> { GitPage(viewModel, backStack) }
        entry<Route.Terminal> { TerminalPage(viewModel, backStack) }
        entry<Route.Preview> { PreviewPage(viewModel, backStack) }
        entry<Route.Snippets> { SnippetsPage(viewModel, backStack) }
        codeDialogEntries(
            backStack = backStack,
            viewModel = viewModel,
            onShowFind = { findRequest++ },
            onOpenSettings = { backStack.add(Route.Settings) },
            onOpenSearch = { backStack.add(Route.Search) },
            onOpenFolder = {
                backStack.add(Route.FolderBrowser(Environment.getExternalStorageDirectory().absolutePath))
            },
            onOpenFile = { fileRequest++ },
            onOpenGit = { backStack.add(Route.Git) },
            onOpenTerminal = { backStack.add(Route.Terminal) },
            onOpenPreview = { backStack.add(Route.Preview) },
        )
    }
}
