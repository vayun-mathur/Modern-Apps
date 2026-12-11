package com.vayunmathur.euicc.ui

import androidx.compose.runtime.LaunchedEffect
import com.vayunmathur.euicc.Route
import com.vayunmathur.euicc.platform.EuiccViewModel
import com.vayunmathur.euicc.ui.dialogs.DisableProfileDialogContent
import com.vayunmathur.euicc.ui.dialogs.EidDialog
import com.vayunmathur.euicc.ui.dialogs.EnableProfileDialogContent
import com.vayunmathur.euicc.ui.dialogs.EraseProfileDialogContent
import com.vayunmathur.euicc.ui.dialogs.RenameDialog
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.NavBackStack

internal fun EntryProviderScope<Route>.profileDialogEntries(
    viewModel: EuiccViewModel,
    backStack: NavBackStack<Route>,
) {
    // Dialog destinations: every dialog is a route with DialogPage() metadata,
    // its arguments in the route, and stateless content under ui/dialogs/.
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
                currentLabel =
                    viewModel.state.profiles
                        .firstOrNull { it.isEnabled }
                        ?.displayName,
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
}

internal fun EntryProviderScope<Route>.activationFlowEntries(
    viewModel: EuiccViewModel,
    backStack: NavBackStack<Route>,
    onFinishActivation: () -> Unit,
) {
    entry<Route.AddSim> { AddSimScreen(backStack = backStack) }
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
                onFinishActivation()
            },
            onDone = onFinishActivation,
        )
    }
}
