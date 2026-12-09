package com.vayunmathur.maps.domain

import com.vayunmathur.library.map.GeoPoint
import com.vayunmathur.library.map.MapGeometryFeature
import com.vayunmathur.library.map.MapGeometryKind
import com.vayunmathur.library.map.MapGeometryResult
import com.vayunmathur.library.wearlink.maps.WearLineKind
import com.vayunmathur.library.wearlink.maps.WearManeuver
import com.vayunmathur.library.wearlink.maps.WearMapLine
import com.vayunmathur.library.wearlink.maps.WearMapPoint
import com.vayunmathur.library.wearlink.maps.WearMapSnapshot
import com.vayunmathur.library.wearlink.maps.WearMapsProtocol
import com.vayunmathur.library.wearlink.maps.WearRouteState
import com.vayunmathur.library.wearlink.maps.wearDequantize
import com.vayunmathur.library.wearlink.maps.wearQuantize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.encodeToString

class WearMapRegionTest {

    private val center = GeoPoint(0.0, 0.0) // lon, lat — equator, metre math is exact-ish

    private fun east(meters: Double) = GeoPoint(meters / 111_320.0, 0.0)
    private fun north(meters: Double) = GeoPoint(0.0, meters / 110_540.0)

    @Test
    fun goldenSnapshotJson() {
        val snapshot = WearMapSnapshot(
            generatedAtMillis = 1_000L,
            centerLatE7 = 340_522_350,
            centerLonE7 = -1_182_436_830,
            lines = listOf(WearMapLine(WearLineKind.ROAD, listOf(0, 0, 10, 0))),
            points = listOf(WearMapPoint(0, "Cafe", 5, -3)),
        )
        assertEquals(
            """{"generatedAtMillis":1000,"centerLatE7":340522350,"centerLonE7":-1182436830,""" +
                """"lines":[{"kind":"ROAD","pts":[0,0,10,0]}],""" +
                """"points":[{"name":"Cafe","dx":5,"dy":-3}]}""",
            WearMapsProtocol.json.encodeToString(snapshot),
        )
    }

    @Test
    fun quantizationRoundTripWithinHalfStep() {
        for (meters in listOf(0.0, 1.0, 2.0, 3.0, 57.0, -123.0, 599.0)) {
            val back = wearDequantize(wearQuantize(meters))
            assertTrue(kotlin.math.abs(back - meters) <= WearMapsProtocol.QUANT_STEP_M / 2 + 1e-9, "$meters -> $back")
        }
    }

    @Test
    fun simplifyDropsCollinearKeepsCorner() {
        val line = listOf(east(0.0), east(50.0), east(100.0), north(0.0).let { GeoPoint(it.longitude, 100.0 / 110_540.0) })
        val simplified = simplifyWearLine(line, center, toleranceM = 4.0)
        assertEquals(3, simplified.size)
        assertEquals(line.first(), simplified.first())
        assertEquals(line.last(), simplified.last())
    }

    @Test
    fun extractionClipsToRegionAndCapsBytes() {
        // A road far outside must be clipped away; a long road inside is kept quantized.
        val outside = WearRawLine(WearLineKind.ROAD, listOf(east(5_000.0), east(6_000.0)))
        val inside = WearRawLine(
            WearLineKind.ROAD,
            (0..20).map { east(it * 50.0 - 500.0) },
        )
        val points = (1..200).map { WearRawPoint(0, "Poi $it with a reasonably long name", east(it * 3.0)) }
        val snapshot = buildWearMapSnapshot(center, 7L, listOf(outside, inside), points)
        val bytes = WearMapsProtocol.json.encodeToString(snapshot).encodeToByteArray().size
        assertTrue(bytes <= WearMapsProtocol.MAX_JSON_BYTES, "snapshot $bytes over cap")
        assertTrue(snapshot.lines.isNotEmpty())
        assertTrue(snapshot.lines.all { line ->
            line.pts.indices.step(2).all { i ->
                kotlin.math.abs(wearDequantize(line.pts[i])) <= snapshot.radiusM + WearMapsProtocol.QUANT_STEP_M
            }
        })
        // Nearest points survive.
        assertTrue(snapshot.points.size <= 80)
        assertTrue(snapshot.truncated)
    }

