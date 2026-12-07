package com.vayunmathur.home.data

import android.content.Context
import com.vayunmathur.home.domain.CommissioningState
import com.vayunmathur.home.domain.DeviceBackend
import com.vayunmathur.home.domain.HubAttributeState
import com.vayunmathur.home.domain.HubDeviceState
import com.vayunmathur.home.domain.HubRoom
import com.vayunmathur.home.domain.HubState
import com.vayunmathur.library.room.RoomRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * The hub's persisted registry: rooms, devices and attribute values.
 *
 * The single database owner for :home (RoomRepository subclass; no call
 * site builds a database). The hub controller writes through here and the
 * TV UI reads the same flows a phone snapshot is built from.
 */
class HomeRepository private constructor(
    context: Context,
) : RoomRepository<HomeDatabase>(context, HomeDatabase::class, DB_NAME, migrations = HomeDatabase.migrations) {
    /** The whole home as one stream: rooms + devices + attributes joined. */
    val state: Flow<HubState> =
        combine(
            db.roomDao().getAllFlow(),
            db.deviceDao().getAllFlow(),
            db.attributeDao().getAllFlow(),
        ) { rooms, devices, attributes ->
            HubState(
                rooms = rooms.map { HubRoom(it.id, it.name) },
                devices =
                    devices.map { row ->
                        HubDeviceState(
                            nodeId = row.nodeId,
                            name = row.name,
                            roomId = row.roomId,
                            reachable = row.reachable,
                            backend =
                                runCatching { DeviceBackend.valueOf(row.backend) }
                                    .getOrDefault(DeviceBackend.HUB_STATE),
                            endpoints = parseEndpoints(row.endpointsJson),
                            fabricId = row.fabricId,
                            vendorId = row.vendorId,
                            productId = row.productId,
                            deviceType = row.deviceType,
                            commissioningState =
                                runCatching { CommissioningState.valueOf(row.commissioningState) }
                                    .getOrDefault(CommissioningState.OPERATIONAL),
                        )
                    },
                attributes =
                    attributes.map {
                        HubAttributeState(it.nodeId, it.endpointId, it.clusterId, it.attributeId, it.value)
                    },
            )
        }

    suspend fun upsertRoom(room: HubRoom) = db.roomDao().upsert(HubRoomRow(room.id, room.name))

    suspend fun upsertDevice(device: HubDeviceState) =
        db.deviceDao().upsert(
            HubDeviceRow(
                nodeId = device.nodeId,
                name = device.name,
                roomId = device.roomId,
                backend = device.backend.name,
                endpointsJson = HomeConverters().fromEndpoints(device.endpoints),
                reachable = device.reachable,
                fabricId = device.fabricId,
                vendorId = device.vendorId,
                productId = device.productId,
                deviceType = device.deviceType,
                commissioningState = device.commissioningState.name,
            ),
        )

    suspend fun upsertAttribute(attribute: HubAttributeState) =
        db.attributeDao().upsert(
            HubAttributeRow(
                attribute.nodeId,
                attribute.endpointId,
                attribute.clusterId,
                attribute.attributeId,
                attribute.value,
            ),
        )

    /** Constants and factories for this type. */
    companion object {
        @Volatile
        private var instance: HomeRepository? = null

        fun get(context: Context): HomeRepository =
            instance ?: synchronized(this) {
                instance ?: HomeRepository(context.applicationContext).also { instance = it }
            }
    }
}

/** Parses an endpoints JSON column; malformed input reads as no endpoints. */
private fun parseEndpoints(json: String): Map<Int, List<Int>> = HomeConverters().toEndpoints(json)
