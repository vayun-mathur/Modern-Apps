package com.vayunmathur.home.platform

import android.content.Context
import com.vayunmathur.home.data.HomePrefs
import com.vayunmathur.home.data.HomeRepository
import com.vayunmathur.home.data.RememberedHub
import com.vayunmathur.home.domain.CommissioningEvent
import com.vayunmathur.home.domain.CommissioningState
import com.vayunmathur.home.domain.DeviceBackend
import com.vayunmathur.home.domain.HubAttributeState
import com.vayunmathur.home.domain.HubDeviceState
import com.vayunmathur.home.domain.HubReducer
import com.vayunmathur.home.domain.HubRoom
import com.vayunmathur.home.domain.HubState
import com.vayunmathur.home.domain.MatterCommissioning
import com.vayunmathur.home.domain.MatterController
import com.vayunmathur.home.network.DiscoveredMatterNode
import com.vayunmathur.home.network.HubConnection
import com.vayunmathur.home.network.HubServer
import com.vayunmathur.home.network.Networking
import com.vayunmathur.home.protocol.AttributeDto
import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.DeviceDto
import com.vayunmathur.home.protocol.EndpointDto
import com.vayunmathur.home.protocol.HomeContract
import com.vayunmathur.home.protocol.HomeMessage
import com.vayunmathur.home.protocol.HubSnapshotDto
import com.vayunmathur.home.protocol.LevelAttribute
import com.vayunmathur.home.protocol.OnOffAttribute
import com.vayunmathur.home.protocol.RoomDto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val TAG = "HubController"

/** Live hub status for the TV UI. */
data class HubStatus(
    val running: Boolean = false,
    val hubName: String = HomePrefs.DEFAULT_HUB_NAME,
    val addressLabel: String = "",
    val connectedPhones: Int = 0,
    val localNetworkBlocked: Boolean = false,
    val advertiseFailed: Boolean = false,
    /** Latest commissioning outcome detail for a Matter node, when any. */
    val matterDetail: String = "",
)

/**
 * The TV hub engine (process-wide, owned by HubService's lifetime).
 *
 * Owns the persisted registry (HomeRepository), the LAN server and NSD
 * advertisement (Networking), and command routing: a phone command runs
 * through HubReducer for meaning and TvEndpointController for actuation,
 * then the new state is persisted and broadcast to every phone. The hub's
 * first device is the TV itself (node [TV_NODE_ID], endpoint 1 with
 * OnOff + LevelControl over its volume/mute). Matter nodes discovered on
 * the LAN are registered here and commissioned through
 * [MatterNodeController]; without a vendored CHIP transport that
 * controller reports unavailability and no state is recorded for it;
 * see home/AGENTS.md.
 */
