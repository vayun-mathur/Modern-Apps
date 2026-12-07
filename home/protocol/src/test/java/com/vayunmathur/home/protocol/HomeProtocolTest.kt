package com.vayunmathur.home.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Wire round-trips for the Home LAN protocol. Fixtures are fixed constants. */
class HomeProtocolTest {
    @Test
    fun helloRoundTrips() {
        val message = HomeMessage.Hello(HomeContract.PROTOCOL_VERSION, "Pixel 9")
        val decoded = HomeCodec.decode(HomeCodec.encode(message))
        assertEquals(message, decoded)
    }

    @Test
    fun snapshotRoundTrips() {
        val snapshot =
            HubSnapshotDto(
                hubId = "hub-100001",
                hubName = "TV Hub",
                rooms = listOf(RoomDto("living-room", "Living room")),
                devices =
                    listOf(
                        DeviceDto(
                            nodeId = 1L,
                            name = "This TV",
                            roomId = "living-room",
                            endpoints = listOf(EndpointDto(1, listOf(ClusterId.ON_OFF, ClusterId.LEVEL_CONTROL))),
                        ),
                    ),
                attributes =
                    listOf(
                        AttributeDto(1L, 1, ClusterId.ON_OFF, OnOffAttribute.ON_OFF, "true"),
                        AttributeDto(1L, 1, ClusterId.LEVEL_CONTROL, LevelAttribute.CURRENT_LEVEL, "128"),
                    ),
            )
        val message = HomeMessage.Snapshot(snapshot)
        val decoded = HomeCodec.decode(HomeCodec.encode(message))
        assertEquals(message, decoded)
    }

    @Test
    fun matterDeviceSnapshotRoundTrips() {
        val snapshot =
            HubSnapshotDto(
                hubId = "hub-100001",
                hubName = "TV Hub",
                devices =
                    listOf(
                        DeviceDto(
                            nodeId = 1_003_840L,
                            name = "Matter device",
                            endpoints = emptyList(),
                            reachable = true,
                            backend = "MATTER_NODE",
                            commissioningState = "DISCOVERED",
                            vendorId = 0xFFF1,
                            productId = 0x8000,
                            deviceType = 256,
                        ),
                    ),
            )
        val decoded = HomeCodec.decode(HomeCodec.encode(HomeMessage.Snapshot(snapshot)))
        assertEquals(HomeMessage.Snapshot(snapshot), decoded)
    }

    @Test
    fun commandRoundTrips() {
        val message =
            HomeMessage.InvokeCommand(
                requestId = 7L,
                nodeId = 1L,
                endpointId = 1,
                clusterId = ClusterId.LEVEL_CONTROL,
                commandId = LevelCommand.MOVE_TO_LEVEL,
                args = mapOf(LevelCommand.ARG_LEVEL to "200"),
            )
        val decoded = HomeCodec.decode(HomeCodec.encode(message))
        assertEquals(message, decoded)
    }

    @Test
    fun commissionMessagesRoundTrip() {
        val request =
            HomeMessage.CommissionDevice(
                requestId = 9L,
                nodeId = 1_003_840L,
                setupCode = "34970112332",
            )
        assertEquals(request, HomeCodec.decode(HomeCodec.encode(request)))
        val result = HomeMessage.CommissionResult(requestId = 9L, success = false, detail = "No route.")
        assertEquals(result, HomeCodec.decode(HomeCodec.encode(result)))
    }

    @Test
    fun framingRoundTrips() {
        val body = HomeCodec.encode(HomeMessage.Ping(42L))
        val frame = HomeFraming.encode(body)
        var offset = 0
        val read =
            HomeFraming.read(
                readInt = {
                    val value =
                        ((frame[offset].toInt() and 0xFF) shl 24) or
                            ((frame[offset + 1].toInt() and 0xFF) shl 16) or
                            ((frame[offset + 2].toInt() and 0xFF) shl 8) or
                            (frame[offset + 3].toInt() and 0xFF)
                    offset += 4
                    value
                },
                readFully = { target -> frame.copyInto(target, 0, offset, offset + target.size) },
            )
        assertNotNull(read)
        assertEquals(HomeMessage.Ping(42L), HomeCodec.decode(read))
    }

    @Test
    fun unknownBytesDecodeToNull() {
        assertTrue(HomeCodec.decode(byteArrayOf(1, 2, 3)) == null)
    }

    @Test
    fun serviceTypeIsTheSharedConstantBothRolesUse() {
        // Advertise and discover both read this one constant; pin its wire value
        // so an edit here is a deliberate protocol change, not silent drift.
        assertEquals("_ma-home._tcp", HomeContract.SERVICE_TYPE)
        assertTrue(HomeContract.SERVICE_TYPE.startsWith("_"))
        assertTrue(HomeContract.SERVICE_TYPE.endsWith("._tcp"))
    }

    @Test
    fun hubInstanceNamesAreTaggedAndNumberedOnRetry() {
        assertEquals("TV Hub (MA Home)", HomeContract.hubInstanceName("TV Hub", 1))
        assertEquals("TV Hub (MA Home 2)", HomeContract.hubInstanceName("TV Hub", 2))
        assertEquals(
            "TV Hub (MA Home ${HomeContract.MAX_INSTANCE_ATTEMPTS})",
            HomeContract.hubInstanceName("TV Hub", HomeContract.MAX_INSTANCE_ATTEMPTS),
        )
    }
}
