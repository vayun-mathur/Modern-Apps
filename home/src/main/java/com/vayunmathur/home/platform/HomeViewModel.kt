package com.vayunmathur.home.platform

import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vayunmathur.home.data.HomePrefs
import com.vayunmathur.home.data.RememberedHub
import com.vayunmathur.home.domain.ReconnectPolicy
import com.vayunmathur.home.network.BleHubCandidate
import com.vayunmathur.home.network.DiscoveredHub
import com.vayunmathur.home.network.HubConnection
import com.vayunmathur.home.network.Networking
import com.vayunmathur.home.protocol.HomeContract
import com.vayunmathur.home.protocol.HomeMessage
import com.vayunmathur.home.protocol.HubProvisionStatus
import com.vayunmathur.home.protocol.HubSnapshotDto
import com.vayunmathur.home.protocol.HubWifiProvision
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val TAG = "HomeViewModel"

/** Connection phase for a hub session (in-screen state, not navigation). */
enum class ClientPhase { SEARCHING, CONNECTING, CONNECTED, FAILED }

/** One-time multi-admin sharing payload returned by the hub. */
data class SharingCode(
    val nodeId: Long,
    val manualCode: String,
    val qrCode: String,
)

/** UI state shared by both phone and TV clients of the hardware Matter hub. */
data class HomeUiState(
    val phase: ClientPhase = ClientPhase.SEARCHING,
    val hubs: List<DiscoveredHub> = emptyList(),
    val lastHub: RememberedHub? = null,
    val connectedHub: DiscoveredHub? = null,
    val capabilities: Set<String> = emptySet(),
    val snapshot: HubSnapshotDto? = null,
    val status: String = "",
    val busy: Boolean = false,
    /** True when the platform refused local-network access (not an empty network). */
    val localNetworkBlocked: Boolean = false,
    /** Unprovisioned Wi-Fi Matter hubs discovered over BLE GATT. */
    val bleHubs: List<BleHubCandidate> = emptyList(),
    val bleScanning: Boolean = false,
    val bleProvisionStatus: HubProvisionStatus? = null,
    /** Latest multi-admin sharing code opened for a device, if any. */
    val sharingCode: SharingCode? = null,
)

/**
 * Shared client owner for both phones and TVs: discovers Wi-Fi Matter hubs
 * over NSD, connects and auto-reconnects via [ReconnectPolicy], folds live
 * [HomeMessage.StateChanged] and [HomeMessage.Snapshot] frames, sends device
 * commands and commissioning/registry requests, and drives BLE Wi-Fi
 * provisioning for new hubs.
 */
