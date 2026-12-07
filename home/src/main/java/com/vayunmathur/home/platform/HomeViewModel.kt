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
import com.vayunmathur.home.network.DiscoveredHub
import com.vayunmathur.home.network.HubConnection
import com.vayunmathur.home.network.Networking
import com.vayunmathur.home.protocol.HomeContract
import com.vayunmathur.home.protocol.HomeMessage
import com.vayunmathur.home.protocol.HubSnapshotDto
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Phone-role connection phase (in-screen state, not navigation). */
enum class ClientPhase { SEARCHING, CONNECTING, CONNECTED, FAILED }

/** UI state for the phone role. Navigation itself lives in Route. */
data class HomeUiState(
    val phase: ClientPhase = ClientPhase.SEARCHING,
    val hubs: List<DiscoveredHub> = emptyList(),
    val lastHub: RememberedHub? = null,
    val connectedHub: DiscoveredHub? = null,
    val snapshot: HubSnapshotDto? = null,
    val status: String = "",
    val busy: Boolean = false,
    /** True when the platform refused local-network access (not an empty network). */
    val localNetworkBlocked: Boolean = false,
)

/**
 * Phone-role owner: discovers TV hubs, connects to one, folds its state
 * updates, and sends commands. Hub selection and device detail are Routes;
 * this holds only the live session and its snapshot.
 *
 * A session that drops while the user still wants it (the hub rebooted,
 * the TV slept, Wi-Fi roamed) is re-established automatically with
 * [ReconnectPolicy] backoff for as long as this ViewModel lives and the
 * user has not disconnected: the hub and device screens keep their last
 * snapshot and show a reconnecting status instead of dead controls. The
 * hub answers a fresh hello with a full snapshot, so state resyncs itself.
 */
