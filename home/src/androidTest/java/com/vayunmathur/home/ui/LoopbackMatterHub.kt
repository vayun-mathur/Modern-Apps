package com.vayunmathur.home.ui

import com.vayunmathur.home.data.RememberedHub
import com.vayunmathur.home.domain.CommissioningState
import com.vayunmathur.home.protocol.AttributeDto
import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.ColorAttribute
import com.vayunmathur.home.protocol.ColorCommand
import com.vayunmathur.home.protocol.DeviceDto
import com.vayunmathur.home.protocol.DoorLockAttribute
import com.vayunmathur.home.protocol.DoorLockCommand
import com.vayunmathur.home.protocol.EndpointDto
import com.vayunmathur.home.protocol.HomeCodec
import com.vayunmathur.home.protocol.HomeContract
import com.vayunmathur.home.protocol.HomeFraming
import com.vayunmathur.home.protocol.HomeMessage
import com.vayunmathur.home.protocol.HubCapability
import com.vayunmathur.home.protocol.HubInfoDto
import com.vayunmathur.home.protocol.HubSnapshotDto
import com.vayunmathur.home.protocol.HumidityAttribute
import com.vayunmathur.home.protocol.LevelAttribute
import com.vayunmathur.home.protocol.LevelCommand
import com.vayunmathur.home.protocol.MatterDeviceType
import com.vayunmathur.home.protocol.OccupancyAttribute
import com.vayunmathur.home.protocol.OnOffAttribute
import com.vayunmathur.home.protocol.OnOffCommand
import com.vayunmathur.home.protocol.RoomDto
import com.vayunmathur.home.protocol.TemperatureAttribute
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * Deterministic, 100% offline loopback TCP Matter hub implementing the real
 * `:home:protocol` wire contract on `127.0.0.1:<ephemeral-port>`.
 *
 * Lets instrumented E2E tests exercise the real `MainActivity` ->
 * `HomeViewModel` -> `Networking` -> `HubConnection` TCP stack against seeded
 * or empty hub snapshots without any external network or physical hub.
 */
