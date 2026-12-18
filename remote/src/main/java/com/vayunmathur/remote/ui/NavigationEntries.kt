package com.vayunmathur.remote.ui

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.DetailPage
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.remote.Route
import com.vayunmathur.remote.domain.LocalNetworkAccess
import com.vayunmathur.remote.platform.DeviceListUiState
import com.vayunmathur.remote.platform.RemoteScreenUiState
import com.vayunmathur.remote.platform.RemoteViewModel
import com.vayunmathur.remote.ui.dialogs.AppsDialog
import com.vayunmathur.remote.ui.dialogs.ForgetDeviceDialog
import com.vayunmathur.remote.ui.dialogs.KeyboardDialog
import com.vayunmathur.remote.ui.dialogs.ManualAddDialog
import com.vayunmathur.remote.ui.dialogs.PairTvDialog

@Composable
private fun rememberLocalNetworkGate(onGranted: () -> Unit): Pair<Boolean, () -> Unit> {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(
            LocalNetworkAccess.canUseLocalNetwork(
                Build.VERSION.SDK_INT,
                ContextCompat.checkSelfPermission(context, LocalNetworkAccess.PERMISSION) ==
                    PackageManager.PERMISSION_GRANTED,
            ),
        )
    }
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            granted = ok
            if (ok) onGranted()
        }
    val request = {
        if (LocalNetworkAccess.requiresRuntimeGrant(Build.VERSION.SDK_INT)) {
            launcher.launch(LocalNetworkAccess.PERMISSION)
        } else {
            onGranted()
        }
    }
    return granted to request
}

internal fun EntryProviderScope<Route>.registerPrimaryEntries(
    viewModel: RemoteViewModel,
    backStack: NavBackStack<Route>,
) {
    entry<Route.Loading>(metadata = LoadingPage()) { RemoteLoadingScreen() }
    registerDeviceListEntry(viewModel, backStack)
    registerRemoteEntry(viewModel, backStack)
}

private fun EntryProviderScope<Route>.registerDeviceListEntry(
    viewModel: RemoteViewModel,
    backStack: NavBackStack<Route>,
) {
    entry<Route.DeviceList> {
        val savedTvs by viewModel.savedTvs.collectAsStateWithLifecycle()
        val nearby by viewModel.nearbyUnpairedTvs.collectAsStateWithLifecycle()
        val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
        val blocked by viewModel.localNetworkBlocked.collectAsStateWithLifecycle()
        val (localNetGranted, requestLocalNetwork) = rememberLocalNetworkGate(viewModel::refreshDiscovery)

        DeviceListScreen(
            state =
                DeviceListUiState(
                    savedTvs = savedTvs,
                    nearbyUnpairedTvs = nearby,
                    isScanning = isRefreshing,
                    localNetworkBlocked = blocked || !localNetGranted,
                ),
            onRefresh = viewModel::refreshDiscovery,
            onRequestLocalNetwork = requestLocalNetwork,
            onOpenSavedTv = { tv ->
                viewModel.connectTo(tv.id)
                backStack.pushOrReplace(Route.Remote(tv.id))
            },
            onPairDiscovered = { tv ->
                viewModel.startPairing(tv.host, tv.port, tv.displayName)
                backStack.add(Route.PairDialog(tv.host, tv.port, tv.displayName))
            },
            onAddManual = { backStack.add(Route.ManualAddDialog) },
        )
    }
}

