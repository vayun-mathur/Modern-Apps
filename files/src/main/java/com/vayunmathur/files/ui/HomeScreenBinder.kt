package com.vayunmathur.files.ui

import android.content.ActivityNotFoundException
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import com.vayunmathur.files.R
import com.vayunmathur.files.platform.FilesActions
import com.vayunmathur.files.platform.FilesViewModel
import com.vayunmathur.files.platform.HomeUiState
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.SnackbarHostState
import kotlinx.coroutines.CancellationException

private const val TAG_HOME_BINDER = "HomeScreenBinder"

@Composable
fun HomeScreenBinder(
    viewModel: FilesViewModel,
    actions: FilesActions,
    onOpenDrawer: () -> Unit = {},
    isCurrent: Boolean = true,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbarHostState = remember { SnackbarHostState() }

    val storage by viewModel.storage.collectAsState()
    val recents by viewModel.recents.collectAsState()
    val hasLoadedRecents by viewModel.hasLoadedRecents.collectAsState()
    val bookmarks by viewModel.bookmarks.collectAsState()

    LaunchedEffect(isCurrent, snackbarHostState) {
        if (!isCurrent) return@LaunchedEffect
        viewModel.snackbarMessages.collect { snackbarHostState.showSnackbar(it) }
    }
    LaunchedEffect(isCurrent) {
        if (!isCurrent) return@LaunchedEffect
        viewModel.intents.collect { intent ->
            val failureMessage = resources.getString(R.string.no_app_found_to_open_file)
            try {
                ExternalIntents.launch(context, intent, failureMessage)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SecurityException) {
                Log.status(TAG_HOME_BINDER, "Failed to launch external intent", e)
                viewModel.showMessage(failureMessage)
            }
        }
    }

    val installPermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            viewModel.onInstallPermissionResult()
        }
    LaunchedEffect(isCurrent) {
        if (!isCurrent) return@LaunchedEffect
        viewModel.installPermissionRequests.collect {
            try {
                installPermissionLauncher.launch(unknownAppSourcesSettings(context))
            } catch (e: ActivityNotFoundException) {
                Log.status(TAG_HOME_BINDER, "Unknown app sources settings unavailable", e)
                viewModel.showMessage(resources.getString(R.string.install_permission_denied))
            }
        }
    }

    HomeScreen(
        home =
            HomeUiState(
                rootDisplayName = Build.MODEL,
                storage = storage,
                recents = recents,
                bookmarks = bookmarks,
                hasLoadedRecents = hasLoadedRecents,
            ),
        actions = actions,
        snackbarHostState = snackbarHostState,
        onOpenDrawer = onOpenDrawer,
    )
}
