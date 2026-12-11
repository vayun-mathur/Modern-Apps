package com.vayunmathur.files

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.vayunmathur.files.platform.FilesViewModel
import com.vayunmathur.files.ui.FilesNavigationEffects
import com.vayunmathur.files.ui.FilesShell
import com.vayunmathur.files.ui.filesContentEntries
import com.vayunmathur.files.ui.filesDialogEntries
import com.vayunmathur.files.ui.filesNavActions
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack

/**
 * One view model holds one location, so each destination claims it when it becomes the current one -
 * hence the `isCurrent` guard in `filesContentEntries`. It is needed on the way forward *and* on the
 * way back, because popping to a folder already on the stack has to reload it; and it stops the
 * outgoing entry reloading its own folder mid-transition, fighting the incoming one for the same state.
 */
@Composable
fun Navigation(viewModel: FilesViewModel) {
    val hasLoaded by viewModel.hasLoaded.collectAsState()
    val backStack =
        rememberLoadingNavBackStack<Route>(
            loading = Route.Loading,
            ready = hasLoaded,
            target = { Route.Home },
        )
    val actions = remember(viewModel, backStack) { filesNavActions(viewModel, backStack) }
    val activeContent = backStack.backStack.lastOrNull { !it.isDialog }

    FilesNavigationEffects(viewModel, backStack)

    FilesShell(viewModel, actions, activeRoute = activeContent) { openDrawer ->
        // The top non-dialog content destination owns the view model so opening
        // or dismissing a modal dialog never flips isCurrent and spurs a reload
        // that wipes the user's selection or resets folder sort defaults.
        MainNavigation(backStack) {
            filesContentEntries(backStack, viewModel, actions, activeContent, openDrawer)
            filesDialogEntries(backStack, viewModel, actions)
        }
    }
}