class HomeViewModel(
    application: Application,
) : AndroidViewModel(application) {
    private val prefs = HomePrefs(application)
    private val networking = Networking(application)

    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    /** True when the device's Bluetooth adapter is enabled for BLE hub setup. */
    val bluetoothReady: Boolean get() = networking.isBluetoothReady()

    private var connection: HubConnection? = null
    private var sessionJob: Job? = null
    private var nextRequestId: Long = FIRST_REQUEST_ID

    private var sessionHub: DiscoveredHub? = null
    private var wantSession: Boolean = false
    private var reconnectJob: Job? = null
    private var reconnectAttempt: Int = 0
    private var pendingShareNodeId: Long? = null

    init {
        viewModelScope.launch { _state.value = _state.value.copy(lastHub = prefs.lastHub.first()) }
        viewModelScope.launch {
            networking.hubs.collect { hubs -> _state.value = _state.value.copy(hubs = hubs) }
        }
        viewModelScope.launch {
            networking.localNetworkBlocked.collect { blocked ->
                _state.value = _state.value.copy(localNetworkBlocked = blocked)
            }
        }
        viewModelScope.launch {
            networking.bleHubs.collect { hubs -> _state.value = _state.value.copy(bleHubs = hubs) }
        }
        viewModelScope.launch {
            networking.bleScanning.collect { scanning -> _state.value = _state.value.copy(bleScanning = scanning) }
        }
        viewModelScope.launch {
            networking.bleProvisionStatus.collect { status ->
                _state.value = _state.value.copy(bleProvisionStatus = status)
            }
        }
        networking.startDiscovery()
    }

    /** Restarts LAN hub discovery. */
    fun rediscover() {
        networking.stopDiscovery()
        networking.startDiscovery()
        _state.value = _state.value.copy(phase = ClientPhase.SEARCHING, status = "")
    }

    /** Opens a session to [hub] and keeps it reconnected until [disconnect]. */
    fun connect(hub: DiscoveredHub) {
        if (hub.protocolVersion != HomeContract.PROTOCOL_VERSION) {
            _state.value =
                _state.value.copy(
                    phase = ClientPhase.FAILED,
                    status =
                        "Hub uses protocol v${hub.protocolVersion}, " +
                            "but this app requires v${HomeContract.PROTOCOL_VERSION}.",
                )
            return
        }
        wantSession = true
        sessionHub = hub
        reconnectAttempt = 0
        reconnectJob?.cancel()
        openSession(hub)
    }

    private fun openSession(hub: DiscoveredHub) {
        viewModelScope.launch {
            val hasSnapshot = _state.value.snapshot != null
            _state.value =
                _state.value.copy(
                    phase = if (hasSnapshot) _state.value.phase else ClientPhase.CONNECTING,
                    busy = true,
                    status =
                        when {
                            hasSnapshot -> "Reconnecting…"
                            reconnectAttempt > 0 -> "Could not connect. Retrying…"
                            else -> ""
                        },
                )
            try {
                sessionJob?.cancel()
                connection?.close()
                val opened = networking.connect(hub)
                connection = opened
                sessionHub = hub
                opened.startReading { onSessionClosed(opened) }
                opened.send(HomeMessage.Hello(HomeContract.PROTOCOL_VERSION, Build.MODEL ?: "Client"))
                sessionJob?.cancel()
                sessionJob =
                    viewModelScope.launch {
                        opened.incoming.collect { message -> onMessage(hub, message) }
                    }
            } catch (e: SecurityException) {
                Log.status(TAG, "local network access refused for connect", e)
                wantSession = false
                _state.value =
                    _state.value.copy(
                        phase = ClientPhase.FAILED,
                        busy = false,
                        localNetworkBlocked = true,
                        status = "Local network access is off for Home.",
                    )
            } catch (e: java.io.IOException) {
                if (wantSession) {
                    _state.value = _state.value.copy(busy = false)
                    scheduleReconnect(hub)
                } else {
                    _state.value =
                        _state.value.copy(
                            phase = ClientPhase.FAILED,
                            busy = false,
                            status = e.message ?: "Could not connect.",
                        )
                }
            }
        }
    }

    private fun onSessionClosed(closed: HubConnection) {
        viewModelScope.launch {
            if (connection !== closed) return@launch
            connection = null
            sessionJob?.cancel()
            sessionJob = null
            if (!wantSession) return@launch
            _state.value = _state.value.copy(busy = false, status = "Connection lost. Reconnecting…")
            val target = sessionHub ?: _state.value.connectedHub ?: return@launch
            scheduleReconnect(target)
        }
    }

    private fun scheduleReconnect(fallback: DiscoveredHub) {
        reconnectJob?.cancel()
        val waitMs = ReconnectPolicy.delayMs(reconnectAttempt)
        reconnectAttempt++
        reconnectJob =
            viewModelScope.launch {
                delay(waitMs)
                if (!wantSession) return@launch
                val fresh = _state.value.hubs.firstOrNull { it.hubId == fallback.hubId } ?: fallback
                openSession(fresh)
            }
    }

    fun disconnect() {
        wantSession = false
        sessionHub = null
        reconnectAttempt = 0
        reconnectJob?.cancel()
        reconnectJob = null
        sessionJob?.cancel()
        sessionJob = null
        val active = connection
        connection = null
        _state.value =
            _state.value.copy(
                phase = ClientPhase.SEARCHING,
                connectedHub = null,
                capabilities = emptySet(),
                snapshot = null,
                busy = false,
                sharingCode = null,
            )
        if (active != null) {
            viewModelScope.launch {
                runCatching { active.send(HomeMessage.Bye) }
                active.close()
            }
        }
    }

    /** Sends one Matter cluster command to the connected hub. */
    fun sendCommand(
        nodeId: Long,
        endpointId: Int,
        clusterId: Int,
        commandId: Int,
        args: Map<String, String> = emptyMap(),
    ) {
        sendIfConnected("that change") {
            HomeMessage.InvokeCommand(nextRequestId++, nodeId, endpointId, clusterId, commandId, args)
        }
    }

    /** Commissions an already-discovered Matter node by manual setup code. */
    fun commissionDevice(
        nodeId: Long,
        setupCode: String,
    ) {
        sendIfConnected("that commissioning request", markBusy = true) {
            HomeMessage.CommissionDevice(nextRequestId++, nodeId, setupCode)
        }
    }

    /** Commissions any new Matter-over-Thread or Matter-over-Wi-Fi device via QR or manual payload. */
    fun commissionByPayload(
        payload: String,
        wifiSsid: String = "",
        wifiPsk: String = "",
        name: String = "",
        roomId: String? = null,
    ) {
        sendIfConnected("that commissioning request", markBusy = true) {
            HomeMessage.CommissionByPayload(
                requestId = nextRequestId++,
                payload = payload,
                wifiSsid = wifiSsid,
                wifiPsk = wifiPsk,
                name = name,
                roomId = roomId,
            )
        }
    }

    fun renameDevice(
        nodeId: Long,
        name: String,
    ) {
        sendIfConnected("that rename") {
            HomeMessage.RenameDevice(nextRequestId++, nodeId, name)
        }
    }

    fun removeDevice(nodeId: Long) {
        sendIfConnected("that removal", markBusy = true) {
            HomeMessage.RemoveDevice(nextRequestId++, nodeId)
        }
    }

    fun openCommissioningWindow(nodeId: Long) {
        pendingShareNodeId = nodeId
        sendIfConnected("that sharing request", markBusy = true) {
            HomeMessage.OpenCommissioningWindow(nextRequestId++, nodeId)
        }
    }

    fun clearSharingCode() {
        _state.value = _state.value.copy(sharingCode = null)
    }

    // --- BLE Wi-Fi provisioning for a new Wi-Fi-only hardware hub ---

    fun startBleHubScan() = networking.startBleHubScan()

    fun stopBleHubScan() = networking.stopBleHubScan()

    fun provisionHubWifi(
        address: String,
        ssid: String,
        psk: String,
        hubName: String,
    ) {
        networking.provisionHubWifi(address, HubWifiProvision(ssid = ssid, psk = psk, hubName = hubName))
    }

    fun clearBleProvisionStatus() = networking.clearBleProvisionStatus()

    private inline fun sendIfConnected(
        actionLabel: String,
        markBusy: Boolean = false,
        build: () -> HomeMessage,
    ) {
        val active =
            connection ?: run {
                _state.value =
                    _state.value.copy(
                        status =
                            if (wantSession) {
                                "Reconnecting… $actionLabel was not sent."
                            } else {
                                "Not connected."
                            },
                    )
                return
            }
        if (markBusy) {
            _state.value = _state.value.copy(busy = true, status = "")
        }
        val message = build()
        viewModelScope.launch { active.send(message) }
    }

    private suspend fun onMessage(
        hub: DiscoveredHub,
        message: HomeMessage,
    ) {
        when (message) {
            is HomeMessage.HelloAck -> onHelloAck(hub, message)
            is HomeMessage.Snapshot -> _state.value = _state.value.copy(snapshot = message.snapshot, busy = false)
            is HomeMessage.StateChanged -> onStateChanged(message)
            is HomeMessage.Refused ->
                _state.value =
                    _state.value.copy(phase = ClientPhase.FAILED, busy = false, status = message.reason)
            is HomeMessage.CommandResult ->
                _state.value =
                    _state.value.copy(
                        busy = false,
                        status = if (message.success) "" else message.detail.ifBlank { "Command failed." },
                    )
            is HomeMessage.CommissionResult ->
                _state.value =
                    _state.value.copy(
                        busy = false,
                        status =
                            if (message.success) {
                                ""
                            } else {
                                message.detail.ifBlank { "Commissioning did not complete." }
                            },
                    )
            is HomeMessage.CommissioningWindowResult -> onCommissioningWindowResult(message)
            is HomeMessage.Ping -> connection?.send(HomeMessage.Pong(message.nonce))
            else -> Unit
        }
    }

    private suspend fun onHelloAck(
        hub: DiscoveredHub,
        message: HomeMessage.HelloAck,
    ) {
        reconnectAttempt = 0
        reconnectJob?.cancel()
        val remembered = RememberedHub(message.hubId, message.hubName, hub.host, hub.port)
        _state.value =
            _state.value.copy(
                phase = ClientPhase.CONNECTED,
                busy = false,
                connectedHub = hub,
                capabilities = message.capabilities.toSet(),
                status = "",
                lastHub = remembered,
            )
        prefs.rememberHub(remembered)
    }

    private fun onStateChanged(message: HomeMessage.StateChanged) {
        val current = _state.value.snapshot ?: return
        val nextAttrs =
            current.attributes.filterNot {
                it.nodeId == message.attribute.nodeId &&
                    it.endpointId == message.attribute.endpointId &&
                    it.clusterId == message.attribute.clusterId &&
                    it.attributeId == message.attribute.attributeId
            } + message.attribute
        _state.value = _state.value.copy(snapshot = current.copy(attributes = nextAttrs))
    }

    private fun onCommissioningWindowResult(message: HomeMessage.CommissioningWindowResult) {
        val nodeId = pendingShareNodeId
        pendingShareNodeId = null
        _state.value =
            if (message.success && nodeId != null) {
                _state.value.copy(
                    busy = false,
                    status = "",
                    sharingCode = SharingCode(nodeId, message.manualCode, message.qrCode),
                )
            } else {
                _state.value.copy(
                    busy = false,
                    status = message.detail.ifBlank { "Could not open a sharing window." },
                )
            }
    }

    override fun onCleared() {
        sessionJob?.cancel()
        connection?.close()
        connection = null
        networking.close()
        super.onCleared()
    }

    private companion object {
        const val FIRST_REQUEST_ID: Long = 1L
    }
}

/** Factory for [HomeViewModel]. */
class HomeViewModelFactory(
    private val application: Application,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(HomeViewModel::class.java)) { "Unexpected ViewModel class: $modelClass" }
        return HomeViewModel(application) as T
    }
}
