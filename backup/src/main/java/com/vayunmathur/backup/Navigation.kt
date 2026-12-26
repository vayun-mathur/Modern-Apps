package com.vayunmathur.backup

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.vayunmathur.backup.platform.BackupViewModel
import com.vayunmathur.backup.ui.BackupLoadingScreen
import com.vayunmathur.backup.ui.DashboardScreen
import com.vayunmathur.backup.ui.OnboardingScreen
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack

@Composable
fun Navigation(viewModel: BackupViewModel) {
    val state = viewModel.state
    val target = if (state.onboarded) Route.Dashboard else Route.Onboarding
    val backStack = rememberLoadingNavBackStack<Route>(
        loading = Route.Loading,
        ready = state.hasLoaded,
        target = { target },
    )

    // Onboarding ends because the ViewModel now has a key and a destination, not because anything
    // navigated - so the stack follows the flag rather than the other way round. reset() rather than
    // add(): there is no going back to onboarding once a recovery code and a backend exist, and
    // leaving it on the stack would let Back return to it.
    LaunchedEffect(state.hasLoaded, state.onboarded) {
        if (state.hasLoaded && backStack.last() != Route.Loading && backStack.last() != target) {
            backStack.reset(target)
        }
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
    val launchFolderPicker: () -> Unit = {
        BackupViewModel.launchGuarded(viewModel::onFolderPickerUnavailable) { folderPicker.launch(null) }
    }
    val launchMediaPermissions: () -> Unit = {
        BackupViewModel.launchGuarded(viewModel::onMediaPermissionsUnavailable) {
            mediaPermissions.launch(mediaPermissionList)
        }
    }

    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) { BackupLoadingScreen() }
        entry<Route.Onboarding> {
            OnboardingScreen(
                state = viewModel.state,
                onPickFolder = launchFolderPicker,
                onSetWebDav = viewModel::setWebDavBackend,
                onGenerate = viewModel::generateRecoveryCode,
                onConfirmNew = viewModel::confirmNewCode,
                onRestoreWithCode = viewModel::restoreWithCode,
                onDismissMessages = viewModel::dismissMessages,
            )
        }
        entry<Route.Dashboard> {
            DashboardScreen(
                state = viewModel.state,
                onPickFolder = launchFolderPicker,
                onSetWebDav = viewModel::setWebDavBackend,
                onAppBackupToggle = viewModel::setAppBackupEnabled,
                onFileBackupToggle = viewModel::setFileBackupEnabled,
                onBackupNow = launchMediaPermissions,
                onRestoreNow = viewModel::restoreFilesNow,
            )
        }
    }
}
