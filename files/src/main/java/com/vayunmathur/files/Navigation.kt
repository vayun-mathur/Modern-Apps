package com.vayunmathur.files

import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.vayunmathur.files.platform.FilesViewModel
import com.vayunmathur.files.ui.DirectoryPage
import com.vayunmathur.files.ui.FilesLoadingScreen
import com.vayunmathur.files.ui.FilesShell
import com.vayunmathur.files.ui.HomeScreenBinder
import com.vayunmathur.files.ui.TrashPage
import com.vayunmathur.files.ui.filesDialogEntries
import com.vayunmathur.files.ui.filesNavActions
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import java.io.File

/**
 * One view model holds one location, so each destination claims it when it becomes the current one -
 * hence the `isCurrent` guard repeated below. It is needed on the way forward *and* on the way back,
 * because popping to a folder already on the stack has to reload it; and it stops the outgoing entry
 * reloading its own folder mid-transition, fighting the incoming one for the same state.
 */
@Composable
fun Navigation(viewModel: FilesViewModel) {
    val hasLoaded by viewModel.hasLoaded.collectAsState()
    val backStack = rememberLoadingNavBackStack<Route>(
        loading = Route.Loading,
        ready = hasLoaded,
        target = { Route.Home },
    )
    val actions = remember(viewModel, backStack) { filesNavActions(viewModel, backStack) }
    val context = LocalContext.current

    // An archive becomes a destination only once the view model has confirmed it opens, so a corrupt
    // zip reports an error where the user is instead of navigating into a listing that cannot load.
    LaunchedEffect(viewModel, backStack) {
        viewModel.zipOpened.collect { backStack.add(Route.Zip(it.absolutePath)) }
    }

    // The permanent-delete confirmation is a dialog destination pushed while the view model
    // reports items the system trash cannot take; the entry settles that pending state.
    val pendingPermanentDelete by viewModel.pendingPermanentDelete.collectAsState()
    LaunchedEffect(pendingPermanentDelete) {
        val pending = pendingPermanentDelete
        if (pending != null && backStack.backStack.lastOrNull() !is Route.PermanentDeleteDialog) {
            backStack.add(Route.PermanentDeleteDialog(pending.size))
        }
    }

    // The notification-permission rationale is likewise a dialog destination, pushed once when
    // files access is granted and the prompt has not been shown; either choice marks it shown.
    val isFilesGranted by viewModel.isFilesGranted.collectAsState()
    val hasPromptedNotifications by viewModel.hasPromptedNotifications.collectAsState()
    LaunchedEffect(isFilesGranted, hasPromptedNotifications) {
        val sdkOk = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        if (isFilesGranted && !hasPromptedNotifications && sdkOk) {
            val isGranted =
                ContextCompat.checkSelfPermission(context, "android.permission.POST_NOTIFICATIONS") ==
                    PackageManager.PERMISSION_GRANTED
            if (isGranted) {
                viewModel.setNotificationsPrompted()
            } else if (backStack.backStack.lastOrNull() !is Route.EnableNotificationsDialog) {
                backStack.add(Route.EnableNotificationsDialog)
            }
        }
    }

    FilesShell(viewModel, actions) { openDrawer ->
        // The top non-dialog content destination owns the view model so opening
        // or dismissing a modal dialog never flips isCurrent and spurs a reload
        // that wipes the user's selection or resets folder sort defaults.
        val activeContent = backStack.backStack.lastOrNull { !it.isDialog }
        MainNavigation(backStack) {
            entry<Route.Loading>(metadata = LoadingPage()) {
                FilesLoadingScreen(onOpenDrawer = openDrawer)
            }
            entry<Route.Home> {
                val isCurrent = activeContent == Route.Home
                LaunchedEffect(isCurrent) { if (isCurrent) viewModel.goHome() }
                HomeScreenBinder(viewModel, actions, openDrawer, isCurrent = isCurrent)
            }
            entry<Route.Directory> { route ->
                val isCurrent = activeContent == route
                LaunchedEffect(route, isCurrent) {
                    if (isCurrent) viewModel.navigateTo(File(route.path))
                }
                DirectoryPage(
                    viewModel = viewModel,
                    actions = actions,
                    isCurrent = isCurrent,
                    onOpenDrawer = openDrawer,
                    onRenameRequest = { backStack.add(Route.RenameDialog(it.key, it.name)) },
                    onShowPropertiesRequest = {
                        backStack.add(Route.PropertiesDialog(it.key, it.name))
                    },
                    onArchiveRequest = { backStack.add(Route.ArchiveDialog(it)) },
                    onShowNewFolderRequest = { backStack.add(Route.NewFolderDialog) },
                    onShowNewFileRequest = { backStack.add(Route.NewFileDialog) },
                )
            }
            // A category listing spans every folder, so it has nowhere to go "up" to: it always
            // sits directly on Home rather than on the folder it was opened from.
            entry<Route.Category> { route ->
                val isCurrent = activeContent == route
                LaunchedEffect(route, isCurrent) {
                    if (isCurrent) viewModel.openCategory(route.category)
                }
                DirectoryPage(
                    viewModel = viewModel,
                    actions = actions,
                    isCurrent = isCurrent,
                    onOpenDrawer = openDrawer,
                    onRenameRequest = { backStack.add(Route.RenameDialog(it.key, it.name)) },
                    onShowPropertiesRequest = {
                        backStack.add(Route.PropertiesDialog(it.key, it.name))
                    },
                    onArchiveRequest = { backStack.add(Route.ArchiveDialog(it)) },
                    onShowNewFolderRequest = { backStack.add(Route.NewFolderDialog) },
                    onShowNewFileRequest = { backStack.add(Route.NewFileDialog) },
                )
            }
            entry<Route.Zip> { route ->
                val isCurrent = activeContent == route
                LaunchedEffect(route, isCurrent) {
                    if (isCurrent) viewModel.showZip(File(route.zipPath), route.internalPath)
                }
                DirectoryPage(
                    viewModel = viewModel,
                    actions = actions,
                    isCurrent = isCurrent,
                    onOpenDrawer = openDrawer,
                    onRenameRequest = { backStack.add(Route.RenameDialog(it.key, it.name)) },
                    onShowPropertiesRequest = {
                        backStack.add(Route.PropertiesDialog(it.key, it.name))
                    },
                    onArchiveRequest = { backStack.add(Route.ArchiveDialog(it)) },
                    onShowNewFolderRequest = { backStack.add(Route.NewFolderDialog) },
                    onShowNewFileRequest = { backStack.add(Route.NewFileDialog) },
                )
            }
            // The system trash is a flat listing like a category: nowhere to go "up" to, so it
            // always sits directly on Home rather than on the folder it was opened from.
            entry<Route.Trash> {
                val isCurrent = activeContent == Route.Trash
                LaunchedEffect(isCurrent) {
                    if (isCurrent) viewModel.showTrash()
                }
                TrashPage(
                    viewModel = viewModel,
                    actions = actions,
                    isCurrent = isCurrent,
                    onOpenDrawer = openDrawer,
                    onEmptyTrashRequest = { backStack.add(Route.EmptyTrashDialog) },
                )
            }
            filesDialogEntries(backStack, viewModel, actions)
        }
    }
}
