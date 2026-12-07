package com.vayunmathur.home.platform

import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vayunmathur.home.data.HomePrefs
import com.vayunmathur.home.data.RememberedHub
import com.vayunmathur.home.network.DiscoveredHub
import com.vayunmathur.home.network.HubConnection
import com.vayunmathur.home.network.Networking
import com.vayunmathur.home.protocol.HomeContract
import com.vayunmathur.home.protocol.HomeMessage
import com.vayunmathur.home.protocol.HubSnapshotDto
import kotlinx.coroutines.Job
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
        viewModelScope.launch {
            _state.value = _state.value.copy(phase = ClientPhase.CONNECTING, busy = true, status = "")
            try {
                connection?.close()
                val opened = networking.connect(hub)
                connection = opened
                opened.startReading {
                    viewModelScope.launch {
                        _state.value =
                            _state.value.copy(
                                phase = ClientPhase.FAILED,
                                busy = false,
                                status = "Connection closed.",
                                connectedHub = null,
                            )
                    }
                }
                opened.send(HomeMessage.Hello(HomeContract.PROTOCOL_VERSION, Build.MODEL ?: "Phone"))
                sessionJob?.cancel()
                sessionJob =
                    viewModelScope.launch {
                        opened.incoming.collect { message -> onMessage(hub, message) }
                    }
            } catch (e: SecurityException) {
                _state.value =
                    _state.value.copy(
                        phase = ClientPhase.FAILED,
                        busy = false,
                        localNetworkBlocked = true,
                        status = "Local network access is off for Home.",
                    )
            } catch (e: java.io.IOException) {
                _state.value =
                    _state.value.copy(
                        phase = ClientPhase.FAILED,
                        busy = false,
                        status = e.message ?: "Could not connect.",
                    )
            }
        }
    }

    fun disconnect() {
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
        val active = connection ?: return
        val message =
            HomeMessage.InvokeCommand(nextRequestId++, nodeId, endpointId, clusterId, commandId, args)
        // Called from Compose toggles/sliders on the main thread: launch so
        // the framed write happens on Networking's IO dispatcher, not here.
        viewModelScope.launch { active.send(message) }
    }

    private suspend fun onMessage(
        hub: DiscoveredHub,
        message: HomeMessage,
    ) {
        when (message) {
            is HomeMessage.HelloAck -> {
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
            else -> Unit
        }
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
