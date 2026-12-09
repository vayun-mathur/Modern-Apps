package com.vayunmathur.findfamily.domain

import com.vayunmathur.library.wearlink.findfamily.WearDeviceKind
import com.vayunmathur.library.wearlink.findfamily.WearFindFamilyProtocol
import com.vayunmathur.library.wearlink.findfamily.WearRingRequest
import com.vayunmathur.library.wearlink.findfamily.WearWatchLocation
import com.vayunmathur.library.wearlink.findfamily.wearRingIsFresh
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.encodeToString

class WatchDeviceFeaturesTest {

    private fun watchFix(at: Long, latE7: Int = 377_749_000, lonE7: Int = -1_224_194_000) = WearWatchLocation(
        latE7 = latE7,
        lonE7 = lonE7,
        accuracyMeters = 12,
        updatedAtMillis = at,
        batteryPercent = 73,
    )

    @Test
    fun watchLocationRoundTrips() {
        val fix = watchFix(123_000L)
        val json = WearFindFamilyProtocol.json.encodeToString(fix)
        assertEquals(fix, WearFindFamilyProtocol.json.decodeFromString<WearWatchLocation>(json))
        assertTrue(json.contains("\"latE7\":377749000"))
    }

    @Test
    fun ringRequestsRoundTripBothDirections() {
        val ringPhone = WearRingRequest(WearDeviceKind.PHONE, 1_000L, "phone-1")
        val ringWatch = WearRingRequest(WearDeviceKind.WATCH, 2_000L, "watch-2")
        assertEquals(
            ringPhone,
            WearFindFamilyProtocol.json.decodeFromString<WearRingRequest>(WearFindFamilyProtocol.json.encodeToString(ringPhone)),
        )
        assertEquals(
            ringWatch,
            WearFindFamilyProtocol.json.decodeFromString<WearRingRequest>(WearFindFamilyProtocol.json.encodeToString(ringWatch)),
        )
    }

    @Test
    fun staleRingIsIgnored() {
        val now = 200_000L
        assertTrue(wearRingIsFresh(WearRingRequest(WearDeviceKind.PHONE, now - 1_000L, "a"), now))
        assertFalse(wearRingIsFresh(WearRingRequest(WearDeviceKind.PHONE, now - RingPolicy.TTL_MS - 1L, "b"), now))
        assertFalse(wearRingIsFresh(WearRingRequest(WearDeviceKind.WATCH, 0L, "c"), now))
        assertTrue(RingPolicy.isFresh(now - 500L, now))
        assertFalse(RingPolicy.isFresh(now - RingPolicy.TTL_MS - 1L, now))
    }

    @Test
    fun ringFreshnessAllowsBoundedSenderAheadClockSkew() {
        val now = 200_000L
        assertTrue(wearRingIsFresh(WearRingRequest(WearDeviceKind.WATCH, now + 1L, "s1"), now))
        assertTrue(wearRingIsFresh(WearRingRequest(WearDeviceKind.WATCH, now + RingPolicy.MAX_CLOCK_SKEW_MS, "s2"), now))
        assertFalse(wearRingIsFresh(WearRingRequest(WearDeviceKind.WATCH, now + RingPolicy.MAX_CLOCK_SKEW_MS + 1L, "s3"), now))
        assertTrue(RingPolicy.isFresh(now + 10_000L, now))
        assertTrue(RingPolicy.isFresh(now + RingPolicy.MAX_CLOCK_SKEW_MS, now))
        assertFalse(RingPolicy.isFresh(now + RingPolicy.MAX_CLOCK_SKEW_MS + 1L, now))
    }

    @Test
    fun ringAutoStopAfterSixtySeconds() {
        assertFalse(RingPolicy.shouldAutoStop(1_000L, 1_000L + RingPolicy.AUTO_STOP_MS - 1L))
        assertTrue(RingPolicy.shouldAutoStop(1_000L, 1_000L + RingPolicy.AUTO_STOP_MS))
    }

    @Test
    fun cadenceFirstFixAlwaysPublishes() {
        assertTrue(WatchLocationCadence.shouldPublish(0L, null, null, watchFix(10_000L)))
    }

    @Test
    fun cadenceCapsFrequencyWithoutMove() {
        val first = watchFix(1_000_000L)
        val soonSamePlace = watchFix(1_000_000L + WatchLocationCadence.MIN_INTERVAL_MS + 1L)
        assertFalse(WatchLocationCadence.shouldPublish(first.updatedAtMillis, first.latE7, first.lonE7, soonSamePlace))
    }

    @Test
    fun cadencePublishesOnSignificantMoveAfterMinInterval() {
        val first = watchFix(1_000_000L)
        // ~1.1 km north after the minimum interval.
        val moved = watchFix(1_000_000L + WatchLocationCadence.MIN_INTERVAL_MS + 1L, latE7 = first.latE7 + 100_000)
        assertTrue(WatchLocationCadence.shouldPublish(first.updatedAtMillis, first.latE7, first.lonE7, moved))
    }

    @Test
    fun cadencePublishesAtMaxIntervalEvenWithoutMove() {
        val first = watchFix(1_000_000L)
        val later = watchFix(1_000_000L + WatchLocationCadence.MAX_INTERVAL_MS)
        assertTrue(WatchLocationCadence.shouldPublish(first.updatedAtMillis, first.latE7, first.lonE7, later))
    }
}