internal class LoopbackMatterHub(
    initialSnapshot: HubSnapshotDto,
    private val refuseReason: String? = null,
) : Closeable {
    private val serverSocket = ServerSocket(0, BACKLOG, InetAddress.getByName(LOOPBACK))
    private val closed = AtomicBoolean(false)
    private val snapshotRef = AtomicReference(initialSnapshot)
    private val nextCommissionedNodeId = AtomicLong(FIRST_NEW_NODE_ID)
    private val activeClients = CopyOnWriteArrayList<ClientSession>()
    private val failNextCommandDetail = AtomicReference<String?>(null)

    val receivedCommands = CopyOnWriteArrayList<HomeMessage.InvokeCommand>()
    val receivedRenames = CopyOnWriteArrayList<HomeMessage.RenameDevice>()
    val receivedRemovals = CopyOnWriteArrayList<HomeMessage.RemoveDevice>()
    val receivedShares = CopyOnWriteArrayList<HomeMessage.OpenCommissioningWindow>()
    val receivedPayloadCommissions = CopyOnWriteArrayList<HomeMessage.CommissionByPayload>()
    val receivedNodeCommissions = CopyOnWriteArrayList<HomeMessage.CommissionDevice>()

    val port: Int get() = serverSocket.localPort

    fun rememberedHub(): RememberedHub {
        val snap = snapshotRef.get()
        return RememberedHub(hubId = snap.hubId, name = snap.hubName, host = LOOPBACK, port = port)
    }

    fun failNextCommand(detail: String) {
        failNextCommandDetail.set(detail)
    }

    fun pushStateChanged(attribute: AttributeDto) {
        snapshotRef.updateAndGet { current ->
            val filtered =
                current.attributes.filterNot {
                    it.nodeId == attribute.nodeId &&
                        it.endpointId == attribute.endpointId &&
                        it.clusterId == attribute.clusterId &&
                        it.attributeId == attribute.attributeId
                }
            current.copy(attributes = filtered + attribute)
        }
        broadcast(HomeMessage.StateChanged(attribute))
    }

    private val acceptThread =
        thread(isDaemon = true, name = "LoopbackMatterHub-accept") {
            while (!closed.get() && !serverSocket.isClosed) {
                val socket =
                    try {
                        serverSocket.accept()
                    } catch (_: IOException) {
                        break
                    }
                val session = ClientSession(socket)
                activeClients.add(session)
                thread(isDaemon = true, name = "LoopbackMatterHub-client") {
                    try {
                        serveClient(session)
                    } finally {
                        activeClients.remove(session)
                        session.close()
                    }
                }
            }
        }

    private fun serveClient(session: ClientSession) {
        val input = DataInputStream(session.socket.getInputStream().buffered())
        while (!closed.get() && !session.socket.isClosed) {
            val body =
                try {
                    HomeFraming.read({ input.readInt() }, { input.readFully(it) })
                } catch (_: IOException) {
                    null
                } ?: break
            val message = HomeCodec.decode(body) ?: continue
            if (!handleMessage(session, message)) break
        }
    }

    private fun handleMessage(
        session: ClientSession,
        message: HomeMessage,
    ): Boolean {
        when (message) {
            is HomeMessage.Hello -> return handleHello(session, message)
            is HomeMessage.RequestSnapshot -> session.send(HomeMessage.Snapshot(snapshotRef.get()))
            is HomeMessage.InvokeCommand -> handleCommand(session, message)
            is HomeMessage.RenameDevice -> handleRename(session, message)
            is HomeMessage.RemoveDevice -> handleRemove(session, message)
            is HomeMessage.OpenCommissioningWindow -> handleShare(session, message)
            is HomeMessage.CommissionByPayload -> handleCommissionByPayload(session, message)
            is HomeMessage.CommissionDevice -> handleCommissionDevice(session, message)
            is HomeMessage.Ping -> session.send(HomeMessage.Pong(message.nonce))
            is HomeMessage.Bye -> return false
            else -> Unit
        }
        return true
    }

    private fun handleHello(
        session: ClientSession,
        hello: HomeMessage.Hello,
    ): Boolean {
        val reason = refuseReason
        if (reason != null) {
            session.send(HomeMessage.Refused(reason))
            return false
        }
        if (hello.protocolVersion != HomeContract.PROTOCOL_VERSION) {
            session.send(HomeMessage.Refused("Protocol mismatch"))
            return false
        }
        val snap = snapshotRef.get()
        session.send(
            HomeMessage.HelloAck(
                protocolVersion = HomeContract.PROTOCOL_VERSION,
                hubId = snap.hubId,
                hubName = snap.hubName,
                capabilities = ALL_CAPABILITIES,
            ),
        )
        session.send(HomeMessage.Snapshot(snap))
        return true
    }

    private fun handleCommand(
        session: ClientSession,
        cmd: HomeMessage.InvokeCommand,
    ) {
        receivedCommands.add(cmd)
        val failure = failNextCommandDetail.getAndSet(null)
        if (failure != null) {
            session.send(HomeMessage.CommandResult(cmd.requestId, success = false, detail = failure))
            return
        }
        val updated = applyCommandAttribute(cmd)
        session.send(HomeMessage.CommandResult(cmd.requestId, success = true))
        if (updated != null) {
            pushStateChanged(updated)
        }
    }

    private fun applyCommandAttribute(cmd: HomeMessage.InvokeCommand): AttributeDto? =
        when (cmd.clusterId) {
            ClusterId.ON_OFF -> {
                val value =
                    when (cmd.commandId) {
                        OnOffCommand.ON -> "true"
                        OnOffCommand.OFF -> "false"
                        else -> "true"
                    }
                AttributeDto(cmd.nodeId, cmd.endpointId, ClusterId.ON_OFF, OnOffAttribute.ON_OFF, value)
            }
            ClusterId.LEVEL_CONTROL -> {
                val level = cmd.args[LevelCommand.ARG_LEVEL] ?: "128"
                AttributeDto(cmd.nodeId, cmd.endpointId, ClusterId.LEVEL_CONTROL, LevelAttribute.CURRENT_LEVEL, level)
            }
            ClusterId.COLOR_CONTROL -> {
                val mireds = cmd.args[ColorCommand.ARG_COLOR_TEMP_MIREDS] ?: "320"
                AttributeDto(
                    cmd.nodeId,
                    cmd.endpointId,
                    ClusterId.COLOR_CONTROL,
                    ColorAttribute.COLOR_TEMPERATURE_MIREDS,
                    mireds,
                )
            }
            ClusterId.DOOR_LOCK -> {
                val state = if (cmd.commandId == DoorLockCommand.LOCK) "1" else "2"
                AttributeDto(cmd.nodeId, cmd.endpointId, ClusterId.DOOR_LOCK, DoorLockAttribute.LOCK_STATE, state)
            }
            else -> null
        }

    private fun handleRename(
        session: ClientSession,
        rename: HomeMessage.RenameDevice,
    ) {
        receivedRenames.add(rename)
        val next =
            snapshotRef.updateAndGet { current ->
                current.copy(
                    devices =
                        current.devices.map { dev ->
                            if (dev.nodeId == rename.nodeId) dev.copy(name = rename.name) else dev
                        },
                )
            }
        session.send(HomeMessage.CommandResult(rename.requestId, success = true))
        broadcast(HomeMessage.Snapshot(next))
    }

    private fun handleRemove(
        session: ClientSession,
        remove: HomeMessage.RemoveDevice,
    ) {
        receivedRemovals.add(remove)
        val next =
            snapshotRef.updateAndGet { current ->
                current.copy(
                    devices = current.devices.filterNot { it.nodeId == remove.nodeId },
                    attributes = current.attributes.filterNot { it.nodeId == remove.nodeId },
                )
            }
        session.send(HomeMessage.CommandResult(remove.requestId, success = true))
        broadcast(HomeMessage.Snapshot(next))
    }

    private fun handleShare(
        session: ClientSession,
        share: HomeMessage.OpenCommissioningWindow,
    ) {
        receivedShares.add(share)
        session.send(
            HomeMessage.CommissioningWindowResult(
                requestId = share.requestId,
                success = true,
                manualCode = SHARE_MANUAL_CODE,
                qrCode = SHARE_QR_CODE,
            ),
        )
    }

    private fun handleCommissionByPayload(
        session: ClientSession,
        req: HomeMessage.CommissionByPayload,
    ) {
        receivedPayloadCommissions.add(req)
        val newNodeId = nextCommissionedNodeId.getAndIncrement()
        val deviceName = req.name.ifBlank { DEFAULT_COMMISSIONED_NAME }
        val newDevice =
            DeviceDto(
                nodeId = newNodeId,
                name = deviceName,
                roomId = req.roomId,
                endpoints = listOf(EndpointDto(1, listOf(ClusterId.ON_OFF))),
                reachable = true,
                commissioningState = CommissioningState.OPERATIONAL.name,
                deviceType = MatterDeviceType.ON_OFF_LIGHT,
            )
        val newAttr = AttributeDto(newNodeId, 1, ClusterId.ON_OFF, OnOffAttribute.ON_OFF, "false")
        val next =
            snapshotRef.updateAndGet { current ->
                current.copy(devices = current.devices + newDevice, attributes = current.attributes + newAttr)
            }
        session.send(HomeMessage.CommissionResult(req.requestId, success = true, nodeId = newNodeId))
        broadcast(HomeMessage.Snapshot(next))
    }

    private fun handleCommissionDevice(
        session: ClientSession,
        req: HomeMessage.CommissionDevice,
    ) {
        receivedNodeCommissions.add(req)
        val next =
            snapshotRef.updateAndGet { current ->
                current.copy(
                    devices =
                        current.devices.map { dev ->
                            if (dev.nodeId == req.nodeId) {
                                dev.copy(commissioningState = CommissioningState.OPERATIONAL.name)
                            } else {
                                dev
                            }
                        },
                )
            }
        session.send(HomeMessage.CommissionResult(req.requestId, success = true, nodeId = req.nodeId))
        broadcast(HomeMessage.Snapshot(next))
    }

    private fun broadcast(message: HomeMessage) {
        for (client in activeClients) {
            client.send(message)
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { serverSocket.close() }
        for (client in activeClients) {
            client.close()
        }
        activeClients.clear()
        runCatching { acceptThread.join(JOIN_TIMEOUT_MS) }
    }

    private class ClientSession(
        val socket: Socket,
    ) : Closeable {
        private val outLock = Any()
        private val output = DataOutputStream(socket.getOutputStream())

        fun send(message: HomeMessage) {
            synchronized(outLock) {
                if (socket.isClosed) return
                runCatching {
                    output.write(HomeFraming.encode(HomeCodec.encode(message)))
                    output.flush()
                }
            }
        }

        override fun close() {
            runCatching { socket.close() }
        }
    }

    companion object {
        const val LOOPBACK = "127.0.0.1"
        private const val BACKLOG = 10
        private const val JOIN_TIMEOUT_MS = 2_000L
        private const val FIRST_NEW_NODE_ID = 200L

        const val NODE_LIVING_LAMP = 101L
        const val NODE_CLIMATE_SENSOR = 102L
        const val NODE_KITCHEN_PLUG = 103L
        const val NODE_HALLWAY_SENSOR = 104L
        const val NODE_PORCH_LOCK = 105L

        const val SHARE_MANUAL_CODE = "3497-011-2332"
        const val SHARE_QR_CODE = "MT:Y.K9042C00KA0648G00"
        const val DEFAULT_COMMISSIONED_NAME = "New Matter Light"

        private val ALL_CAPABILITIES =
            listOf(
                HubCapability.ON_OFF,
                HubCapability.LEVEL,
                HubCapability.COLOR,
                HubCapability.SENSORS,
                HubCapability.DOOR_LOCK,
                HubCapability.REGISTRY_EDIT,
                HubCapability.SUBSCRIPTIONS,
            )

        /** Deterministic empty hub snapshot (0 rooms, 0 devices, inactive Thread). */
        fun emptySnapshot(
            hubId: String = "hub-e2e-empty",
            hubName: String = "Empty Lab Hub",
        ): HubSnapshotDto =
            HubSnapshotDto(
                hubId = hubId,
                hubName = hubName,
                hubInfo =
                    HubInfoDto(
                        firmwareVersion = "1.4.2",
                        wifiSsid = "LabWiFi",
                        threadActive = false,
                    ),
            )

        /**
         * Deterministic seeded hub snapshot covering rooms, unassigned devices,
         * OnOff/Level/Color light, DoorLock, Temperature/Humidity/Occupancy
         * sensor, unreachable plug, and uncommissioned discovered device.
         */
        fun seededSnapshot(
            hubId: String = "hub-e2e-seeded",
            hubName: String = "Seeded Home Hub",
        ): HubSnapshotDto =
            HubSnapshotDto(
                hubId = hubId,
                hubName = hubName,
                rooms =
                    listOf(
                        RoomDto(id = "r-living", name = "Living Room"),
                        RoomDto(id = "r-kitchen", name = "Kitchen"),
                    ),
                devices =
                    listOf(
                        DeviceDto(
                            nodeId = NODE_LIVING_LAMP,
                            name = "Living Lamp",
                            roomId = "r-living",
                            endpoints =
                                listOf(
                                    EndpointDto(
                                        1,
                                        listOf(
                                            ClusterId.ON_OFF,
                                            ClusterId.LEVEL_CONTROL,
                                            ClusterId.COLOR_CONTROL,
                                        ),
                                    ),
                                ),
                            reachable = true,
                            commissioningState = CommissioningState.OPERATIONAL.name,
                            vendorId = 65521,
                            productId = 32769,
                            deviceType = MatterDeviceType.COLOR_TEMP_LIGHT,
                        ),
                        DeviceDto(
                            nodeId = NODE_CLIMATE_SENSOR,
                            name = "Climate Sensor",
                            roomId = "r-living",
                            endpoints =
                                listOf(
                                    EndpointDto(
                                        1,
                                        listOf(
                                            ClusterId.TEMPERATURE_MEASUREMENT,
                                            ClusterId.RELATIVE_HUMIDITY,
                                            ClusterId.OCCUPANCY_SENSING,
                                        ),
                                    ),
                                ),
                            reachable = true,
                            commissioningState = CommissioningState.OPERATIONAL.name,
                            deviceType = MatterDeviceType.TEMPERATURE_SENSOR,
                        ),
                        DeviceDto(
                            nodeId = NODE_KITCHEN_PLUG,
                            name = "Kitchen Plug",
                            roomId = "r-kitchen",
                            endpoints = listOf(EndpointDto(1, listOf(ClusterId.ON_OFF))),
                            reachable = false,
                            commissioningState = CommissioningState.OPERATIONAL.name,
                            deviceType = MatterDeviceType.ON_OFF_PLUG,
                        ),
                        DeviceDto(
                            nodeId = NODE_HALLWAY_SENSOR,
                            name = "Hallway Sensor",
                            roomId = "r-kitchen",
                            endpoints = emptyList(),
                            reachable = true,
                            commissioningState = CommissioningState.DISCOVERED.name,
                            deviceType = MatterDeviceType.CONTACT_SENSOR,
                        ),
                        DeviceDto(
                            nodeId = NODE_PORCH_LOCK,
                            name = "Porch Lock",
                            roomId = null,
                            endpoints = listOf(EndpointDto(1, listOf(ClusterId.DOOR_LOCK))),
                            reachable = true,
                            commissioningState = CommissioningState.OPERATIONAL.name,
                            deviceType = MatterDeviceType.DOOR_LOCK,
                        ),
                    ),
                attributes =
                    listOf(
                        AttributeDto(NODE_LIVING_LAMP, 1, ClusterId.ON_OFF, OnOffAttribute.ON_OFF, "false"),
                        AttributeDto(
                            NODE_LIVING_LAMP,
                            1,
                            ClusterId.LEVEL_CONTROL,
                            LevelAttribute.CURRENT_LEVEL,
                            "128",
                        ),
                        AttributeDto(
                            NODE_LIVING_LAMP,
                            1,
                            ClusterId.COLOR_CONTROL,
                            ColorAttribute.COLOR_TEMPERATURE_MIREDS,
                            "320",
                        ),
                        AttributeDto(
                            NODE_CLIMATE_SENSOR,
                            1,
                            ClusterId.TEMPERATURE_MEASUREMENT,
                            TemperatureAttribute.MEASURED_VALUE,
                            "2150",
                        ),
                        AttributeDto(
                            NODE_CLIMATE_SENSOR,
                            1,
                            ClusterId.RELATIVE_HUMIDITY,
                            HumidityAttribute.MEASURED_VALUE,
                            "4800",
                        ),
                        AttributeDto(
                            NODE_CLIMATE_SENSOR,
                            1,
                            ClusterId.OCCUPANCY_SENSING,
                            OccupancyAttribute.OCCUPANCY,
                            "1",
                        ),
                        AttributeDto(NODE_KITCHEN_PLUG, 1, ClusterId.ON_OFF, OnOffAttribute.ON_OFF, "true"),
                        AttributeDto(NODE_PORCH_LOCK, 1, ClusterId.DOOR_LOCK, DoorLockAttribute.LOCK_STATE, "1"),
                    ),
                hubInfo =
                    HubInfoDto(
                        firmwareVersion = "1.4.2",
                        wifiSsid = "LabWiFi",
                        threadActive = true,
                        threadChannel = 15,
                        threadNetworkName = "HomeThread",
                    ),
            )
    }
}
