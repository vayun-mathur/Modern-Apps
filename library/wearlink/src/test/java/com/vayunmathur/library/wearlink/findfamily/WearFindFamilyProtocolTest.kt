package com.vayunmathur.library.wearlink.findfamily

import kotlin.io.encoding.Base64
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.encodeToString

class WearFindFamilyProtocolTest {

    private val now = 1_700_000_000_000L

    @Test
    fun ringFreshnessToleratesBoundedSenderAheadSkew() {
        // Exact now and past up to TTL are fresh.
        assertTrue(wearRingIsFresh(WearRingRequest(WearDeviceKind.WATCH, now), now))
        assertTrue(wearRingIsFresh(WearRingRequest(WearDeviceKind.WATCH, now - WearFindFamilyProtocol.RING_TTL_MS), now))
        assertFalse(wearRingIsFresh(WearRingRequest(WearDeviceKind.WATCH, now - WearFindFamilyProtocol.RING_TTL_MS - 1L), now))

        // Sender clock slightly ahead (up to MAX_CLOCK_SKEW_MS = 30s) is accepted.
        assertTrue(wearRingIsFresh(WearRingRequest(WearDeviceKind.PHONE, now + 1L), now))
        assertTrue(wearRingIsFresh(WearRingRequest(WearDeviceKind.PHONE, now + 5_000L), now))
        assertTrue(wearRingIsFresh(WearRingRequest(WearDeviceKind.PHONE, now + WearFindFamilyProtocol.MAX_CLOCK_SKEW_MS), now))

        // Excessive future skew or zero timestamp is rejected.
        assertFalse(wearRingIsFresh(WearRingRequest(WearDeviceKind.PHONE, now + WearFindFamilyProtocol.MAX_CLOCK_SKEW_MS + 1L), now))
        assertFalse(wearRingIsFresh(WearRingRequest(WearDeviceKind.PHONE, 0L), now))
    }

    @Test
    fun uwbFreshnessAndMessageValidation() {
        val addr2 = Base64.encode(byteArrayOf(0x01, 0x02))
        val addr8 = Base64.encode(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))
        val key8 = Base64.encode(ByteArray(8) { (it + 1).toByte() })
        val key16 = Base64.encode(ByteArray(16) { (it + 1).toByte() })

        val validRequest = WearDeviceUwbMessage(
            kind = WearDeviceUwbKind.FIND_REQUEST,
            sessionId = 42,
            channel = 9,
            preamble = 10,
            sessionKeyB64 = key8,
            localAddressB64 = addr2,
            requestedAtMillis = now + 5_000L,
        )
        assertTrue(wearUwbIsFresh(validRequest, now))
        assertTrue(wearUwbIsFresh(validRequest.copy(requestedAtMillis = now - WearFindFamilyProtocol.UWB_REQUEST_TTL_MS), now))
        assertFalse(wearUwbIsFresh(validRequest.copy(requestedAtMillis = now - WearFindFamilyProtocol.UWB_REQUEST_TTL_MS - 1L), now))
        assertFalse(wearUwbIsFresh(validRequest.copy(requestedAtMillis = now + WearFindFamilyProtocol.MAX_CLOCK_SKEW_MS + 1L), now))
        assertFalse(wearUwbIsFresh(validRequest.copy(requestedAtMillis = 0L), now))

        assertTrue(validateWearDeviceUwbMessage(validRequest))
        assertTrue(validateWearDeviceUwbMessage(validRequest.copy(localAddressB64 = addr8, sessionKeyB64 = key16)))
        assertTrue(validateWearDeviceUwbMessage(WearDeviceUwbMessage(kind = WearDeviceUwbKind.FIND_STOP)))

