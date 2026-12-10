package com.vayunmathur.euicc

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.vayunmathur.euicc.platform.EuiccViewModel
import com.vayunmathur.euicc.ui.ActivationCodeScreen
import com.vayunmathur.euicc.ui.AddSimScreen
import com.vayunmathur.euicc.ui.DeviceInfoScreen
import com.vayunmathur.euicc.ui.DownloadScreen
import com.vayunmathur.euicc.ui.EuiccHomeScreen
import com.vayunmathur.euicc.ui.EuiccLoadingScreen
import com.vayunmathur.euicc.ui.ProfileDetailScreen
import com.vayunmathur.euicc.ui.QrScannerScreen
import com.vayunmathur.euicc.ui.dialogs.DisableProfileDialogContent
import com.vayunmathur.euicc.ui.dialogs.EidDialog
import com.vayunmathur.euicc.ui.dialogs.EnableProfileDialogContent
import com.vayunmathur.euicc.ui.dialogs.EraseProfileDialogContent
import com.vayunmathur.euicc.ui.dialogs.RenameDialog
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.MorphPage
import com.vayunmathur.library.util.rememberLoadingNavBackStack

@Composable
fun Navigation(viewModel: EuiccViewModel, start: Route? = null) {
    val hasLoaded by viewModel.hasLoaded.collectAsState()
    // A cross-app handoff (e.g. camera's "Add eSIM" or LPA universal link) lands mid-flow:
    // keep it above the loading/home root so back from the entry point reaches the profile list
    // instead of an empty stack once the initial eUICC read resolves in place.
    val extra = remember(start) {
        if (start == null || start == Route.Home || start == Route.Loading) emptyList()
        else listOf(start)
    }
    val backStack = rememberLoadingNavBackStack<Route>(
        loading = Route.Loading,
        ready = hasLoaded,
        target = { Route.Home },
        extra = extra,
    )

    /**
     * Leaving the activation flow: drop every step of it at once rather than popping back
     * through the scanner and the code entry, and reset the download so re-entering starts
     * clean instead of re-showing the last result.
     */
    fun finishActivation() {
        viewModel.clearDownload()
        backStack.reset(if (viewModel.hasLoaded.value) Route.Home else Route.Loading)
    }

    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) {
            EuiccLoadingScreen()
        }
        entry<Route.Home>(metadata = ListPage()) {
            EuiccHomeScreen(
                state = viewModel.state,
                backStack = backStack,
                onReload = viewModel::reload,
                onAddSim = { backStack.add(Route.AddSim) },
            )
        }
        // Morph: the tapped row's profile name travels up into the app bar here.
        entry<Route.ProfileDetail>(metadata = ListDetailPage() + MorphPage()) { route ->
            ProfileDetailScreen(
                iccid = route.iccid,
                state = viewModel.state,
                backStack = backStack,
            )
        }
        entry<Route.DeviceInfo>(metadata = ListDetailPage()) {
            DeviceInfoScreen(
                state = viewModel.state,
                backStack = backStack,
                onRemoveNotification = viewModel::removeNotification,
            )
        }
        entry<Route.AddSim> { AddSimScreen(backStack = backStack) }
        // Dialog destinations: every dialog is a route with DialogPage()
        // metadata, its arguments in the route, and stateless content
        // under ui/dialogs/ that the entry renders unconditionally.
        entry<Route.EidDialog>(metadata = DialogPage()) { route ->
            EidDialog(eid = route.eid, onDismiss = { backStack.pop() })
        }
        entry<Route.EnableProfileDialog>(metadata = DialogPage()) { route ->
            val profile = viewModel.state.profiles.firstOrNull { it.iccid == route.iccid }
            if (profile == null) {
                LaunchedEffect(route.iccid) { backStack.pop() }
            } else {
                EnableProfileDialogContent(
                    profileLabel = profile.displayName,
                    currentLabel = viewModel.state.profiles.firstOrNull { it.isEnabled }?.displayName,
                    onConfirm = { viewModel.enable(profile.iccid) },
                    onDismiss = { backStack.pop() },
                )
            }
        }
        entry<Route.DisableProfileDialog>(metadata = DialogPage()) { route ->
            val profile = viewModel.state.profiles.firstOrNull { it.iccid == route.iccid }
            if (profile == null) {
                LaunchedEffect(route.iccid) { backStack.pop() }
            } else {
                DisableProfileDialogContent(
                    profileLabel = profile.displayName,
                    onConfirm = { viewModel.disable(profile.iccid) },
                    onDismiss = { backStack.pop() },
                )
            }
        }
        entry<Route.EraseProfileDialog>(metadata = DialogPage()) { route ->
            val profile = viewModel.state.profiles.firstOrNull { it.iccid == route.iccid }
            if (profile == null) {
                LaunchedEffect(route.iccid) { backStack.pop() }
            } else {
                EraseProfileDialogContent(
                    profileLabel = profile.displayName,
                    onConfirm = { viewModel.delete(profile.iccid) },
                    onDismiss = { backStack.pop() },
                )
            }
        }
        entry<Route.RenameProfileDialog>(metadata = DialogPage()) { route ->
            val profile = viewModel.state.profiles.firstOrNull { it.iccid == route.iccid }
            if (profile == null) {
                LaunchedEffect(route.iccid) { backStack.pop() }
            } else {
                RenameDialog(
                    profile = profile,
                    onConfirm = { name ->
                        viewModel.rename(profile.iccid, name)
                        backStack.pop()
                    },
                    onDismiss = { backStack.pop() },
                )
            }
        }
        entry<Route.ScanQr> {
            QrScannerScreen(
                backStack = backStack,
                onResult = { backStack.add(Route.Download(it)) },
            )
        }
        entry<Route.ActivationCode> { ActivationCodeScreen(backStack = backStack) }
        entry<Route.Download> { route ->
            DownloadScreen(
                activationCode = route.activationCode,
                imei = route.imei,
                confirmationCode = route.confirmationCode,
                state = viewModel.download,
                onStart = viewModel::startDownload,
                onEnter = viewModel::enterDownload,
                onConfirm = viewModel::confirmDownload,
                onSubmitCode = viewModel::submitConfirmationCode,
                onCancelSession = {
                    viewModel.cancelDownload()
                    finishActivation()
                },
                onDone = ::finishActivation,
            )
        }
    }
}
