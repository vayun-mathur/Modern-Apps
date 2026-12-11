package com.vayunmathur.code.ui

import com.vayunmathur.code.Route
import com.vayunmathur.code.platform.EditorViewModel
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.NavBackStack

/** Screen route entries for the Code editor workspace, separated from `Navigation.kt`. */
fun EntryProviderScope<Route>.codeScreenEntries(
    backStack: NavBackStack<Route>,
    viewModel: EditorViewModel,
    findRequest: Int,
    fileRequest: Int,
    onOpenFolder: () -> Unit,
) {
    entry<Route.Loading>(metadata = LoadingPage()) {
        CodeLoadingScreen(onOpenSettings = { backStack.add(Route.Settings) })
    }
    entry<Route.Editor> {
        EditorPage(
            viewModel = viewModel,
            onOpenSettings = { backStack.add(Route.Settings) },
            onOpenSearch = { backStack.add(Route.Search) },
            onOpenFolder = onOpenFolder,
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
}
