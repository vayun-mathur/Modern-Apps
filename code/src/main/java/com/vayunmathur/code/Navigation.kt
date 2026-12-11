package com.vayunmathur.code

import android.os.Environment
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.vayunmathur.code.platform.EditorViewModel
import com.vayunmathur.code.ui.codeDialogEntries
import com.vayunmathur.code.ui.codeScreenEntries
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.OpenSettingsIfRequested
import com.vayunmathur.library.util.rememberLoadingNavBackStack

@Composable
fun Navigation(viewModel: EditorViewModel) {
    val hasLoaded by viewModel.hasLoaded.collectAsState()
    val backStack =
        rememberLoadingNavBackStack<Route>(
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
    val openFolderRoot = {
        backStack.add(Route.FolderBrowser(Environment.getExternalStorageDirectory().absolutePath))
    }
    MainNavigation(backStack) {
        codeScreenEntries(
            backStack = backStack,
            viewModel = viewModel,
            findRequest = findRequest,
            fileRequest = fileRequest,
            onOpenFolder = openFolderRoot,
        )
        codeDialogEntries(
            backStack = backStack,
            viewModel = viewModel,
            onShowFind = { findRequest++ },
            onOpenSettings = { backStack.add(Route.Settings) },
            onOpenSearch = { backStack.add(Route.Search) },
            onOpenFolder = openFolderRoot,
            onOpenFile = { fileRequest++ },
            onOpenGit = { backStack.add(Route.Git) },
            onOpenTerminal = { backStack.add(Route.Terminal) },
            onOpenPreview = { backStack.add(Route.Preview) },
        )
    }
}
