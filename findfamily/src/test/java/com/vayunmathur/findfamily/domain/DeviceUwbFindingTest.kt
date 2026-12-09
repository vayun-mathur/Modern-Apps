package com.vayunmathur.findfamily.domain

import com.vayunmathur.library.wearlink.findfamily.WearDeviceUwbKind
import com.vayunmathur.library.wearlink.findfamily.WearDeviceUwbMessage
import com.vayunmathur.library.wearlink.findfamily.WearFindFamilyProtocol
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.encodeToString

class DeviceUwbFindingTest {

    @Test
    fun sessionParamsRoundTripOverConduitType() {
        val request = WearDeviceUwbMessage(
            kind = WearDeviceUwbKind.FIND_REQUEST,
            sessionId = 42,
            channel = 9,
            preamble = 10,
            sessionKeyB64 = "a2V5",
            localAddressB64 = "AQI=",
            requestedAtMillis = 1_000L,
        )
        val json = WearFindFamilyProtocol.json.encodeToString(request)
        assertEquals(request, WearFindFamilyProtocol.json.decodeFromString<WearDeviceUwbMessage>(json))
        val accept = request.copy(kind = WearDeviceUwbKind.FIND_ACCEPT, localAddressB64 = "AwQ=")
        assertEquals(
            accept,
            WearFindFamilyProtocol.json.decodeFromString<WearDeviceUwbMessage>(WearFindFamilyProtocol.json.encodeToString(accept)),
        )
    }

    @Test
    fun unavailablePairDegradesHonestly() {
        val state = DeviceUwbSmoothing.state(emptyList(), nowMillis = 10_000L, available = false)
        assertEquals(DeviceUwbState.Unavailable, state)
    }

    @Test
    fun searchingUntilFirstDistance() {
        assertEquals(
            DeviceUwbState.Searching,
            DeviceUwbSmoothing.state(emptyList(), nowMillis = 10_000L, available = true),
        )
    }

    @Test
    fun smoothingUsesMedianAndDropsNulls() {
        val samples = listOf(
            DeviceUwbSample(10.0, null, 1_000L),
            DeviceUwbSample(null, 20.0, 2_000L),
            DeviceUwbSample(2.0, null, 3_000L),
            DeviceUwbSample(3.0, 15.0, 4_000L),
        )
        assertEquals(3.0, DeviceUwbSmoothing.smoothedDistance(samples))
        val state = DeviceUwbSmoothing.state(samples, nowMillis = 4_500L, available = true) as DeviceUwbState.Ranging
        assertEquals(3.0, state.distanceMeters)
        assertEquals(15.0, state.azimuthDeg)
        assertFalse(state.stale)
    }

    @Test
    fun staleAfterFiveSecondsWithoutSample() {
        val samples = listOf(DeviceUwbSample(2.0, null, 1_000L))
        val state = DeviceUwbSmoothing.state(
            samples,
            nowMillis = 1_000L + DeviceUwbSmoothing.STALE_AFTER_MS + 1L,
            available = true,
        ) as DeviceUwbState.Ranging
        assertTrue(state.stale)
    }

    @Test
    fun distanceOnlyWhenAzimuthAbsent() {
        val samples = listOf(DeviceUwbSample(1.5, null, 5_000L))
        val state = DeviceUwbSmoothing.state(samples, nowMillis = 5_500L, available = true) as DeviceUwbState.Ranging
        assertEquals(1.5, state.distanceMeters)
        assertEquals(null, state.azimuthDeg)
    }

    @Test
    fun peerDisconnectedMarksRangingStaleImmediately() {
        val samples = listOf(
            DeviceUwbSample(2.0, 15.0, 5_000L),
            DeviceUwbSample(null, null, 5_200L, peerDisconnected = true),
        )
        val state = DeviceUwbSmoothing.state(samples, nowMillis = 5_300L, available = true) as DeviceUwbState.Ranging
        assertEquals(2.0, state.distanceMeters)
        assertTrue(state.stale)

        // Disconnected before any distance stays Searching rather than fabricating distance.
        val beforeFix = listOf(DeviceUwbSample(null, null, 5_200L, peerDisconnected = true))
        assertEquals(DeviceUwbState.Searching, DeviceUwbSmoothing.state(beforeFix, nowMillis = 5_300L, available = true))
    }
}