    @Test
    fun degradationDropsBuildingsBeforeRoads() {
        val fatName = "x".repeat(1_000)
        // All inside the 600 m region: horizontal roads + small building squares.
        val roads = (1..120).map { row ->
            WearRawLine(
                WearLineKind.ROAD,
                (0..30).map { i -> GeoPoint((i * 33.0 - 500.0) / 111_320.0, (row * 16.0 - 480.0) / 110_540.0) },
                name = fatName,
            )
        }
        val buildings = (1..120).map { b ->
            val bx = (b % 10) * 90.0 - 450.0
            val by = (b / 10) * 90.0 - 270.0
            WearRawLine(
                WearLineKind.BUILDING,
                listOf(
                    GeoPoint(bx / 111_320.0, by / 110_540.0),
                    GeoPoint((bx + 40.0) / 111_320.0, by / 110_540.0),
                    GeoPoint((bx + 40.0) / 111_320.0, (by + 40.0) / 110_540.0),
                    GeoPoint(bx / 111_320.0, (by + 40.0) / 110_540.0),
                ),
                closed = true, name = fatName,
            )
        }
        val snapshot = buildWearMapSnapshot(center, 0L, roads + buildings, emptyList())
        val bytes = WearMapsProtocol.json.encodeToString(snapshot).encodeToByteArray().size
        // Either it fits by dropping buildings, or it is honestly truncated at the final rung.
        assertTrue(snapshot.truncated)
        if (bytes <= WearMapsProtocol.MAX_JSON_BYTES) {
            assertTrue(snapshot.degraded.contains("buildings") || snapshot.degraded.contains("detail"))
        }
    }

    /** Real-shaped geometry as `MapGeometry` returns it for a city block at the equator. */
    private fun realShapedGeometry() = MapGeometryResult(
        features = listOf(
            MapGeometryFeature(
                MapGeometryKind.ROAD, "residential", closed = false,
                points = listOf(east(-400.0), east(-100.0), east(150.0), east(400.0)),
            ),
            MapGeometryFeature(
                MapGeometryKind.PATH, "path", closed = false,
                points = listOf(north(-300.0), north(300.0)),
            ),
            MapGeometryFeature(
                MapGeometryKind.WATER, "lake", closed = true,
                points = listOf(
                    GeoPoint(100.0 / 111_320.0, 100.0 / 110_540.0),
                    GeoPoint(300.0 / 111_320.0, 100.0 / 110_540.0),
                    GeoPoint(300.0 / 111_320.0, 250.0 / 110_540.0),
                    GeoPoint(100.0 / 111_320.0, 250.0 / 110_540.0),
                ),
            ),
            MapGeometryFeature(
                MapGeometryKind.BUILDING, "building", closed = true,
                points = listOf(
                    GeoPoint(-300.0 / 111_320.0, -200.0 / 110_540.0),
                    GeoPoint(-200.0 / 111_320.0, -200.0 / 110_540.0),
                    GeoPoint(-200.0 / 111_320.0, -100.0 / 110_540.0),
                    GeoPoint(-300.0 / 111_320.0, -100.0 / 110_540.0),
                ),
            ),
        ),
        coveredTiles = 4,
        totalTiles = 4,
    )

    @Test
    fun geometryResultPopulatesRoadsWaterAndBuildings() {
        val geometry = realShapedGeometry()
        val snapshot = buildWearMapSnapshot(
            center, 3L, geometry.toWearRawLines(), emptyList(),
            missingKinds = geometry.wearMissingKinds(),
            sourceTruncated = geometry.truncated,
        )
        assertEquals(emptyList(), snapshot.degraded, "a sourced region is not degraded")
        val kinds = snapshot.lines.map { it.kind }.toSet()
        assertTrue(WearLineKind.ROAD in kinds && WearLineKind.PATH in kinds)
        assertTrue(WearLineKind.WATER in kinds && WearLineKind.BUILDING in kinds)
        assertTrue(snapshot.lines.filter { it.closed }.all {
            it.kind == WearLineKind.WATER || it.kind == WearLineKind.BUILDING
        })
        // Quantized onto the 2 m grid and inside the region.
        assertTrue(snapshot.lines.all { line ->
            line.pts.indices.step(2).all { i ->
                kotlin.math.abs(wearDequantize(line.pts[i])) <= snapshot.radiusM + 2.0
            }
        })
    }

    @Test
    fun unavailableGeometryDegradesEveryBasemapKind() {
        val geometry = MapGeometryResult(
            unsourcedKinds = setOf(
                MapGeometryKind.ROAD, MapGeometryKind.PATH,
                MapGeometryKind.WATER, MapGeometryKind.BUILDING,
            ),
        )
        assertEquals(listOf("roads", "water", "buildings"), geometry.wearMissingKinds())
        val snapshot = buildWearMapSnapshot(
            center, 0L, geometry.toWearRawLines(), emptyList(),
            missingKinds = geometry.wearMissingKinds(),
        )
        assertEquals(listOf("roads", "water", "buildings"), snapshot.degraded)
        assertTrue(snapshot.lines.isEmpty())
    }