class HubController private constructor(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val repository = HomeRepository.get(appContext)
    private val prefs = HomePrefs(appContext)
    private val networking = Networking(appContext)
    private val endpointController = TvEndpointController(appContext)
    private val matterNodeController = MatterNodeController()

    val controller: MatterController get() = endpointController

    /** The controller for real external Matter nodes (honestly unavailable without CHIP). */
    val matterController: MatterNodeController get() = matterNodeController

    // IO, not Main: this scope seeds Room/DataStore state, actuates the TV
    // through AudioManager, and drives Networking (whose socket work is on
    // its own IO dispatcher). UI state leaves only through StateFlows, which
    // the TV screens collect, so nothing here needs the main thread.
    // Recreated by stop(): HubService can outlive one start/stop cycle
    // (foreground-service timeout, ACTION_STOP, sticky restart), and a
    // cancelled scope would make every later start() a silent no-op.
    private var scope = newScope()

    private fun newScope() = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var server: HubServer? = null

    private val _status = MutableStateFlow(HubStatus())
    val status: StateFlow<HubStatus> = _status.asStateFlow()

    private val _state = MutableStateFlow(HubState())
    val state: StateFlow<HubState> = _state.asStateFlow()

    private var hubId: String = ""

    fun start() {
        if (server != null) return
        scope.launch {
            hubId =
                prefs.hubId.first().ifBlank {
                    val created = "hub-${(100000..999999).random()}"
                    prefs.setHubIdentity(created, prefs.hubName.first())
                    created
                }
            val hubName = prefs.hubName.first()
            seedTvDeviceIfNeeded()
            val hubServer = networking.startServer()
            server = hubServer
            hubServer.start()
            networking.advertise(hubId, hubName, hubServer.port)
            _status.value =
                HubStatus(
                    running = true,
                    hubName = hubName,
                    addressLabel = "Port ${hubServer.port}",
                    connectedPhones = 0,
                    localNetworkBlocked = networking.localNetworkBlocked.value,
                    advertiseFailed = networking.advertiseFailed.value,
                )
            launch {
                networking.localNetworkBlocked.collect { blocked ->
                    _status.value = _status.value.copy(localNetworkBlocked = blocked)
                }
            }
            launch {
                networking.advertiseFailed.collect { failed ->
                    _status.value = _status.value.copy(advertiseFailed = failed)
                }
            }
            launch { repository.state.collect { _state.value = it } }
            networking.startMatterDiscovery()
            launch {
                networking.matterNodes.collect { nodes -> nodes.forEach { registerDiscovered(it) } }
            }
            launch {
                hubServer.sessions.collect { connection -> serve(connection) }
            }
        }
    }

    fun stop() {
        server?.close()
        server = null
        networking.stopMatterDiscovery()
        networking.stopAdvertise()
        _status.value = _status.value.copy(running = false, connectedPhones = 0)
        scope.cancel()
        scope = newScope()
    }

    /**
     * Registers one discovered Matter node in the registry (idempotent by
     * node id). Commissionable nodes enter as DISCOVERED under their
     * provisional id; operational nodes enter as OPERATIONAL with their
     * real fabric/node ids. Existing records are left untouched, so a
     * rediscovery never resets a lifecycle the hub already advanced.
     */
    private suspend fun registerDiscovered(discovered: DiscoveredMatterNode) {
        val current = _state.value
        when (discovered) {
            is DiscoveredMatterNode.Commissionable -> {
                val node = discovered.node
                if (current.device(node.provisionalNodeId) != null) return
                repository.upsertDevice(
                    HubDeviceState(
                        nodeId = node.provisionalNodeId,
                        name = "Matter device",
                        backend = DeviceBackend.MATTER_NODE,
                        reachable = true,
                        vendorId = node.vendorId,
                        productId = node.productId,
                        deviceType = node.deviceType,
                        commissioningState = CommissioningState.DISCOVERED,
                    ),
                )
            }

            is DiscoveredMatterNode.Operational -> {
                val node = discovered.node
                if (current.device(node.nodeId) != null) return
                repository.upsertDevice(
                    HubDeviceState(
                        nodeId = node.nodeId,
                        name = "Matter node",
                        backend = DeviceBackend.MATTER_NODE,
                        reachable = true,
                        fabricId = node.fabricId,
                        commissioningState = CommissioningState.OPERATIONAL,
                    ),
                )
            }
        }
    }

    /**
     * Starts commissioning for one registry Matter node (TV UI action).
     * The lifecycle moves DISCOVERED/FAILED -> COMMISSIONING -> OPERATIONAL
     * or FAILED through the pure state machine, and the outcome detail is
     * published on [HubStatus.matterDetail]. Without a CHIP transport the
     * attempt ends FAILED with the honest unavailable reason; no state is
     * ever claimed operational without the controller accepting it.
     */
    fun commissionNode(nodeId: Long) {
        scope.launch {
            val device = _state.value.device(nodeId) ?: return@launch
            val commissioning =
                MatterCommissioning.transition(device.commissioningState, CommissioningEvent.BEGIN)
                    ?: run {
                        _status.value =
                            _status.value.copy(matterDetail = "This device cannot be commissioned now.")
                        return@launch
                    }
            repository.upsertDevice(device.copy(commissioningState = commissioning))
            val outcome = matterNodeController.commission(device)
            val finished =
                MatterCommissioning.transition(
                    commissioning,
                    if (outcome.applied) CommissioningEvent.SUCCEED else CommissioningEvent.FAIL,
                ) ?: CommissioningState.FAILED
            repository.upsertDevice(device.copy(commissioningState = finished))
            _status.value = _status.value.copy(matterDetail = outcome.detail)
        }
    }

    /** Applies a local (TV UI) command through the same path as a phone's. */
    fun applyLocalCommand(
        nodeId: Long,
        endpointId: Int,
        clusterId: Int,
        commandId: Int,
        args: Map<String, String> = emptyMap(),
    ) {
        scope.launch {
            applyCommand(nodeId, endpointId, clusterId, commandId, args)
        }
    }

    private suspend fun seedTvDeviceIfNeeded() {
        val current = repository.state.first()
        if (current.devices.none { it.nodeId == TV_NODE_ID }) {
            repository.upsertRoom(HubRoom(LIVING_ROOM_ID, "Living room"))
            repository.upsertDevice(
                HubDeviceState(
                    nodeId = TV_NODE_ID,
                    name = "This TV",
                    roomId = LIVING_ROOM_ID,
                    backend = DeviceBackend.TV_SELF,
                    endpoints = mapOf(TV_ENDPOINT_ID to listOf(ClusterId.ON_OFF, ClusterId.LEVEL_CONTROL)),
                ),
            )
        }
        // Seed from the hardware on every hub start, not only the first:
        // a persisted level/mute can be a value a fixed-volume TV never
        // took, and a restart must not resurrect it as the reported state.
        repository.upsertAttribute(
            HubAttributeState(
                TV_NODE_ID,
                TV_ENDPOINT_ID,
                ClusterId.LEVEL_CONTROL,
                LevelAttribute.CURRENT_LEVEL,
                endpointController.currentLevel().toString(),
            ),
        )
        repository.upsertAttribute(
            HubAttributeState(
                TV_NODE_ID,
                TV_ENDPOINT_ID,
                ClusterId.ON_OFF,
                OnOffAttribute.ON_OFF,
                (!endpointController.isMuted()).toString(),
            ),
        )
    }

    private fun serve(connection: HubConnection) {
        scope.launch {
            var greeted = false
            connection.startReading {
                _status.value = _status.value.copy(connectedPhones = server?.clientCount() ?: 0)
            }
            _status.value = _status.value.copy(connectedPhones = server?.clientCount() ?: 0)
            connection.incoming.collect { message ->
                when (message) {
                    is HomeMessage.Hello -> {
                        if (message.protocolVersion != HomeContract.PROTOCOL_VERSION) {
                            connection.send(HomeMessage.Refused("Protocol version mismatch."))
                        } else {
                            greeted = true
                            connection.send(
                                HomeMessage.HelloAck(
                                    HomeContract.PROTOCOL_VERSION,
                                    hubId,
                                    _status.value.hubName,
                                    capabilities = listOf("onoff", "level"),
                                ),
                            )
                            connection.send(HomeMessage.Snapshot(snapshotDto(_state.value)))
                        }
                    }
                    is HomeMessage.RequestSnapshot -> {
                        if (greeted) connection.send(HomeMessage.Snapshot(snapshotDto(_state.value)))
                    }
                    is HomeMessage.InvokeCommand -> {
                        val result =
                            applyCommand(
                                message.nodeId,
                                message.endpointId,
                                message.clusterId,
                                message.commandId,
                                message.args,
                            )
                        connection.send(
                            HomeMessage.CommandResult(message.requestId, result.applied, result.detail),
                        )
                    }
                    is HomeMessage.Ping -> connection.send(HomeMessage.Pong(message.nonce))
                    else -> Unit
                }
            }
        }
    }

    private suspend fun applyCommand(
        nodeId: Long,
        endpointId: Int,
        clusterId: Int,
        commandId: Int,
        args: Map<String, String>,
    ): com.vayunmathur.home.domain.ReduceResult {
        val before = _state.value
        val device =
            before.device(nodeId)
                ?: return com.vayunmathur.home.domain
                    .ReduceResult(before, applied = false, detail = "No such device.")
        // Matter nodes never go through the TV endpoint controller (which
        // would accept hub-state commands with no actuator behind them):
        // their controller reports transport unavailability honestly, and
        // no attribute state is recorded for a command no device took.
        if (device.backend == DeviceBackend.MATTER_NODE) {
            val accepted = matterNodeController.applyCommand(device, endpointId, clusterId, commandId, args)
            return com.vayunmathur.home.domain.ReduceResult(
                before,
                applied = accepted,
                detail = if (accepted) "" else MatterCommissioning.TRANSPORT_UNAVAILABLE,
            )
        }
        val reduced = HubReducer.applyCommand(before, nodeId, endpointId, clusterId, commandId, args)
        if (!reduced.applied) return reduced
        val accepted = endpointController.applyCommand(device, endpointId, clusterId, commandId, args)
        if (!accepted) {
            return com.vayunmathur.home.domain.ReduceResult(
                before,
                applied = false,
                detail = "Device refused the command.",
            )
        }
        // For the TV itself, broadcast what the hardware actually reports,
        // not what the command asked for: a stream that clamps or fixes its
        // volume must not leave every screen claiming a level it never took.
        var effective = reduced.state
        if (device.backend == DeviceBackend.TV_SELF) {
            effective =
                HubReducer.applyAttribute(
                    effective,
                    HubAttributeState(
                        nodeId,
                        endpointId,
                        ClusterId.LEVEL_CONTROL,
                        LevelAttribute.CURRENT_LEVEL,
                        endpointController.currentLevel().toString(),
                    ),
                )
            effective =
                HubReducer.applyAttribute(
                    effective,
                    HubAttributeState(
                        nodeId,
                        endpointId,
                        ClusterId.ON_OFF,
                        OnOffAttribute.ON_OFF,
                        (!endpointController.isMuted()).toString(),
                    ),
                )
        }
        // The TV's read-back is published even when it equals the state the
        // hub already held: on a fixed-volume TV a command that changed
        // nothing still has to resync every screen (the sender's slider in
        // particular) to the real level/mute instead of the requested one.
        val changed =
            if (device.backend == DeviceBackend.TV_SELF) {
                effective.attributes.filter { attr ->
                    attr.nodeId == nodeId &&
                        attr.endpointId == endpointId &&
                        (
                            (
                                attr.clusterId == ClusterId.LEVEL_CONTROL &&
                                    attr.attributeId == LevelAttribute.CURRENT_LEVEL
                            ) ||
                                (attr.clusterId == ClusterId.ON_OFF && attr.attributeId == OnOffAttribute.ON_OFF)
                        )
                }
            } else {
                effective.attributes.filter { attr ->
                    before.attribute(attr.nodeId, attr.endpointId, attr.clusterId, attr.attributeId) !=
                        attr.value
                }
            }
        changed.forEach { attr ->
            repository.upsertAttribute(attr)
            server?.broadcast(HomeMessage.StateChanged(attr.toDto()))
        }
        return com.vayunmathur.home.domain
            .ReduceResult(effective, applied = true)
    }

    private fun snapshotDto(state: HubState): HubSnapshotDto =
        HubSnapshotDto(
            hubId = hubId,
            hubName = _status.value.hubName,
            rooms = state.rooms.map { RoomDto(it.id, it.name) },
            devices =
                state.devices.map { device ->
                    DeviceDto(
                        nodeId = device.nodeId,
                        name = device.name,
                        roomId = device.roomId,
                        endpoints = device.endpoints.map { (id, clusters) -> EndpointDto(id, clusters) },
                        reachable = device.reachable,
                        backend = device.backend.name,
                        commissioningState = device.commissioningState.name,
                        fabricId = device.fabricId,
                        vendorId = device.vendorId,
                        productId = device.productId,
                        deviceType = device.deviceType,
                    )
                },
            attributes = state.attributes.map { it.toDto() },
        )

    /** Constants and factories for this type. */
    companion object {
        const val TV_NODE_ID: Long = 1L
        const val TV_ENDPOINT_ID: Int = 1
        const val LIVING_ROOM_ID: String = "living-room"

        @Volatile
        private var instance: HubController? = null

        fun get(context: Context): HubController =
            instance ?: synchronized(this) {
                instance ?: HubController(context.applicationContext).also { instance = it }
            }
    }
}

/** Remembers [hub] as the phone's last hub (shared with the client path). */
suspend fun rememberHub(
    prefs: HomePrefs,
    hubId: String,
    name: String,
    host: String,
    port: Int,
) {
    prefs.rememberHub(RememberedHub(hubId, name, host, port))
}

private fun HubAttributeState.toDto(): AttributeDto = AttributeDto(nodeId, endpointId, clusterId, attributeId, value)
