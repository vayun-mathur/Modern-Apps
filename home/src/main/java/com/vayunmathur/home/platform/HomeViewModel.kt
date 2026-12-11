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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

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
class HomeViewModel internal constructor(
    application: Application,
    private val prefs: HomePrefs,
    private val networking: Networking,
) : AndroidViewModel(application) {
    constructor(application: Application) : this(application, HomePrefs(application), Networking(application))

    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    private val _hasLoaded = MutableStateFlow(false)

    /**
     * True once initial persisted preferences ([HomePrefs.lastHub]) finish
     * loading (even when no hub is remembered), so startup holds on
     * [com.vayunmathur.home.Route.Loading] until local state is ready.
     */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    /** BLE Wi-Fi provisioning actions for a new Wi-Fi-only hardware hub. */
    val bleSetup: BleSetupActions = BleSetupActions(networking)

    /** Starts or pauses LAN hub discovery with the activity lifecycle. */
    fun setDiscoveryActive(active: Boolean) {
        if (active) {
            networking.startDiscovery()
        } else {
            networking.stopDiscovery()
        }
    }

    private var connection: HubConnection? = null
    private var handshakeComplete: Boolean = false
    private var connectJob: Job? = null
    private var sessionJob: Job? = null
    private var nextRequestId: Long = FIRST_REQUEST_ID

    private var sessionHub: DiscoveredHub? = null
    private var wantSession: Boolean = false
    private var reconnectJob: Job? = null
    private var reconnectAttempt: Int = 0
    private val pendingShareByRequestId = HashMap<Long, Long>()

    init {
        viewModelScope.launch {
            try {
                val loaded = prefs.lastHub.first()
                _state.update { current -> if (current.lastHub == null) current.copy(lastHub = loaded) else current }
            } finally {
                _hasLoaded.value = true
            }
        }
        viewModelScope.launch {
            networking.hubs.collect { hubs -> _state.update { it.copy(hubs = hubs) } }
        }
        viewModelScope.launch {
            networking.localNetworkBlocked.collect { blocked ->
                _state.update { it.copy(localNetworkBlocked = blocked) }
            }
        }
        viewModelScope.launch {
            networking.bleHubs.collect { hubs -> _state.update { it.copy(bleHubs = hubs) } }
        }
        viewModelScope.launch {
            networking.bleScanning.collect { scanning -> _state.update { it.copy(bleScanning = scanning) } }
        }
        viewModelScope.launch {
            networking.bleProvisionStatus.collect { status ->
                _state.update { it.copy(bleProvisionStatus = status) }
            }
        }
        networking.startDiscovery()
    }

    /** Restarts LAN hub discovery. */
    fun rediscover() {
        networking.restartDiscovery()
        _state.update { current ->
            if (wantSession) {
                current.copy(status = "")
            } else {
                current.copy(phase = ClientPhase.SEARCHING, status = "")
            }
        }
    }

    /**
     * Opens a session to [hub] and keeps it reconnected until [disconnect].
     * Returns `true` when the connection attempt was accepted, or `false` when
     * rejected locally for protocol mismatch or an invalid address.
     */
    fun connect(hub: DiscoveredHub): Boolean {
        if (hub.protocolVersion != HomeContract.PROTOCOL_VERSION) {
            failBeforeConnect(
                "Incompatible protocol v${hub.protocolVersion} (needs v${HomeContract.PROTOCOL_VERSION}).",
            )
            return false
        }
        if (hub.host.isBlank() || hub.port !in MIN_PORT..MAX_PORT) {
            failBeforeConnect("Invalid hub address (${hub.host}:${hub.port}).")
            return false
        }
        val currentState = _state.value
        val switchingHub =
            (currentState.snapshot != null && currentState.snapshot.hubId != hub.hubId) ||
                (currentState.connectedHub != null && currentState.connectedHub.hubId != hub.hubId)
        if (switchingHub) {
            pendingShareByRequestId.clear()
            _state.update {
                it.copy(
                    connectedHub = null,
                    capabilities = emptySet(),
                    snapshot = null,
                    sharingCode = null,
                )
            }
        }
        wantSession = true
        sessionHub = hub
        reconnectAttempt = 0
        reconnectJob?.cancel()
        reconnectJob = null
        openSession(hub)
        return true
    }

    private fun failBeforeConnect(reason: String) {
        wantSession = false
        handshakeComplete = false
        sessionHub = null
        reconnectAttempt = 0
        pendingShareByRequestId.clear()
        connectJob?.cancel()
        connectJob = null
        reconnectJob?.cancel()
        reconnectJob = null
        sessionJob?.cancel()
        sessionJob = null
        val previous = connection
        connection = null
        previous?.close()
        _state.update {
            it.copy(
                phase = ClientPhase.FAILED,
                connectedHub = null,
                capabilities = emptySet(),
                snapshot = null,
                busy = false,
                sharingCode = null,
                status = reason,
            )
        }
    }

    private fun openSession(hub: DiscoveredHub) {
        connectJob?.cancel()
        connectJob =
            viewModelScope.launch {
                val hasSnapshot = _state.value.snapshot?.hubId == hub.hubId
                _state.update { current ->
                    current.copy(
                        phase = if (hasSnapshot) current.phase else ClientPhase.CONNECTING,
                        busy = true,
                        status =
                            when {
                                hasSnapshot -> "Reconnecting…"
                                reconnectAttempt > 0 -> "Could not connect. Retrying…"
                                else -> ""
                            },
                    )
                }
                try {
                    handshakeComplete = false
                    sessionJob?.cancel()
                    sessionJob = null
                    val previous = connection
                    connection = null
                    previous?.close()
                    beginHandshake(networking.connect(hub), hub)
                } catch (e: SecurityException) {
                    Log.status(TAG, "local network access refused for connect", e)
                    wantSession = false
                    _state.update {
                        it.copy(
                            phase = ClientPhase.FAILED,
                            busy = false,
                            localNetworkBlocked = true,
                            status = "Local network access is off.",
                        )
                    }
                } catch (e: IOException) {
                    if (wantSession) {
                        _state.update { it.copy(busy = false) }
                        scheduleReconnect(hub)
                    } else {
                        _state.update {
                            it.copy(
                                phase = ClientPhase.FAILED,
                                busy = false,
                                status = e.message ?: "Could not connect.",
                            )
                        }
                    }
                }
            }
    }

    private suspend fun beginHandshake(
        opened: HubConnection,
        hub: DiscoveredHub,
    ) {
        if (!wantSession || sessionHub?.hubId != hub.hubId) {
            opened.close()
            return
        }
        handshakeComplete = false
        connection = opened
        sessionHub = hub
        val subscribed = CompletableDeferred<Unit>()
        sessionJob =
            viewModelScope.launch {
                opened.incoming
                    .onSubscription { subscribed.complete(Unit) }
                    .collect { message -> onMessage(opened, hub, message) }
            }
        subscribed.await()
        opened.startReading { onSessionClosed(opened) }
        val sent = opened.send(HomeMessage.Hello(HomeContract.PROTOCOL_VERSION, Build.MODEL ?: "Client"))
        if (!sent && connection === opened) {
            opened.close()
        }
    }

    private fun onSessionClosed(closed: HubConnection) {
        viewModelScope.launch {
            if (connection !== closed) return@launch
            connection = null
            handshakeComplete = false
            pendingShareByRequestId.clear()
            sessionJob?.cancel()
            sessionJob = null
            if (!wantSession) return@launch
            _state.update { it.copy(busy = false, status = "Connection lost. Reconnecting…") }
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

    /** Disconnects only when a hub session or reconnect loop is currently active. */
    fun disconnectIfActive() {
        if (wantSession || connection != null) {
            disconnect()
        }
    }

    fun disconnect() {
        wantSession = false
        handshakeComplete = false
        sessionHub = null
        reconnectAttempt = 0
        pendingShareByRequestId.clear()
        connectJob?.cancel()
        connectJob = null
        reconnectJob?.cancel()
        reconnectJob = null
        sessionJob?.cancel()
        sessionJob = null
        val active = connection
        connection = null
        _state.update {
            it.copy(
                phase = ClientPhase.SEARCHING,
                connectedHub = null,
                capabilities = emptySet(),
                snapshot = null,
                busy = false,
                status = "",
                sharingCode = null,
            )
        }
        if (active != null) {
            viewModelScope.launch {
                try {
                    active.send(HomeMessage.Bye)
                } finally {
                    active.close()
                }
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
        sendIfConnected("change") {
            HomeMessage.InvokeCommand(nextRequestId++, nodeId, endpointId, clusterId, commandId, args)
        }
    }

    /** Commissions an already-discovered Matter node by manual setup code. */
    fun commissionDevice(
        nodeId: Long,
        setupCode: String,
    ) {
        sendIfConnected("commissioning", markBusy = true) {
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
        sendIfConnected("commissioning", markBusy = true) {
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
        sendIfConnected("rename") {
            HomeMessage.RenameDevice(nextRequestId++, nodeId, name)
        }
    }

    fun removeDevice(nodeId: Long) {
        sendIfConnected("removal", markBusy = true) {
            HomeMessage.RemoveDevice(nextRequestId++, nodeId)
        }
    }

    fun openCommissioningWindow(nodeId: Long) {
        var trackedRequestId: Long? = null
        sendIfConnected(
            actionLabel = "sharing",
            markBusy = true,
            onSendFailed = { trackedRequestId?.let(pendingShareByRequestId::remove) },
        ) {
            val requestId = nextRequestId++
            trackedRequestId = requestId
            pendingShareByRequestId[requestId] = nodeId
            HomeMessage.OpenCommissioningWindow(requestId, nodeId)
        }
    }

    fun clearSharingCode() {
        _state.update { it.copy(sharingCode = null) }
    }

    private inline fun sendIfConnected(
        actionLabel: String,
        markBusy: Boolean = false,
        crossinline onSendFailed: () -> Unit = {},
        build: () -> HomeMessage,
    ) {
        val active =
            connection.takeIf { handshakeComplete } ?: run {
                _state.update {
                    it.copy(
                        status =
                            if (wantSession) {
                                "Reconnecting… $actionLabel not sent."
                            } else {
                                "Not connected."
                            },
                    )
                }
                return
            }
        if (markBusy) {
            _state.update { it.copy(busy = true, status = "") }
        }
        val message = build()
        viewModelScope.launch {
            val sent = active.send(message)
            if (!sent) {
                onSendFailed()
                _state.update { current ->
                    current.copy(
                        busy = if (markBusy) false else current.busy,
                        status =
                            if (wantSession) {
                                "Reconnecting… $actionLabel not sent."
                            } else {
                                "Could not send $actionLabel."
                            },
                    )
                }
            }
        }
    }

    private suspend fun onMessage(
        source: HubConnection,
        hub: DiscoveredHub,
        message: HomeMessage,
    ) {
        if (connection !== source) return
        when (message) {
            is HomeMessage.HelloAck -> onHelloAck(source, hub, message)
            is HomeMessage.Snapshot ->
                _state.update { it.copy(snapshot = sanitizeSnapshot(message.snapshot), busy = false) }
            is HomeMessage.StateChanged ->
                _state.update { state ->
                    val current = state.snapshot ?: return@update state
                    state.copy(snapshot = foldAttributeChange(current, message))
                }
            is HomeMessage.Refused -> onRefused(source, message)
            is HomeMessage.CommandResult ->
                _state.update {
                    it.copy(
                        busy = false,
                        status = if (message.success) "" else message.detail.ifBlank { "Command failed." },
                    )
                }
            is HomeMessage.CommissionResult ->
                _state.update {
                    it.copy(
                        busy = false,
                        status =
                            if (message.success) {
                                ""
                            } else {
                                message.detail.ifBlank { "Commissioning failed." }
                            },
                    )
                }
            is HomeMessage.CommissioningWindowResult -> onCommissioningWindowResult(message)
            is HomeMessage.Ping -> source.send(HomeMessage.Pong(message.nonce))
            else -> Unit
        }
    }

    private fun onRefused(
        source: HubConnection,
        message: HomeMessage.Refused,
    ) {
        wantSession = false
        handshakeComplete = false
        sessionHub = null
        reconnectAttempt = 0
        pendingShareByRequestId.clear()
        reconnectJob?.cancel()
        reconnectJob = null
        connection = null
        sessionJob?.cancel()
        sessionJob = null
        _state.update {
            it.copy(phase = ClientPhase.FAILED, busy = false, status = message.reason)
        }
        source.close()
    }

    private suspend fun onHelloAck(
        source: HubConnection,
        hub: DiscoveredHub,
        message: HomeMessage.HelloAck,
    ) {
        if (message.protocolVersion != HomeContract.PROTOCOL_VERSION) {
            onRefused(
                source,
                HomeMessage.Refused(
                    "Incompatible protocol v${message.protocolVersion} (needs v${HomeContract.PROTOCOL_VERSION}).",
                ),
            )
            return
        }
        handshakeComplete = true
        reconnectAttempt = 0
        reconnectJob?.cancel()
        reconnectJob = null
        val resolvedHub =
            hub.copy(
                hubId = message.hubId.ifBlank { hub.hubId },
                name = message.hubName.ifBlank { hub.name },
            )
        sessionHub = resolvedHub
        val remembered = RememberedHub(resolvedHub.hubId, resolvedHub.name, resolvedHub.host, resolvedHub.port)
        _state.update {
            it.copy(
                phase = ClientPhase.CONNECTED,
                busy = false,
                connectedHub = resolvedHub,
                capabilities = message.capabilities.toSet(),
                status = "",
                lastHub = remembered,
            )
        }
        try {
            prefs.rememberHub(remembered)
        } catch (e: IOException) {
            Log.status(TAG, "could not persist remembered hub", e)
        }
    }

    private fun onCommissioningWindowResult(message: HomeMessage.CommissioningWindowResult) {
        val nodeId = pendingShareByRequestId.remove(message.requestId)
        _state.update { current ->
            if (message.success && nodeId != null) {
                current.copy(
                    busy = false,
                    status = "",
                    sharingCode = SharingCode(nodeId, message.manualCode, message.qrCode),
                )
            } else {
                current.copy(
                    busy = false,
                    status = message.detail.ifBlank { "Could not create sharing code." },
                )
            }
        }
    }

    override fun onCleared() {
        wantSession = false
        handshakeComplete = false
        connectJob?.cancel()
        reconnectJob?.cancel()
        sessionJob?.cancel()
        val previous = connection
        connection = null
        previous?.close()
        networking.close()
    }

    private companion object {
        const val FIRST_REQUEST_ID: Long = 1L
        const val MIN_PORT: Int = 1
        const val MAX_PORT: Int = 65_535
    }
}

private fun sanitizeSnapshot(snapshot: HubSnapshotDto): HubSnapshotDto =
    snapshot.copy(
        rooms = snapshot.rooms.distinctBy { it.id },
        devices = snapshot.devices.distinctBy { it.nodeId },
    )

private fun foldAttributeChange(
    current: HubSnapshotDto,
    message: HomeMessage.StateChanged,
): HubSnapshotDto {
    val nextAttrs =
        current.attributes.filterNot {
            it.nodeId == message.attribute.nodeId &&
                it.endpointId == message.attribute.endpointId &&
                it.clusterId == message.attribute.clusterId &&
                it.attributeId == message.attribute.attributeId
        } + message.attribute
    return current.copy(attributes = nextAttrs)
}

/** BLE Wi-Fi provisioning actions exposed by [HomeViewModel] for hub setup screens. */
class BleSetupActions internal constructor(
    private val networking: Networking,
) {
    /** True when the device's Bluetooth adapter is enabled for BLE hub setup. */
    val bluetoothReady: Boolean get() = networking.isBluetoothReady()

    fun startScan() = networking.startBleHubScan()

    fun stopSetup() = networking.stopBleHubSetup()

    fun provisionWifi(
        address: String,
        ssid: String,
        psk: String,
        hubName: String,
    ) {
        networking.provisionHubWifi(address, HubWifiProvision(ssid = ssid, psk = psk, hubName = hubName))
    }

    fun clearStatus() = networking.clearBleProvisionStatus()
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