    @Test
    fun scannedButEmptyGeometryIsNotDegraded() {
        // The archive was read (tiles covered) and the region simply
        // holds no roads/water/buildings: a complete, empty map.
        val geometry = MapGeometryResult(coveredTiles = 2, totalTiles = 2)
        assertEquals(emptyList(), geometry.wearMissingKinds())
        val snapshot = buildWearMapSnapshot(
            center, 0L, geometry.toWearRawLines(), emptyList(),
            missingKinds = geometry.wearMissingKinds(),
        )
        assertEquals(emptyList(), snapshot.degraded)
    }

    @Test
    fun truncatedGeometryFlagsDetail() {
        val geometry = realShapedGeometry().copy(truncated = true)
        val snapshot = buildWearMapSnapshot(
            center, 0L, geometry.toWearRawLines(), emptyList(),
            missingKinds = geometry.wearMissingKinds(),
            sourceTruncated = geometry.truncated,
        )
        assertTrue(snapshot.truncated)
        assertTrue(snapshot.degraded.contains("detail"))
        assertTrue(snapshot.lines.isNotEmpty(), "capped geometry still draws what came back")
    }

    @Test
    fun missingKindsAreNamedHonestly() {
        val snapshot = buildWearMapSnapshot(
            center, 0L, emptyList(), emptyList(),
            missingKinds = listOf("roads", "water", "buildings"),
        )
        assertEquals(listOf("roads", "water", "buildings"), snapshot.degraded)
        assertTrue(snapshot.lines.isEmpty())
    }

    @Test
    fun hysteresisHoldsInsideAndFiresAtEdge() {
        assertFalse(WearRegionHysteresis.shouldRepublish(300.0, 600))
        assertFalse(WearRegionHysteresis.shouldRepublish(390.0, 600)) // exactly 65%
        assertTrue(WearRegionHysteresis.shouldRepublish(391.0, 600))
        assertTrue(WearRegionHysteresis.shouldRepublish(700.0, 600)) // outside
    }

    @Test
    fun routeStateCapsBytesAndKeepsManeuvers() {
        val polyline = (0..500).map { east(it * 10.0) }
        val maneuvers = listOf(WearManeuver("Turn left", "TURN_LEFT", 100))
        val state = buildWearRouteState(
            destinationName = "Home",
            polyline = polyline,
            maneuvers = maneuvers,
            nextText = "Turn left",
            distanceToNextM = 100,
            distanceRemainingM = 5_000,
            etaEpochMs = 123L,
            generatedAtMillis = 9L,
        )
        assertTrue(state.active)
        assertEquals(maneuvers, state.maneuvers)
        val bytes = WearMapsProtocol.json.encodeToString(state).encodeToByteArray().size
        assertTrue(bytes <= WearMapsProtocol.MAX_ROUTE_JSON_BYTES, "route $bytes over cap")
        // First route point is the quantized origin.
        assertEquals(listOf(0, 0), state.routePts.take(2))
    }

    @Test
    fun routeRoundTrip() {
        val state = WearRouteState(active = true, destinationName = "Work", nextText = "Straight")
        assertEquals(
            state,
            WearMapsProtocol.json.decodeFromString<WearRouteState>(
                WearMapsProtocol.json.encodeToString(state),
            ),
        )
        assertFalse(WearRouteState(active = false).active) // explicit clear shape
    }

    @Test
    fun closedPolygonCompletelyEnclosingRegionClipsToViewportSquare() {
        // Large ocean/lake with all 4 corners well outside [-600, 600]:
        // vertex filtering dropped all 4 vertices and erased the water entirely.
        val ocean = WearRawLine(
            WearLineKind.WATER,
            listOf(
                GeoPoint(-2_000.0 / 111_320.0, -2_000.0 / 110_540.0),
                GeoPoint(2_000.0 / 111_320.0, -2_000.0 / 110_540.0),
                GeoPoint(2_000.0 / 111_320.0, 2_000.0 / 110_540.0),
                GeoPoint(-2_000.0 / 111_320.0, 2_000.0 / 110_540.0),
            ),
            closed = true,
        )
        val snapshot = buildWearMapSnapshot(center, 1L, listOf(ocean), emptyList(), radiusM = 600)
        assertEquals(1, snapshot.lines.size, "enclosing ocean must fill the viewport")
        val line = snapshot.lines.single()
        assertTrue(line.closed)
        assertEquals(8, line.pts.size, "clipped square has 4 corners (8 ints)")
        val xs = line.pts.indices.step(2).map { wearDequantize(line.pts[it]) }
        val ys = line.pts.indices.step(2).map { wearDequantize(line.pts[it + 1]) }
        assertEquals(-600.0, xs.min())
        assertEquals(600.0, xs.max())
        assertEquals(-600.0, ys.min())
        assertEquals(600.0, ys.max())
    }

