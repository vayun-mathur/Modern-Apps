package com.vayunmathur.library.wearlink.maps

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.encodeToString

class WearMapsProtocolTest {

    @Test
    fun `snapshot route position and watch state round-trip and ignore unknown keys`() {
        val snapshot = WearMapSnapshot(
            generatedAtMillis = 1_000L,
            centerLatE7 = 370_000_000,
            centerLonE7 = -1_220_000_000,
            lines = listOf(WearMapLine(WearLineKind.ROAD, listOf(0, 0, 10, 20))),
            points = listOf(WearMapPoint(1, "Park", 5, -5)),
            saved = listOf(WearSavedPlace("Home", 370_001_000, -1_220_001_000)),
        )
        assertEquals(
            snapshot,
            WearMapsProtocol.json.decodeFromString<WearMapSnapshot>(
                WearMapsProtocol.json.encodeToString(snapshot),
            ),
        )

        val route = WearRouteState(
            active = true,
            destinationName = "Work",
            routeOriginLatE7 = 370_000_000,
            routeOriginLonE7 = -1_220_000_000,
            routePts = listOf(0, 0, 10, 0),
            maneuvers = listOf(WearManeuver("Turn left", "TURN_LEFT", 120)),
            nextText = "Turn left",
            distanceToNextM = 120,
            distanceRemainingM = 500,
            etaEpochMs = 2_000L,
            generatedAtMillis = 1_500L,
        )
        assertEquals(
            route,
            WearMapsProtocol.json.decodeFromString<WearRouteState>(
                WearMapsProtocol.json.encodeToString(route),
            ),
        )

        val position = WearPosition(370_000_000, -1_220_000_000, bearingDeg = 90, atMillis = 3_000L)
        assertEquals(
            position,
            WearMapsProtocol.json.decodeFromString<WearPosition>(
                WearMapsProtocol.json.encodeToString(position),
            ),
        )

        val watchState = WearWatchState(appliedGeneratedAtMillis = 1_000L, hasRegion = true, routeActive = true)
        assertEquals(
            watchState,
            WearMapsProtocol.json.decodeFromString<WearWatchState>(
                WearMapsProtocol.json.encodeToString(watchState),
            ),
        )

        val withExtra = WearMapsProtocol.json.decodeFromString<WearRouteState>(
            """{"active":false,"generatedAtMillis":99,"futureField":"ignored"}""",
        )
        assertFalse(withExtra.active)
        assertEquals(99L, withExtra.generatedAtMillis)
    }

    @Test
    fun `quantize and dequantize stay within half step and meters scale by latitude`() {
        for (m in listOf(0.0, 1.0, -3.5, 42.0, -600.0)) {
            val err = abs(wearDequantize(wearQuantize(m)) - m)
            assertTrue(err <= WearMapsProtocol.QUANT_STEP_M / 2.0 + 1e-9, "err=$err for $m")
        }
        val eastEquator = wearMetersEast(0.0, 0.0, 1.0)
        val eastMidLat = wearMetersEast(60.0, 0.0, 1.0)
        assertTrue(abs(eastMidLat - eastEquator * 0.5) < 1.0)
        assertTrue(abs(wearMetersNorth(0.0, 1.0) - 110_540.0) < 1e-6)

        // Antimeridian wraparound: +179 deg to -179 deg is +2 deg east (~222.6 km), not -358 deg.
        val crossEast = wearMetersEast(0.0, 179.0, -179.0)
        assertTrue(crossEast in 221_000.0..224_000.0, "expected ~+222.6 km east, got $crossEast")
        val crossWest = wearMetersEast(0.0, -179.0, 179.0)
        assertTrue(crossWest in -224_000.0..-221_000.0, "expected ~-222.6 km west, got $crossWest")

        // Non-finite and extreme values do not wrap around.
        assertEquals(0, wearQuantize(Double.NaN))
        assertEquals(0, wearQuantize(Double.POSITIVE_INFINITY))
        assertEquals(Int.MAX_VALUE, wearQuantize(1e15))
        assertEquals(Int.MIN_VALUE, wearQuantize(-1e15))
    }
}
