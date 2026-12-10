package com.vayunmathur.home.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.home.Route
import com.vayunmathur.home.network.DiscoveredHub
import com.vayunmathur.home.platform.HomeViewModel
import com.vayunmathur.home.protocol.HomeContract
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberNavBackStack

/** Phone client navigation host: hub picker, BLE hub setup, hub, device, and commissioning routes. */
@Composable
fun PhoneNavigation(viewModel: HomeViewModel) {
    val state by viewModel.state.collectAsState()
    val backStack = rememberNavBackStack<Route>(Route.Hubs)
    val currentRoute = backStack.backStack.lastOrNull()
    LaunchedEffect(currentRoute) {
        if (currentRoute is Route.Hubs) {
            viewModel.disconnectIfActive()
        }
    }
    MainNavigation(backStack) {
        entry<Route.Hubs> {
            HubPickerScreen(
                hubs = state.hubs,
                lastHub = state.lastHub,
                phase = state.phase,
                status = state.status,
                localNetworkBlocked = state.localNetworkBlocked,
                onPick = { hub ->
                    if (viewModel.connect(hub)) {
                        backStack.add(Route.Hub(hub.hubId))
                    }
                },
                onRetry = viewModel::rediscover,
                onSetupNewHub = {
                    viewModel.clearBleProvisionStatus()
                    backStack.add(Route.HubSetup)
                },
            )
        }
        entry<Route.HubSetup> {
            HubSetupScreen(
                candidates = state.bleHubs,
                scanning = state.bleScanning,
                provisionStatus = state.bleProvisionStatus,
                bluetoothReady = viewModel.bluetoothReady,
                checkBluetoothReady = { viewModel.bluetoothReady },
                onNavigateBack = {
                    viewModel.stopBleHubSetup()
                    backStack.pop()
                },
                onStartScan = viewModel::startBleHubScan,
                onStopScan = viewModel::stopBleHubSetup,
                onProvision = viewModel::provisionHubWifi,
                onOpenProvisionedHub = { hubId, ip, port, hubName ->
                    viewModel.stopBleHubSetup()
                    viewModel.rediscover()
                    val hub =
                        DiscoveredHub(
                            hubId = hubId,
                            name = hubName.ifBlank { "Matter Hub" },
                            host = ip,
                            port = port.takeIf { it in 1..65_535 } ?: HomeContract.DEFAULT_PORT,
                        )
                    if (viewModel.connect(hub)) {
                        backStack.pop()
                        backStack.add(Route.Hub(hub.hubId))
                    }
                },
            )
        }
        entry<Route.Hub> {
            HubScreen(
                snapshot = state.snapshot,
                status = state.status,
                busy = state.busy,
                onNavigateBack = {
                    viewModel.disconnect()
                    backStack.pop()
                },
                onOpenDevice = { nodeId -> backStack.add(Route.Device(nodeId)) },
                onAddDevice = { backStack.add(Route.Commission(nodeId = null)) },
                onDisconnect = {
                    viewModel.disconnect()
                    backStack.pop()
                },
            )
        }
        entry<Route.Device> { route ->
            DisposableEffect(route.nodeId) {
                onDispose { viewModel.clearSharingCode() }
            }
            DeviceScreen(
                snapshot = state.snapshot,
                nodeId = route.nodeId,
                status = state.status,
                sharingCode = state.sharingCode?.takeIf { it.nodeId == route.nodeId },
                onNavigateBack = {
                    viewModel.clearSharingCode()
                    backStack.pop()
                },
                onCommand = viewModel::sendCommand,
                onOpenCommission = { nodeId -> backStack.add(Route.Commission(nodeId)) },
                onRename = viewModel::renameDevice,
                onOpenSharingWindow = viewModel::openCommissioningWindow,
                onRemove = { nodeId ->
                    viewModel.clearSharingCode()
                    viewModel.removeDevice(nodeId)
                    backStack.pop()
                },
            )
        }
        entry<Route.Commission> { route ->
            CommissionScreen(
                snapshot = state.snapshot,
                nodeId = route.nodeId,
                status = state.status,
                busy = state.busy,
                onNavigateBack = { backStack.pop() },
                onCommissionNode = viewModel::commissionDevice,
                onCommissionPayload = { payload, ssid, psk, name ->
                    viewModel.commissionByPayload(payload, ssid, psk, name)
                },
            )
        }
    }
}