    @Test
    fun closedPolygonStraddlingEdgeClipsCleanlyWithoutVanishing() {
        // Lake with only 2 vertices inside [-600, 600] and 2 outside at x=1200:
        // vertex filtering kept 2 points (< 3) and dropped the whole polygon.
        val lake = WearRawLine(
            WearLineKind.WATER,
            listOf(
                GeoPoint(100.0 / 111_320.0, -200.0 / 110_540.0),
                GeoPoint(1_200.0 / 111_320.0, -200.0 / 110_540.0),
                GeoPoint(1_200.0 / 111_320.0, 200.0 / 110_540.0),
                GeoPoint(100.0 / 111_320.0, 200.0 / 110_540.0),
            ),
            closed = true,
        )
        val outside = WearRawLine(
            WearLineKind.BUILDING,
            listOf(
                GeoPoint(700.0 / 111_320.0, 700.0 / 110_540.0),
                GeoPoint(900.0 / 111_320.0, 700.0 / 110_540.0),
                GeoPoint(900.0 / 111_320.0, 900.0 / 110_540.0),
                GeoPoint(700.0 / 111_320.0, 900.0 / 110_540.0),
            ),
            closed = true,
        )
        val snapshot = buildWearMapSnapshot(center, 1L, listOf(lake, outside), emptyList(), radiusM = 600)
        assertEquals(1, snapshot.lines.size, "straddling lake kept, outside building dropped")
        val clipped = snapshot.lines.single()
        assertEquals(WearLineKind.WATER, clipped.kind)
        assertTrue(clipped.closed)
        val xs = clipped.pts.indices.step(2).map { wearDequantize(clipped.pts[it]) }
        val ys = clipped.pts.indices.step(2).map { wearDequantize(clipped.pts[it + 1]) }
        assertTrue(xs.all { it in 98.0..602.0 }, "xs=$xs")
        assertTrue(ys.all { it in -202.0..202.0 }, "ys=$ys")
        assertEquals(600.0, xs.max())
        assertEquals(100.0, xs.min())
    }

    @Test
    fun clipOpenLineDoesNotShatterContinuousRoadOnFloatRounding() {
        // Non-collinear zig-zag inside [-600, 600] using coordinates where
        // a + 1.0*(b - a) != b in IEEE-754 floating point.
        val zigzag = (0..12).map { i ->
            val x = -400.3 + i * 63.7
            val y = if (i % 2 == 0) -111.1 else 111.7
            GeoPoint(x / 111_320.0, y / 110_540.0)
        }
        val snapshot = buildWearMapSnapshot(
            center,
            1L,
            listOf(WearRawLine(WearLineKind.ROAD, zigzag)),
            emptyList(),
            radiusM = 600,
        )
        assertEquals(1, snapshot.lines.size, "continuous road must remain a single polyline")
        assertEquals(zigzag.size * 2, snapshot.lines.single().pts.size)
    }

    @Test
    fun degradationExhaustsCoarserTolerancesBeforeDroppingRoads() {
        // Many wavy roads (no buildings/water/paths): amplitude 6 m survives
        // tol=4 m (pushing JSON over 48 KB) but collapses to 2 endpoints at
        // tol=8..32 m. Old ladder dropped ROAD on step 0 without trying coarser
        // tolerances!
        val wavyRoads = (0 until 120).map { r ->
            val baseY = -550.0 + r * 9.0
            val pts = (0..50).map { i ->
                val x = -500.0 + i * 20.0
                val y = baseY + if (i % 2 == 0) 0.0 else 6.0
                GeoPoint(x / 111_320.0, y / 110_540.0)
            }
            WearRawLine(WearLineKind.ROAD, pts)
        }
        val snapshot = buildWearMapSnapshot(center, 1L, wavyRoads, emptyList(), radiusM = 600)
        val bytes = WearMapsProtocol.json.encodeToString(snapshot).encodeToByteArray().size
        assertTrue(bytes <= WearMapsProtocol.MAX_JSON_BYTES, "bytes=$bytes over cap")
        assertTrue(snapshot.lines.isNotEmpty(), "roads must survive via coarser simplification")
        assertTrue(snapshot.lines.all { it.kind == WearLineKind.ROAD })
        assertTrue("detail" in snapshot.degraded)
        assertFalse("road" in snapshot.degraded)
    }

