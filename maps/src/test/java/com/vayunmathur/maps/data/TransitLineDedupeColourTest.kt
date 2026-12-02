package com.vayunmathur.maps.data

import com.vayunmathur.library.map.GeoPoint
import com.vayunmathur.maps.data.transit.RailLine
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The pack overlay's last line of defence: one rendered path per
 * route+direction, and GTFS `route_color` with the per-mode fallback when
 * a route carries none.
 */
class TransitLineDedupeColourTest {
    private fun line(
        name: String = "N",
        color: String? = "0000FF",
        mode: String = "TRAM",
        points: List<GeoPoint> = listOf(GeoPoint(-122.4, 37.7), GeoPoint(-122.39, 37.71), GeoPoint(-122.4, 37.72)),
        ordinal: Int = 0,
    ) = RailLine(name = name, color = color, mode = mode, points = points, ordinal = ordinal, lanes = 1, taper = 255)

    @Test
    fun `same route and direction keeps only the longest geometry`() {
        val short = line(points = listOf(GeoPoint(-122.4, 37.7), GeoPoint(-122.4, 37.72)))
        val out = OfflineRouterTransit.dedupeRailLines(listOf(short, line()))
        assertEquals(1, out.size)
        assertEquals(3, out.single().points.size, "the longest survey wins")
    }

    @Test
    fun `reverse direction is a different route-direction`() {
        val forward = line()
        val reverse = line(points = forward.points.reversed())
        val out = OfflineRouterTransit.dedupeRailLines(listOf(forward, reverse))
        assertEquals(2, out.size, "inbound and outbound each keep one path")
    }

    @Test
    fun `different colour or name is a different line`() {
        val out = OfflineRouterTransit.dedupeRailLines(
            listOf(line(), line(color = "FF0000"), line(name = "M")),
        )
        assertEquals(3, out.size)
    }

    @Test
    fun `gtfs route colour wins and missing colour falls back per mode`() {
        assertEquals("0054A5", OfflineRouterTransit.railLineColorHex(0x0054A5, 1))
        // No route_color (0): the mode fallback, matching the native table.
        assertEquals("E4002B", OfflineRouterTransit.railLineColorHex(0, 1), "subway")
        assertEquals("E4002B", OfflineRouterTransit.railLineColorHex(0, 402), "extended subway")
        assertEquals("FFD200", OfflineRouterTransit.railLineColorHex(0, 0), "tram")
        assertEquals("0057A8", OfflineRouterTransit.railLineColorHex(0, 2), "rail")
        assertEquals("0057A8", OfflineRouterTransit.railLineColorHex(0, 102), "extended rail")
        assertEquals("9D9D9D", OfflineRouterTransit.railLineColorHex(0, 12), "monorail")
        assertEquals("666666", OfflineRouterTransit.railLineColorHex(0, 3), "bus / unknown")
    }
}
