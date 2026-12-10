package com.vayunmathur.home.protocol

import kotlinx.coroutines.CancellationException
import java.io.EOFException
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Wire round-trips for the Home LAN and BLE provisioning protocols. */
class HomeProtocolTest {
    @Test
    fun helloRoundTrips() {
        val message = HomeMessage.Hello(HomeContract.PROTOCOL_VERSION, "Pixel 9")
        val encoded = HomeCodec.encode(message)
        assertTrue(encoded.decodeToString().contains("\"type\":\"hello\""))
        val decoded = HomeCodec.decode(encoded)
        assertEquals(message, decoded)
    }

    @Test
    fun snapshotWithHubInfoRoundTrips() {
        val snapshot =
            HubSnapshotDto(
                hubId = "hub-rw612-01",
                hubName = "Living Room Hub",
                rooms = listOf(RoomDto("living-room", "Living room")),
                devices =
                    listOf(
                        DeviceDto(
                            nodeId = 1001L,
                            name = "Desk Lamp",
                            roomId = "living-room",
                            endpoints =
                                listOf(
                                    EndpointDto(
                                        1,
                                        listOf(ClusterId.ON_OFF, ClusterId.LEVEL_CONTROL, ClusterId.COLOR_CONTROL),
                                    ),
                                ),
                            deviceType = MatterDeviceType.COLOR_TEMP_LIGHT,
                        ),
                    ),
                attributes =
                    listOf(
                        AttributeDto(1001L, 1, ClusterId.ON_OFF, OnOffAttribute.ON_OFF, "true"),
                        AttributeDto(1001L, 1, ClusterId.LEVEL_CONTROL, LevelAttribute.CURRENT_LEVEL, "128"),
                        AttributeDto(1001L, 1, ClusterId.COLOR_CONTROL, ColorAttribute.COLOR_TEMPERATURE_MIREDS, "320"),
                    ),
                hubInfo =
                    HubInfoDto(
                        firmwareVersion = "0.1.0",
                        wifiSsid = "HomeWiFi",
                        threadActive = true,
                        threadChannel = 15,
                        threadNetworkName = "MA-Thread",
                    ),
            )
        val message = HomeMessage.Snapshot(snapshot)
        assertEquals(message, HomeCodec.decode(HomeCodec.encode(message)))
    }

    @Test
    fun commandAndRegistryMessagesRoundTrip() {
        val messages =
            listOf(
                HomeMessage.InvokeCommand(
                    requestId = 7L,
                    nodeId = 1001L,
                    endpointId = 1,
                    clusterId = ClusterId.LEVEL_CONTROL,
                    commandId = LevelCommand.MOVE_TO_LEVEL,
                    args = mapOf(LevelCommand.ARG_LEVEL to "200"),
                ),
                HomeMessage.CommissionDevice(requestId = 9L, nodeId = 1_003_840L, setupCode = "34970112332"),
                HomeMessage.CommissionByPayload(
                    requestId = 10L,
                    payload = "MT:Y.K9042C00KA0648G00",
                    wifiSsid = "HomeWiFi",
                    wifiPsk = "secret-pass",
                    name = "Porch Light",
                    roomId = "porch",
                ),
                HomeMessage.CommissionResult(requestId = 10L, success = true, detail = "Paired", nodeId = 1002L),
                HomeMessage.RenameDevice(requestId = 11L, nodeId = 1002L, name = "Front Porch"),
                HomeMessage.AssignRoom(requestId = 12L, nodeId = 1002L, roomId = "porch"),
                HomeMessage.RemoveDevice(requestId = 13L, nodeId = 1002L),
                HomeMessage.UpsertRoom(requestId = 14L, room = RoomDto("porch", "Porch")),
                HomeMessage.DeleteRoom(requestId = 15L, roomId = "porch"),
                HomeMessage.OpenCommissioningWindow(requestId = 16L, nodeId = 1001L),
                HomeMessage.CommissioningWindowResult(
                    requestId = 16L,
                    success = true,
                    manualCode = "34970112332",
                    qrCode = "MT:Y.K9042C00KA0648G00",
                ),
                HomeMessage.RenameHub(requestId = 17L, hubName = "Main Hub"),
            )
        messages.forEach { message ->
            assertEquals(message, HomeCodec.decode(HomeCodec.encode(message)))
        }
    }

    @Test
    fun bleProvisionPayloadsRoundTrip() {
        val info = HubBleInfo(hubId = "hub-a1b2", hubName = "Matter Hub", firmwareVersion = "0.1.0")
        assertEquals(info, HubBleCodec.decodeInfo(HubBleCodec.encodeInfo(info)))

        val provision = HubWifiProvision(ssid = "HomeWiFi", psk = "hunter2", hubName = "Hallway Hub")
        assertEquals(provision, HubBleCodec.decodeProvision(HubBleCodec.encodeProvision(provision)))

        val status =
            HubProvisionStatus(
                state = HubBleContract.STATE_CONNECTED,
                hubId = "hub-a1b2",
                ip = "192.168.1.42",
                port = HomeContract.DEFAULT_PORT,
            )
        assertEquals(status, HubBleCodec.decodeStatus(HubBleCodec.encodeStatus(status)))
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
        assertTrue(HubBleCodec.decodeInfo(byteArrayOf(1, 2, 3)) == null)
        assertTrue(HubBleCodec.decodeProvision(byteArrayOf(1, 2, 3)) == null)
        assertTrue(HubBleCodec.decodeStatus(byteArrayOf(1, 2, 3)) == null)
    }

    @Test
    fun serviceTypeIsTheSharedConstant() {
        assertEquals("_ma-home._tcp", HomeContract.SERVICE_TYPE)
        assertEquals("ht", HomeContract.TXT_HUB_TYPE)
        assertEquals("hw", HomeContract.HUB_TYPE_HARDWARE)
    }

    @Test
    fun framingRejectsEmptyAndOversizedFrames() {
        assertFailsWith<IllegalArgumentException> { HomeFraming.encode(ByteArray(0)) }
        assertFailsWith<IllegalArgumentException> { HomeFraming.encode(ByteArray(HomeFraming.MAX_FRAME_BYTES + 1)) }
        assertFailsWith<IllegalArgumentException> { HomeFraming.read(readInt = { 0 }, readFully = {}) }
        assertFailsWith<IllegalArgumentException> { HomeFraming.read(readInt = { -4 }, readFully = {}) }
        assertFailsWith<IllegalArgumentException> {
            HomeFraming.read(readInt = { HomeFraming.MAX_FRAME_BYTES + 1 }, readFully = {})
        }
    }

    @Test
    fun framingReturnsNullOnEofAndPropagatesIoAndCancellation() {
        assertNull(HomeFraming.read(readInt = { throw EOFException("eof") }, readFully = {}))
        assertFailsWith<IOException> {
            HomeFraming.read(readInt = { throw IOException("timeout") }, readFully = {})
        }
        assertFailsWith<CancellationException> {
            HomeFraming.read(readInt = { throw CancellationException("cancelled") }, readFully = {})
        }
    }

    @Test
    fun hubInstanceNamesAreTaggedAndNumberedOnRetry() {
        assertEquals("Matter Hub (MA Home)", HomeContract.hubInstanceName("Matter Hub", 1))
        assertEquals("Matter Hub (MA Home 2)", HomeContract.hubInstanceName("Matter Hub", 2))
        assertEquals(
            "Matter Hub (MA Home ${HomeContract.MAX_INSTANCE_ATTEMPTS})",
            HomeContract.hubInstanceName("Matter Hub", HomeContract.MAX_INSTANCE_ATTEMPTS),
        )
    }
}
