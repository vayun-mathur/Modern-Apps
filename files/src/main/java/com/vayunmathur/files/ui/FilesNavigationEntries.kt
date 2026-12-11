package com.vayunmathur.files.ui

import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.vayunmathur.files.Route
import com.vayunmathur.files.platform.FilesActions
import com.vayunmathur.files.platform.FilesViewModel
import com.vayunmathur.files.platform.optimizeKindForSelection
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.NavBackStack
import java.io.File

/**
 * Navigation side-effects for [com.vayunmathur.files.Navigation]: pushes archive, permanent-delete,
 * and notification-rationale destinations in response to view-model events.
 */
@Composable
internal fun FilesNavigationEffects(
    viewModel: FilesViewModel,
    backStack: NavBackStack<Route>,
) {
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

    // The "Optimize space" confirmation is likewise staged by the view model and
    // pushed here, so the selection menu needs no navigation callback of its own.
    val pendingOptimize by viewModel.pendingOptimize.collectAsState()
    LaunchedEffect(pendingOptimize) {
        val pending = pendingOptimize
        if (pending != null &&
            pending.isNotEmpty() &&
            backStack.backStack.lastOrNull() !is Route.OptimizeSpaceDialog
        ) {
            val kind = optimizeKindForSelection(pending)
            if (kind != null) {
                backStack.add(
                    Route.OptimizeSpaceDialog(
                        count = pending.size,
                        kind = kind.name,
                        totalBytes = pending.sumOf { it.size ?: it.realFile?.length() ?: 0L },
                    ),
                )
            }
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
}

/** Non-dialog content destinations registered inside `Navigation`'s `MainNavigation` host. */
internal fun EntryProviderScope<Route>.filesContentEntries(
    backStack: NavBackStack<Route>,
    viewModel: FilesViewModel,
    actions: FilesActions,
    activeContent: Route?,
    openDrawer: () -> Unit,
) {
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
        DirectoryEntry(viewModel, actions, backStack, isCurrent, openDrawer)
    }
    // A category listing spans every folder, so it has nowhere to go "up" to: it always
    // sits directly on Home rather than on the folder it was opened from.
    entry<Route.Category> { route ->
        val isCurrent = activeContent == route
        LaunchedEffect(route, isCurrent) {
            if (isCurrent) viewModel.openCategory(route.category)
        }
        DirectoryEntry(viewModel, actions, backStack, isCurrent, openDrawer)
    }
    entry<Route.Zip> { route ->
        val isCurrent = activeContent == route
        LaunchedEffect(route, isCurrent) {
            if (isCurrent) viewModel.showZip(File(route.zipPath), route.internalPath)
        }
        DirectoryEntry(viewModel, actions, backStack, isCurrent, openDrawer)
    }
    // The system trash is a flat listing like a category: nowhere to go "up" to, so it
    // always sits directly on Home rather than on the folder it was opened from.
    entry<Route.Trash> {
        val isCurrent = activeContent == Route.Trash
        LaunchedEffect(isCurrent) { if (isCurrent) viewModel.showTrash() }
        TrashPage(
            viewModel = viewModel,
            actions = actions,
            isCurrent = isCurrent,
            onOpenDrawer = openDrawer,
            onEmptyTrashRequest = { backStack.add(Route.EmptyTrashDialog) },
        )
    }
}

@Composable
private fun DirectoryEntry(
    viewModel: FilesViewModel,
    actions: FilesActions,
    backStack: NavBackStack<Route>,
    isCurrent: Boolean,
    openDrawer: () -> Unit,
) {
    DirectoryPage(
        viewModel = viewModel,
        actions = actions,
        isCurrent = isCurrent,
        onOpenDrawer = openDrawer,
        onRenameRequest = { backStack.add(Route.RenameDialog(it.key, it.name)) },
        onShowPropertiesRequest = { backStack.add(Route.PropertiesDialog(it.key, it.name)) },
        onArchiveRequest = { backStack.add(Route.ArchiveDialog(it)) },
        onShowNewFolderRequest = { backStack.add(Route.NewFolderDialog) },
        onShowNewFileRequest = { backStack.add(Route.NewFileDialog) },
    )
}
