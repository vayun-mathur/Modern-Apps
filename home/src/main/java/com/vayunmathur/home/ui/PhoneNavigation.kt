package com.vayunmathur.home.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vayunmathur.home.R
import com.vayunmathur.home.Route
import com.vayunmathur.home.data.HomePrefs
import com.vayunmathur.home.domain.HomeNetwork
import com.vayunmathur.home.network.DiscoveredHub
import com.vayunmathur.home.platform.HomeViewModel
import com.vayunmathur.home.platform.WifiHomeDetector
import com.vayunmathur.home.protocol.HomeContract
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

private const val TAG = "PhoneNavigation"

/** Phone client navigation host: hub picker, BLE hub setup, hub, device, and commissioning routes. */
@Composable
fun PhoneNavigation(viewModel: HomeViewModel) {
    val context = LocalContext.current
    val prefs = remember(context) { HomePrefs(context) }
    val detector = remember(context) { WifiHomeDetector(context) }
    val hostScope = rememberCoroutineScope()
    val saveFailedText = stringResource(R.string.auto_save_failed)
    val wifiUnavailableText = stringResource(R.string.auto_current_wifi_unavailable)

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
                    viewModel.bleSetup.clearStatus()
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
                    viewModel.bleSetup.clearStatus()
                    backStack.add(Route.HubSetup)
                },
                onOpenAutomations = { backStack.add(Route.Automations) },
            )
        }
        entry<Route.Automations> {
            val messenger = rememberMessenger()
            val launchPrefsWrite: (suspend () -> Unit) -> Unit = { block ->
                hostScope.launch {
                    try {
                        block()
                    } catch (e: IOException) {
                        Log.status(TAG, "failed to save automation preferences", e)
                        messenger.show(saveFailedText)
                    }
                }
            }
            val lifecycleOwner = LocalLifecycleOwner.current
            val autoEnabled by prefs.automationsEnabled.collectAsState(initial = false)
            val homeNetworks by prefs.homeNetworks.collectAsState(initial = emptyList())
            val autoRules by prefs.automationRules.collectAsState(initial = emptyList())
            val autoResults by prefs.automationResults.collectAsState(initial = emptyList())
            var manualSsid by rememberSaveable { mutableStateOf("") }
            var currentLabel by remember { mutableStateOf<String?>(null) }
            val refreshCurrentWifi: () -> Unit = {
                hostScope.launch {
                    val net = withContext(Dispatchers.IO) { detector.currentHomeNetwork() }
                    currentLabel = net?.ssid?.ifBlank { null }
                }
            }
            LaunchedEffect(Unit) { refreshCurrentWifi() }
            DisposableEffect(lifecycleOwner) {
                val observer =
                    LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) refreshCurrentWifi()
                    }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }
            AutomationsScreen(
                enabled = autoEnabled,
                homeNetworks = homeNetworks,
                rules = autoRules,
                results = autoResults,
                currentNetworkLabel = currentLabel,
                manualSsid = manualSsid,
                onManualSsidChange = { manualSsid = it },
                onNavigateBack = { backStack.pop() },
                onEnabledChange = { on -> launchPrefsWrite { prefs.setAutomationsEnabled(on) } },
                onUseCurrentWifi = {
                    hostScope.launch {
                        val net = withContext(Dispatchers.IO) { detector.currentHomeNetwork() }
                        currentLabel = net?.ssid?.ifBlank { null }
                        if (net == null) {
                            messenger.show(wifiUnavailableText)
                        } else {
                            try {
                                prefs.setHomeNetworks((homeNetworks + net).distinct())
                            } catch (e: IOException) {
                                Log.status(TAG, "failed to save home Wi-Fi network", e)
                                messenger.show(saveFailedText)
                            }
                        }
                    }
                },
                onAddManualNetwork = {
                    val ssid = manualSsid.trim()
                    if (ssid.isNotEmpty()) {
                        launchPrefsWrite { prefs.setHomeNetworks((homeNetworks + HomeNetwork(ssid = ssid)).distinct()) }
                        manualSsid = ""
                    }
                },
                onRemoveNetwork = { net -> launchPrefsWrite { prefs.setHomeNetworks(homeNetworks - net) } },
                onAddRule = { backStack.add(Route.AutomationEditor()) },
                onEditRule = { backStack.add(Route.AutomationEditor(it)) },
                onToggleRule = { rule, on -> launchPrefsWrite { prefs.upsertRule(rule.copy(enabled = on)) } },
                onDeleteRule = { id -> launchPrefsWrite { prefs.deleteRule(id) } },
            )
        }
        entry<Route.AutomationEditor> { route ->
            val messenger = rememberMessenger()
            val autoRules by prefs.automationRules.collectAsState(initial = emptyList())
            AutomationEditorScreen(
                existing = autoRules.firstOrNull { it.id == route.ruleId },
                snapshot = state.snapshot,
                onNavigateBack = { backStack.pop() },
                onSave = { rule ->
                    hostScope.launch {
                        try {
                            prefs.upsertRule(rule)
                        } catch (e: IOException) {
                            Log.status(TAG, "failed to save automation preferences", e)
                            messenger.show(saveFailedText)
                        }
                    }
                    backStack.pop()
                },
            )
        }
        entry<Route.HubSetup> {
            HubSetupScreen(
                candidates = state.bleHubs,
                scanning = state.bleScanning,
                provisionStatus = state.bleProvisionStatus,
                bluetoothReady = viewModel.bleSetup.bluetoothReady,
                checkBluetoothReady = { viewModel.bleSetup.bluetoothReady },
                onNavigateBack = {
                    viewModel.bleSetup.stopSetup()
                    backStack.pop()
                },
                onStartScan = viewModel.bleSetup::startScan,
                onStopScan = viewModel.bleSetup::stopSetup,
                onProvision = viewModel.bleSetup::provisionWifi,
                onOpenProvisionedHub = { hubId, ip, port, hubName ->
                    viewModel.bleSetup.stopSetup()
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
        entry<Route.Hub>(
            metadata =
                ListPage(
                    detailPlaceholder = {
                        DeviceDetailPlaceholder(onAddDevice = { backStack.add(Route.Commission(nodeId = null)) })
                    },
                ),
        ) {
            HubScreen(
                snapshot = state.snapshot,
                status = state.status,
                busy = state.busy,
                onNavigateBack = {
                    viewModel.disconnect()
                    backStack.pop()
                },
                onOpenDevice = { nodeId -> backStack.pushOrReplace(Route.Device(nodeId)) },
                onAddDevice = { backStack.add(Route.Commission(nodeId = null)) },
                onDisconnect = {
                    viewModel.disconnect()
                    backStack.pop()
                },
            )
        }
        entry<Route.Device>(metadata = ListDetailPage()) { route ->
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