    @Test
    fun selectWearNextTextUsesNextStepAndFallsBackOnFinalStep() {
        fun step(text: String) = RouteService.Step(
            distanceMeters = 100.0,
            staticDuration = kotlin.time.Duration.ZERO,
            polyline = listOf(east(0.0), east(100.0)),
            navInstruction = RouteService.API.NavInstruction(
                RouteService.API.Maneuver.TURN_LEFT,
                text,
            ),
            travelMode = RouteService.TravelMode.DRIVE,
        )
        val steps = listOf(step("Depart Oak St"), step("Turn left onto Main St"), step("Arrive"))
        assertEquals("Turn left onto Main St", selectWearNextText(steps, 0))
        assertEquals("Arrive", selectWearNextText(steps, 1))
        assertEquals("Arrive", selectWearNextText(steps, 2))
        assertEquals("", selectWearNextText(emptyList(), 0))
    }

    @Test
    fun routeStateSlicesManeuversFromCurrentStepAndPreservesLongRouteShape() {
        val maneuvers = (0 until 25).map { i ->
            WearManeuver("Step $i", "STRAIGHT", i * 200)
        }
        // Long zig-zag route with 4,000 vertices that cannot be simplified by 48 m DP:
        // must iteratively subsample to fit <= 24 KB instead of collapsing to 2 endpoints.
        val longZigZag = (0 until 4_000).map { i ->
            val x = i * 50.0
            val y = if (i % 2 == 0) 0.0 else 200.0
            GeoPoint(x / 111_320.0, y / 110_540.0)
        }
        val state = buildWearRouteState(
            destinationName = "Far Away",
            polyline = longZigZag,
            maneuvers = maneuvers,
            nextText = "Step 16",
            distanceToNextM = 150,
            distanceRemainingM = 100_000,
            etaEpochMs = 500_000L,
            generatedAtMillis = 100_000L,
            currentStepIndex = 15,
            currentSegmentIndex = 2_000,
        )
        val bytes = WearMapsProtocol.json.encodeToString(state).encodeToByteArray().size
        assertTrue(bytes <= WearMapsProtocol.MAX_ROUTE_JSON_BYTES, "route $bytes over cap")
        // Maneuvers start from currentStepIndex (15..24 = 10 remaining).
        assertEquals(10, state.maneuvers.size)
        assertEquals("Step 15", state.maneuvers.first().text)
        assertEquals("Step 24", state.maneuvers.last().text)
        // Must NOT collapse to 2 points (4 ints): retains rich shape.
        assertTrue(state.routePts.size > 100, "route collapsed to ${state.routePts.size / 2} points")
        // Origin is anchored near currentSegmentIndex (2000 - 10 = 1990), not index 0.
        val expectedOriginLonE7 = (longZigZag[1_990].longitude * 1e7).toInt()
        assertEquals(expectedOriginLonE7, state.routeOriginLonE7)
        assertEquals(listOf(0, 0), state.routePts.take(2))
    }

    @Test
    fun nearbySavedPlacesFilterSortDedupeAndCapAtTwenty() {
        val far = (1..5).map { i ->
            com.vayunmathur.library.wearlink.maps.WearSavedPlace(
                "Far $i",
                latE7 = 0,
                lonE7 = ((50_000.0 + i * 1_000.0) / 111_320.0 * 1e7).toInt(),
            )
        }
        val near = (1..25).reversed().map { i ->
            com.vayunmathur.library.wearlink.maps.WearSavedPlace(
                "Near $i",
                latE7 = 0,
                lonE7 = ((i * 20.0) / 111_320.0 * 1e7).toInt(),
            )
        }
        val duplicate = near.last() // "Near 1"
        val selected = selectNearbyWearSavedPlaces(far + near + duplicate, center, limit = 20)
        assertEquals(20, selected.size)
        assertEquals("Near 1", selected.first().name)
        assertEquals("Near 20", selected.last().name)
        assertTrue(selected.none { it.name.startsWith("Far") })
    }
}