        // Malformed / wrong-length base64 or invalid radio params fail validation.
        assertFalse(validateWearDeviceUwbMessage(validRequest.copy(localAddressB64 = "!!!bad!!!")))
        assertFalse(validateWearDeviceUwbMessage(validRequest.copy(localAddressB64 = Base64.encode(byteArrayOf(1, 2, 3)))))
        assertFalse(validateWearDeviceUwbMessage(validRequest.copy(sessionKeyB64 = "!!!bad!!!")))
        assertFalse(validateWearDeviceUwbMessage(validRequest.copy(sessionKeyB64 = Base64.encode(byteArrayOf(1, 2, 3)))))
        assertFalse(validateWearDeviceUwbMessage(validRequest.copy(channel = 0)))
        assertFalse(validateWearDeviceUwbMessage(validRequest.copy(preamble = 0)))

        val validAccept = WearDeviceUwbMessage(
            kind = WearDeviceUwbKind.FIND_ACCEPT,
            sessionId = 42,
            localAddressB64 = addr2,
            requestedAtMillis = now,
        )
        assertTrue(validateWearDeviceUwbMessage(validAccept))
        assertFalse(validateWearDeviceUwbMessage(validAccept.copy(localAddressB64 = "")))
        assertFalse(validateWearDeviceUwbMessage(validAccept.copy(sessionKeyB64 = "!!!bad!!!")))
    }

    @Test
    fun e7LongitudeMathDoesNotOverflowAcrossAntimeridian() {
        // +179.0 deg vs -179.0 deg on the equator: true separation is 2.0 degrees (~222.4 km).
        // Signed 32-bit Int subtraction (1_790_000_000 - (-1_790_000_000)) overflows Int.MAX_VALUE!
        val eastOfDateline = 1_790_000_000
        val westOfDateline = -1_790_000_000

        val distAB = wearDistanceMeters(0, eastOfDateline, 0, westOfDateline)
        val distBA = wearDistanceMeters(0, westOfDateline, 0, eastOfDateline)
        assertTrue(distAB in 221_000.0..224_000.0, "expected ~222.4 km, got $distAB")
        assertTrue(abs(distAB - distBA) < 1.0, "distance must be symmetric: $distAB vs $distBA")

        // From +179 deg to -179 deg is due East (90 deg); reverse is due West (270 deg).
        assertEquals(90, wearBearingDegrees(0, eastOfDateline, 0, westOfDateline))
        assertEquals(270, wearBearingDegrees(0, westOfDateline, 0, eastOfDateline))

        // Relative offset wraps dLon into (-180, 180].
        val (eastMeters, northMeters) = wearRelativeOffsetMeters(0, eastOfDateline, 0, westOfDateline)
        assertTrue(eastMeters in 221_000.0..224_000.0, "expected ~+222.6 km east, got $eastMeters")
        assertEquals(0.0, northMeters)

        val (westMeters, _) = wearRelativeOffsetMeters(0, westOfDateline, 0, eastOfDateline)
        assertTrue(westMeters in -224_000.0..-221_000.0, "expected ~-222.6 km west, got $westMeters")

        // Exact -180 deg difference wraps into (-180, 180] as +180 deg.
        val (antipodeEast, _) = wearRelativeOffsetMeters(0, 0, 0, -1_800_000_000)
        assertTrue(antipodeEast > 0.0, "expected -180 deg to wrap to +180 deg, got $antipodeEast")
    }

    @Test
    fun watchLocationSpeedRoundTripsAndDefaultsForOlderPayloads() {
        val withSpeed = WearWatchLocation(
            latE7 = 377_749_000,
            lonE7 = -1_224_194_000,
            accuracyMeters = 8,
            updatedAtMillis = now,
            batteryPercent = 82,
            speedMps = 3.5f,
        )
        val encoded = WearFindFamilyProtocol.json.encodeToString(withSpeed)
        assertEquals(withSpeed, WearFindFamilyProtocol.json.decodeFromString<WearWatchLocation>(encoded))

        val legacyJson =
            """{"latE7":377749000,"lonE7":-1224194000,"accuracyMeters":10,"updatedAtMillis":1700000000000,"batteryPercent":70}"""
        val decodedLegacy = WearFindFamilyProtocol.json.decodeFromString<WearWatchLocation>(legacyJson)
        assertEquals(0f, decodedLegacy.speedMps)
        assertEquals(70, decodedLegacy.batteryPercent)
    }
}
