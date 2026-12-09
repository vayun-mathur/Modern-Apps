package com.vayunmathur.backup

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.vayunmathur.backup.platform.BackupViewModel
import com.vayunmathur.backup.ui.DashboardScreen
import com.vayunmathur.backup.ui.OnboardingScreen
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberNavBackStack

@Composable
fun Navigation(viewModel: BackupViewModel) {
    val state = viewModel.state
    val start = if (state.onboarded) Route.Dashboard else Route.Onboarding
    val backStack = rememberNavBackStack<Route>(start)

    // Onboarding ends because the ViewModel now has a key and a destination, not because anything
    // navigated - so the stack follows the flag rather than the other way round. reset() rather than
    // add(): there is no going back to onboarding once a recovery code and a backend exist, and
    // leaving it on the stack would let Back return to it.
    LaunchedEffect(state.onboarded) {
        if (backStack.last() != start) backStack.reset(start)
    }

    // Both screens can choose a backup destination, so the picker is owned here rather than by
    // either one of them.
    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) viewModel.onFolderPicked(uri)
    }
    val mediaPermissions = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants -> viewModel.onMediaPermissionsResult(grants) }
    val mediaPermissionList = BackupViewModel.mediaPermissionsForSdk()

    MainNavigation(backStack) {
        entry<Route.Onboarding> {
            OnboardingScreen(
                state = state,
                onPickFolder = { folderPicker.launch(null) },
                onSetWebDav = viewModel::setWebDavBackend,
                onGenerate = viewModel::generateRecoveryCode,
                onConfirmNew = viewModel::confirmNewCode,
                onRestoreWithCode = viewModel::restoreWithCode,
                onDismissMessages = viewModel::dismissMessages,
            )
        }
        entry<Route.Dashboard> {
            DashboardScreen(
                state = state,
                onPickFolder = { folderPicker.launch(null) },
                onSetWebDav = viewModel::setWebDavBackend,
                onAppBackupToggle = viewModel::setAppBackupEnabled,
                onFileBackupToggle = viewModel::setFileBackupEnabled,
                onBackupNow = { mediaPermissions.launch(mediaPermissionList) },
                onRestoreNow = viewModel::restoreFilesNow,
            )
        }
    }
}
