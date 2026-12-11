package com.vayunmathur.files.ui

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.files.R
import com.vayunmathur.files.Route
import com.vayunmathur.files.platform.FileBrowserItem
import com.vayunmathur.files.platform.FilesActions
import com.vayunmathur.files.platform.FilesViewModel
import com.vayunmathur.files.ui.dialogs.ArchiveDialog
import com.vayunmathur.files.ui.dialogs.EmptyTrashDialog
import com.vayunmathur.files.ui.dialogs.EnableNotificationsDialog
import com.vayunmathur.files.ui.dialogs.NameDialog
import com.vayunmathur.files.ui.dialogs.OptimizeSpaceDialog
import com.vayunmathur.files.ui.dialogs.PermanentDeleteDialog
import com.vayunmathur.files.ui.dialogs.PropertiesDialog
import com.vayunmathur.files.ui.dialogs.RenameDialog
import com.vayunmathur.library.ui.rememberPermissionRequest
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.ui.R as UiR

/**
 * Dialog destinations for files: every dialog is a [Route] with `DialogPage()` metadata, the
 * identity it acts on in the route arguments, and a stateless content composable under
 * `ui/dialogs/` that the entry renders unconditionally. Confirming acts through the shared
 * [FilesActions] (the view model is the module's result mechanism: its flows reload the
 * listing underneath) and pops; dismissing only pops, except where noted.
 */
fun EntryProviderScope<Route>.filesDialogEntries(
    backStack: NavBackStack<Route>,
    viewModel: FilesViewModel,
    actions: FilesActions,
) {
    entry<Route.ArchiveDialog>(metadata = DialogPage()) { route ->
        ArchiveDialog(
            initialName = route.initialName,
            onConfirm = { name ->
                actions.archive(name)
                backStack.pop()
            },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.RenameDialog>(metadata = DialogPage()) { route ->
        val item = resolveDialogItem(viewModel, route.itemKey)
        RenameDialog(
            itemName = route.itemName,
            onConfirm = { newName ->
                (item ?: viewModel.findItem(route.itemKey))?.let { actions.rename(it, newName) }
                backStack.pop()
            },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.NewFolderDialog>(metadata = DialogPage()) {
        NameDialog(
            title = stringResource(R.string.new_folder),
            label = stringResource(R.string.folder_name_label),
            initial = "",
            confirmLabel = stringResource(UiR.string.create),
            onConfirm = { name ->
                actions.createFolder(name)
                backStack.pop()
            },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.NewFileDialog>(metadata = DialogPage()) {
        NameDialog(
            title = stringResource(R.string.new_file),
            label = stringResource(R.string.file_name_label),
            initial = "untitled.txt",
            confirmLabel = stringResource(UiR.string.create),
            onConfirm = { name ->
                actions.createFile(name)
                backStack.pop()
            },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.PropertiesDialog>(metadata = DialogPage()) { route ->
        val item = resolveDialogItem(viewModel, route.itemKey)
        val entries by viewModel.entries.collectAsStateWithLifecycle()
        val trashed by viewModel.trashedItems.collectAsStateWithLifecycle()
        if (item != null) {
            PropertiesDialog(item = item, onDismiss = { backStack.pop() })
        } else if (entries.first.isNotEmpty() || entries.second.isNotEmpty() || trashed.isNotEmpty()) {
            LaunchedEffect(route.itemKey) { backStack.pop() }
        }
    }
    entry<Route.EmptyTrashDialog>(metadata = DialogPage()) {
        EmptyTrashDialog(
            onConfirm = {
                actions.emptyTrash()
                backStack.pop()
            },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.PermanentDeleteDialog>(metadata = DialogPage()) { route ->
        PermanentDeleteDialog(
            count = route.count,
            onConfirm = {
                actions.confirmPermanentDelete()
                backStack.pop()
            },
            onDismiss = {
                actions.dismissPermanentDelete()
                backStack.pop()
            },
        )
    }
    entry<Route.OptimizeSpaceDialog>(metadata = DialogPage()) { route ->
        OptimizeSpaceDialog(
            count = route.count,
            kind = route.kind,
            totalBytes = route.totalBytes,
            onConfirm = {
                actions.confirmOptimizeSpace()
                backStack.pop()
            },
            onDismiss = {
                actions.dismissOptimizeSpace()
                backStack.pop()
            },
        )
    }
    entry<Route.EnableNotificationsDialog>(metadata = DialogPage()) {
        EnableNotificationsDialogHost(backStack, viewModel)
    }
}

@Composable
private fun resolveDialogItem(
    viewModel: FilesViewModel,
    itemKey: String,
): FileBrowserItem? {
    val selected by viewModel.selectedPaths.collectAsStateWithLifecycle()
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    val trashed by viewModel.trashedItems.collectAsStateWithLifecycle()
    return selected.firstOrNull { it.key == itemKey }
        ?: entries.first.firstOrNull { it.key == itemKey }
        ?: entries.second.firstOrNull { it.key == itemKey }
        ?: trashed.firstOrNull { it.key == itemKey }
}

@Composable
private fun EnableNotificationsDialogHost(
    backStack: NavBackStack<Route>,
    viewModel: FilesViewModel,
) {
    val notificationsRequest =
        rememberPermissionRequest("android.permission.POST_NOTIFICATIONS") {
            viewModel.setNotificationsPrompted()
            backStack.pop()
        }
    EnableNotificationsDialog(
        onConfirm = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationsRequest()
            } else {
                viewModel.setNotificationsPrompted()
                backStack.pop()
            }
        },
        onDismiss = {
            viewModel.setNotificationsPrompted()
            backStack.pop()
        },
    )
}

/** The item a dialog route acts on, resolved from the live selection/listing by its stable key. */
private fun FilesViewModel.findItem(itemKey: String): FileBrowserItem? =
    selectedPaths.value.firstOrNull { it.key == itemKey }
        ?: entries.value.let { it.first + it.second }.firstOrNull { it.key == itemKey }
        ?: trashedItems.value.firstOrNull { it.key == itemKey }