private fun EntryProviderScope<Route>.registerRemoteEntry(
    viewModel: RemoteViewModel,
    backStack: NavBackStack<Route>,
) {
    entry<Route.Remote>(metadata = DetailPage()) { route ->
        val savedTvs by viewModel.savedTvs.collectAsStateWithLifecycle()
        val session by viewModel.sessionState.collectAsStateWithLifecycle()
        val inputMode by viewModel.inputMode.collectAsStateWithLifecycle()
        val hwVolume by viewModel.hardwareVolumeKeys.collectAsStateWithLifecycle()
        val tv = savedTvs.firstOrNull { it.id == route.deviceId }

        LaunchedEffect(route.deviceId, tv?.id) {
            if (tv != null) viewModel.connectTo(tv.id)
        }
        val activeSession =
            if (session.deviceId == route.deviceId) {
                session
            } else {
                session.copy(deviceId = null)
            }
        RemoteScreen(
            state =
                RemoteScreenUiState(
                    tv = tv,
                    session = activeSession,
                    inputMode = inputMode,
                    hardwareVolumeKeys = hwVolume,
                ),
            onNavigateBack = {
                viewModel.disconnect()
                backStack.pop()
            },
            onReconnect = { viewModel.reconnectCurrent(route.deviceId) },
            onRepair = {
                if (tv != null) {
                    viewModel.startPairing(tv.host, tv.port, tv.name)
                    backStack.add(Route.PairDialog(tv.host, tv.port, tv.name))
                }
            },
            onSendKey = viewModel::sendKey,
            onSelectInputMode = viewModel::setInputMode,
            onToggleHardwareVolume = viewModel::toggleHardwareVolumeKeys,
            onOpenKeyboard = { backStack.add(Route.KeyboardDialog(route.deviceId)) },
            onOpenApps = { backStack.add(Route.AppsDialog(route.deviceId)) },
            onOpenForget = { backStack.add(Route.ForgetDeviceDialog(route.deviceId)) },
        )
    }
}

internal fun EntryProviderScope<Route>.registerDialogEntries(
    viewModel: RemoteViewModel,
    backStack: NavBackStack<Route>,
) {
    registerPairingDialogs(viewModel, backStack)
    registerRemoteToolDialogs(viewModel, backStack)
}

private fun EntryProviderScope<Route>.registerPairingDialogs(
    viewModel: RemoteViewModel,
    backStack: NavBackStack<Route>,
) {
    entry<Route.PairDialog>(metadata = DialogPage()) { route ->
        val pairing by viewModel.pairingState.collectAsStateWithLifecycle()
        val dialogState =
            pairing.copy(
                host = route.host,
                remotePort = route.port,
                name = pairing.name.ifBlank { route.name },
            )
        PairTvDialog(
            state = dialogState,
            onSubmitCode = { code ->
                viewModel.submitPairingCode(code) { paired ->
                    backStack.pop()
                    backStack.pushOrReplace(Route.Remote(paired.id))
                }
            },
            onRetry = { viewModel.startPairing(route.host, route.port, route.name) },
            onDismiss = {
                viewModel.cancelPairing()
                backStack.pop()
            },
        )
    }
    entry<Route.ManualAddDialog>(metadata = DialogPage()) {
        ManualAddDialog(
            onContinue = { name, host, port ->
                backStack.pop()
                viewModel.startPairing(host, port, name)
                backStack.add(Route.PairDialog(host, port, name))
            },
            onDismiss = { backStack.pop() },
        )
    }
}

private fun EntryProviderScope<Route>.registerRemoteToolDialogs(
    viewModel: RemoteViewModel,
    backStack: NavBackStack<Route>,
) {
    entry<Route.KeyboardDialog>(metadata = DialogPage()) {
        val session by viewModel.sessionState.collectAsStateWithLifecycle()
        KeyboardDialog(
            imeState = session.ime,
            onSendText = { text -> viewModel.sendText(text) },
            onSendKey = viewModel::sendKey,
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.AppsDialog>(metadata = DialogPage()) {
        AppsDialog(
            onLaunchApp = { name, link ->
                viewModel.launchApp(name, link) { backStack.pop() }
            },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.ForgetDeviceDialog>(metadata = DialogPage()) { route ->
        val savedTvs by viewModel.savedTvs.collectAsStateWithLifecycle()
        val name = savedTvs.firstOrNull { it.id == route.deviceId }?.name.orEmpty()
        ForgetDeviceDialog(
            tvName = name,
            onConfirm = {
                viewModel.forgetTv(route.deviceId) {
                    backStack.pop()
                    if (backStack.backStack.lastOrNull() is Route.Remote) {
                        backStack.pop()
                    }
                }
            },
            onDismiss = { backStack.pop() },
        )
    }
}