class HomeViewModel(
    application: Application,
) : AndroidViewModel(application) {
    private val prefs = HomePrefs(application)
    private val networking = Networking(application)

    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    private var connection: HubConnection? = null
    private var sessionJob: Job? = null
    private var nextRequestId: Long = FIRST_REQUEST_ID

    /** The hub the user opened; reconnects target it until disconnect. */
    private var sessionHub: DiscoveredHub? = null

    /** True from [connect] until [disconnect]: a drop means reconnect, not failure. */
    private var wantSession: Boolean = false

    private var reconnectJob: Job? = null
    private var reconnectAttempt: Int = 0

    init {
        viewModelScope.launch { _state.value = _state.value.copy(lastHub = prefs.lastHub.first()) }
        viewModelScope.launch {
            networking.hubs.collect { hubs ->
                _state.value = _state.value.copy(hubs = hubs)
            }
        }
        viewModelScope.launch {
            networking.localNetworkBlocked.collect { blocked ->
                _state.value = _state.value.copy(localNetworkBlocked = blocked)
            }
        }
        networking.startDiscovery()
    }

    /** Restarts the hub browse (the no-hub-found retry). */
    fun rediscover() {
        networking.stopDiscovery()
        networking.startDiscovery()
        _state.value = _state.value.copy(phase = ClientPhase.SEARCHING, status = "")
    }

    fun connect(hub: DiscoveredHub) {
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
                opened.send(HomeMessage.Hello(HomeContract.PROTOCOL_VERSION, Build.MODEL ?: "Phone"))
                sessionJob?.cancel()
                sessionJob =
                    viewModelScope.launch {
                        opened.incoming.collect { message -> onMessage(hub, message) }
                    }
            } catch (e: SecurityException) {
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

    /** The live session ended. Reconnect unless the user left it on purpose. */
    private fun onSessionClosed(closed: HubConnection) {
        viewModelScope.launch {
            // A stale socket closing after a newer session opened is not news.
            if (connection !== closed) return@launch
            connection = null
            sessionJob?.cancel()
            sessionJob = null
            if (!wantSession) return@launch
            _state.value =
                _state.value.copy(busy = false, status = "Connection lost. Reconnecting…")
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
                // The hub may have restarted on a new port; prefer a fresh
                // discovery of the same hub over the remembered address.
                val fresh =
                    _state.value.hubs.firstOrNull { it.hubId == fallback.hubId } ?: fallback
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
                snapshot = null,
                busy = false,
            )
        if (active != null) {
            // The polite Bye is a socket write: it belongs on the IO
            // dispatcher inside send(), launched here so a tap never blocks.
            viewModelScope.launch {
                runCatching { active.send(HomeMessage.Bye) }
                active.close()
            }
        }
    }

    /** Sends one command to the connected hub. */
    fun sendCommand(
        nodeId: Long,
        endpointId: Int,
        clusterId: Int,
        commandId: Int,
        args: Map<String, String> = emptyMap(),
    ) {
        val active =
            connection ?: run {
                // Never drop a tap silently: the screens show this status.
                _state.value =
                    _state.value.copy(
                        status =
                            if (wantSession) {
                                "Reconnecting… that change was not sent."
                            } else {
                                "Not connected."
                            },
                    )
                return
            }
        val message =
            HomeMessage.InvokeCommand(nextRequestId++, nodeId, endpointId, clusterId, commandId, args)
        // Called from Compose toggles/sliders on the main thread: launch so
        // the framed write happens on Networking's IO dispatcher, not here.
        viewModelScope.launch { active.send(message) }
    }

    /**
     * Asks the connected hub to commission [nodeId] with the manual
     * pairing [setupCode] entered on this phone. The hub runs the attempt
     * on its own fabric and answers with a CommissionResult plus fresh
     * snapshots as the lifecycle moves.
     */
    fun commissionDevice(
        nodeId: Long,
        setupCode: String,
    ) {
        val active =
            connection ?: run {
                _state.value =
                    _state.value.copy(
                        status =
                            if (wantSession) {
                                "Reconnecting… that commissioning request was not sent."
                            } else {
                                "Not connected."
                            },
                    )
                return
            }
        _state.value = _state.value.copy(busy = true, status = "")
        val message = HomeMessage.CommissionDevice(nextRequestId++, nodeId, setupCode)
        viewModelScope.launch { active.send(message) }
    }

    private suspend fun onMessage(
        hub: DiscoveredHub,
        message: HomeMessage,
    ) {
        when (message) {
            is HomeMessage.HelloAck -> {
                reconnectAttempt = 0
                reconnectJob?.cancel()
                _state.value =
                    _state.value.copy(
                        phase = ClientPhase.CONNECTED,
                        busy = false,
                        connectedHub = hub,
                        status = "",
                    )
                prefs.rememberHub(RememberedHub(message.hubId, message.hubName, hub.host, hub.port))
                _state.value =
                    _state.value.copy(
                        lastHub = RememberedHub(message.hubId, message.hubName, hub.host, hub.port),
                    )
            }
            is HomeMessage.Snapshot -> {
                _state.value = _state.value.copy(snapshot = message.snapshot)
            }
            is HomeMessage.StateChanged -> {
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
            is HomeMessage.Refused -> {
                _state.value =
                    _state.value.copy(
                        phase = ClientPhase.FAILED,
                        busy = false,
                        status = message.reason,
                    )
            }
            is HomeMessage.CommandResult -> {
                if (!message.success) {
                    _state.value = _state.value.copy(status = message.detail.ifBlank { "Command failed." })
                }
            }
            is HomeMessage.CommissionResult -> onCommissionResult(message)
            // HubConnection pings every session; the hub expects the echo.
            is HomeMessage.Ping -> connection?.send(HomeMessage.Pong(message.nonce))
            else -> Unit
        }
    }

    /** Folds a commissioning outcome into the session status. */
    private fun onCommissionResult(message: HomeMessage.CommissionResult) {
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
    }

    override fun onCleared() {
        // viewModelScope is being torn down, so no Bye launch can be relied
        // on here: closing the socket is the teardown signal the hub reads.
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
