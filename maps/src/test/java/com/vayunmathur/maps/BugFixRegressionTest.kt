package com.vayunmathur.maps

import com.vayunmathur.library.map.GeoPoint
import com.vayunmathur.maps.data.GeoPointAsCoordinates
import com.vayunmathur.maps.data.MapLinkParser
import com.vayunmathur.maps.data.MapOverlay
import com.vayunmathur.maps.data.OpeningHours
import com.vayunmathur.maps.data.PoiIndex
import com.vayunmathur.maps.data.inViewport
import com.vayunmathur.maps.domain.PolylineIndex
import com.vayunmathur.maps.domain.RouteService
import com.vayunmathur.maps.domain.WearMapProjection
import com.vayunmathur.maps.domain.projectOntoSegment
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * Focused regression tests for verified bugs fixed in `:maps`.
 */
class BugFixRegressionTest {

    @Test
    fun `overnight opening hours are closed on start-day morning before opening`() {
        val hours = OpeningHours.from("Fr 22:00-02:00")
        // Friday 01:00 is Thursday night (21h before Friday opens), NOT Friday night's tail.
        assertFalse(hours.isOpen(LocalDateTime(2026, 8, 21, 1, 0)))
        assertEquals(
            LocalDateTime(2026, 8, 21, 22, 0),
            hours.nextStatusChangeTime(LocalDateTime(2026, 8, 21, 0, 30)),
        )
        // Friday 23:00 and Saturday 01:00 are open; Saturday 02:00 is closed.
        assertTrue(hours.isOpen(LocalDateTime(2026, 8, 21, 23, 0)))
        assertTrue(hours.isOpen(LocalDateTime(2026, 8, 22, 1, 0)))
        assertFalse(hours.isOpen(LocalDateTime(2026, 8, 22, 2, 0)))
    }

    @Test
    fun `opening hours rejects garbage minute part instead of defaulting to zero`() {
        val hours = OpeningHours.from("Mo-Fr 09:xx-17:00")
        assertFalse(hours.hasRules)
    }

    @Test
    fun `polyline snap clamps out-of-bounds lastSegmentIndex and negative windowRadius`() {
        val pts = listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 0.01), GeoPoint(0.0, 0.02))
        val step = RouteService.Step(
            distanceMeters = 2220.0,
            staticDuration = 60.seconds,
            polyline = pts,
            navInstruction = RouteService.API.NavInstruction(),
            travelMode = RouteService.TravelMode.DRIVE,
        )
        val index = PolylineIndex(RouteService.Route(2.minutes, 2220.0, pts, listOf(step)))

        val high = index.snap(GeoPoint(0.0, 0.015), lastSegmentIndex = 500, windowRadius = 30)
        assertEquals(1, high.segmentIndex)

        val low = index.snap(GeoPoint(0.0, 0.005), lastSegmentIndex = -50, windowRadius = -5)
        assertEquals(0, low.segmentIndex)
    }

    @Test
    fun `projectOntoSegment stays finite at poles`() {
        val proj = projectOntoSegment(
            p = GeoPoint(10.0, 90.0),
            a = GeoPoint(0.0, 90.0),
            b = GeoPoint(20.0, 90.0),
        )
        assertTrue(proj.projectedPosition.longitude.isFinite())
        assertTrue(proj.projectedPosition.latitude.isFinite())
        assertTrue(proj.perpendicularDistance.isFinite())
    }

    @Test
    fun `map link parser handles uppercase navigation scheme and rejects out-of-range coords`() {
        val nav = MapLinkParser.parse("GOOGLE.NAVIGATION:q=37.7749,-122.4194&mode=d")
        assertNotNull(nav)
        assertTrue(nav.navigate)
        assertEquals(37.7749, nav.lat)
        assertEquals(-122.4194, nav.lng)
        assertEquals(RouteService.TravelMode.DRIVE, nav.mode)

        assertNull(MapLinkParser.parse("geo:999.0,-999.0"))
        val badCoordsWithQuery = MapLinkParser.parse("geo:999.0,-999.0?q=Coffee")
        assertNotNull(badCoordsWithQuery)
        assertNull(badCoordsWithQuery.lat)
        assertNull(badCoordsWithQuery.lng)
        assertEquals("Coffee", badCoordsWithQuery.query)
    }

    @Test
    fun `GeoPointAsCoordinates throws SerializationException on short coordinate arrays`() {
        assertFailsWith<SerializationException> {
            Json.decodeFromString(GeoPointAsCoordinates, "[1.0]")
        }
        assertFailsWith<SerializationException> {
            Json.decodeFromString(GeoPointAsCoordinates, "[]")
        }
    }

    @Test
    fun `MapOverlay segmentFile always uses ASCII digits regardless of default locale`() {
        val prev = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG"))
            val seg = MapOverlay.SegmentRef(url = "https://example.invalid/s", len = 10, sha256 = "00", seq = 2)
            val file = MapOverlay.segmentFile(File("/tmp/maps"), overlaySeq = 1L, seg = seg)
            assertTrue(file.path.endsWith("overlays/0001/overlay-0002.mamaps"), "got ${file.path}")
        } finally {
            Locale.setDefault(prev)
        }
    }

    @Test
    fun `WearMapProjection unproject stays finite for zero viewport or zero zoom`() {
        val zeroViewport = WearMapProjection(viewportWidthPx = 0f, viewportHeightPx = 0f, radiusM = 600)
        val (e1, n1) = zeroViewport.unproject(10f, 10f)
        assertTrue(e1.isFinite() && n1.isFinite())

        val zeroZoom = WearMapProjection(viewportWidthPx = 300f, viewportHeightPx = 300f, radiusM = 600, zoom = 0.0)
        val (e2, n2) = zeroZoom.unproject(150f, 150f)
        assertTrue(e2.isFinite() && n2.isFinite())
    }

    @Test
    fun `PoiIndex inViewport returns POIs on both sides of the antimeridian`() {
        val dir = Files.createTempDirectory("poi_antimeridian").toFile()
        try {
            val names = "EastFiji\u0000WestFiji\u0000".toByteArray(Charsets.UTF_8)
            File(dir, PoiIndex.NAMES_FILE).writeBytes(names)
            // Sort by Morton key: (-179.5, -18.0) vs (+179.5, -18.0).
            val records = listOf(
                Triple(-180_000_000, 1_795_000_000, 0),
                Triple(-180_000_000, -1_795_000_000, 9),
            ).sortedBy { (latE7, lonE7, _) ->
                com.vayunmathur.maps.domain.spatialFromE7(latE7, lonE7).toULong()
            }
            val idx = ByteBuffer.allocate(records.size * 14).order(ByteOrder.LITTLE_ENDIAN)
            for ((latE7, lonE7, off) in records) {
                idx.putInt(latE7)
                idx.putInt(lonE7)
                idx.putInt(off)
                idx.putShort(1)
            }
            File(dir, PoiIndex.INDEX_FILE).writeBytes(idx.array())
            assertTrue(PoiIndex.reload(dir))

            val hits = PoiIndex.inViewport(west = 179.0, south = -19.0, east = -179.0, north = -17.0)
            assertEquals(setOf("EastFiji", "WestFiji"), hits.map { it.name }.toSet())
        } finally {
            dir.deleteRecursively()
        }
    }
}
