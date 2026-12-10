package com.vayunmathur.home.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.home.Route
import com.vayunmathur.home.data.HomePrefs
import com.vayunmathur.home.domain.HomeNetwork
import com.vayunmathur.home.network.DiscoveredHub
import com.vayunmathur.home.platform.HomeViewModel
import com.vayunmathur.home.platform.WifiHomeDetector
import com.vayunmathur.home.protocol.HomeContract
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import kotlinx.coroutines.launch

/** Phone client navigation host: hub picker, BLE hub setup, hub, device, and commissioning routes. */
@Composable
fun PhoneNavigation(viewModel: HomeViewModel) {
    val state by viewModel.state.collectAsState()
    val hasLoaded by viewModel.hasLoaded.collectAsState()
    val backStack =
        rememberLoadingNavBackStack<Route>(
            loading = Route.Loading,
            ready = hasLoaded,
            target = { Route.Hubs },
        )
    val currentRoute = backStack.backStack.lastOrNull()
    LaunchedEffect(currentRoute) {
        if (currentRoute is Route.Hubs) {
            viewModel.disconnectIfActive()
        }
    }
    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) {
            HomeLoadingScreen(
                onSetupNewHub = {
                    viewModel.clearBleProvisionStatus()
                    backStack.add(Route.HubSetup)
                },
            )
        }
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
                onOpenAutomations = { backStack.add(Route.Automations) },
            )
        }
        entry<Route.Automations> {
            val context = LocalContext.current
            val prefs = remember(context) { HomePrefs(context) }
            val detector = remember(context) { WifiHomeDetector(context) }
            val scope = rememberCoroutineScope()
            val autoEnabled by prefs.automationsEnabled.collectAsState(initial = false)
            val homeNetworks by prefs.homeNetworks.collectAsState(initial = emptyList())
            val autoRules by prefs.automationRules.collectAsState(initial = emptyList())
            val autoResults by prefs.automationResults.collectAsState(initial = emptyList())
            var manualSsid by remember { mutableStateOf("") }
            val currentLabel = detector.currentHomeNetwork()?.ssid?.ifBlank { null }
            AutomationsScreen(
                enabled = autoEnabled,
                homeNetworks = homeNetworks,
                rules = autoRules,
                results = autoResults,
                currentNetworkLabel = currentLabel,
                manualSsid = manualSsid,
                onManualSsidChange = { manualSsid = it },
                onNavigateBack = { backStack.pop() },
                onEnabledChange = { scope.launch { prefs.setAutomationsEnabled(it) } },
                onUseCurrentWifi = {
                    detector.currentHomeNetwork()?.let { net ->
                        scope.launch { prefs.setHomeNetworks((homeNetworks + net).distinct()) }
                    }
                },
                onAddManualNetwork = {
                    val ssid = manualSsid.trim()
                    if (ssid.isNotEmpty()) {
                        scope.launch { prefs.setHomeNetworks((homeNetworks + HomeNetwork(ssid = ssid)).distinct()) }
                        manualSsid = ""
                    }
                },
                onRemoveNetwork = { net -> scope.launch { prefs.setHomeNetworks(homeNetworks - net) } },
                onAddRule = { backStack.add(Route.AutomationEditor()) },
                onEditRule = { backStack.add(Route.AutomationEditor(it)) },
                onToggleRule = { rule, on -> scope.launch { prefs.upsertRule(rule.copy(enabled = on)) } },
                onDeleteRule = { scope.launch { prefs.deleteRule(it) } },
            )
        }
        entry<Route.AutomationEditor> { route ->
            val context = LocalContext.current
            val prefs = remember(context) { HomePrefs(context) }
            val scope = rememberCoroutineScope()
            val autoRules by prefs.automationRules.collectAsState(initial = emptyList())
            AutomationEditorScreen(
                existing = autoRules.firstOrNull { it.id == route.ruleId },
                snapshot = state.snapshot,
                onNavigateBack = { backStack.pop() },
                onSave = { rule ->
                    scope.launch { prefs.upsertRule(rule) }
                    backStack.pop()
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
