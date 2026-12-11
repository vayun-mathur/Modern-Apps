package com.vayunmathur.photos.domain

import com.vayunmathur.library.map.GeoPoint
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhotoMapFramingTest {
    @Test fun noLocatedPhotosFramesNothing() {
        assertNull(framedCameraPosition(emptyList(), 400.0, 800.0))
        assertNull(framedCameraPosition(listOf(GeoPoint(Double.NaN, 10.0)), 400.0, 800.0))
        assertNull(framedCameraPosition(listOf(GeoPoint(-122.0, 91.0)), 400.0, 800.0))
    }

    @Test fun degenerateViewportFramesNothing() {
        assertNull(framedCameraPosition(listOf(GeoPoint(-122.0, 37.0)), 0.0, 800.0))
    }

    @Test fun singlePhotoOpensOnItAtNeighbourhoodZoom() {
        val framed = framedCameraPosition(listOf(GeoPoint(-122.08, 37.42)), 400.0, 800.0)
        assertNotNull(framed)
        assertEquals(GeoPoint(-122.08, 37.42), framed.target)
        assertEquals(12.0, framed.zoom)
    }

    @Test fun cityClusterFramesTighterThanWorldView() {
        // A few kilometres across in San Francisco.
        val points =
            listOf(
                GeoPoint(-122.10, 37.40),
                GeoPoint(-122.05, 37.45),
                GeoPoint(-122.08, 37.42),
            )
        val framed = framedCameraPosition(points, 400.0, 800.0)
        assertNotNull(framed)
        assertTrue(abs(framed.target.longitude - -122.075) < 0.001, "centre lon: ${framed.target}")
        assertTrue(abs(framed.target.latitude - 37.425) < 0.01, "centre lat: ${framed.target}")
        // Far tighter than the old whole-world open (~zoom 1), so the first
        // tile wave is the local leaves, not whole-planet bodies.
        assertTrue(framed.zoom > 9.0, "zoom: ${framed.zoom}")
        assertTrue(framed.zoom <= 14.0, "zoom: ${framed.zoom}")
    }

    @Test fun countrySpreadZoomsOutToFit() {
        val points =
            listOf(
                GeoPoint(-122.08, 37.42),
                GeoPoint(-74.00, 40.71),
            )
        val framed = framedCameraPosition(points, 400.0, 800.0)
        assertNotNull(framed)
        assertTrue(framed.zoom < 6.0, "zoom: ${framed.zoom}")
        assertTrue(abs(framed.target.longitude - -98.04) < 0.5, "centre: ${framed.target}")
    }

    @Test fun antimeridianSpreadFramesTheShortWay() {
        val points =
            listOf(
                GeoPoint(179.0, -17.0),
                GeoPoint(-179.0, -17.0),
            )
        val framed = framedCameraPosition(points, 400.0, 800.0)
        assertNotNull(framed)
        // Centre on the antimeridian, not at longitude 0.
        assertTrue(abs(abs(framed.target.longitude) - 180.0) < 0.001, "centre: ${framed.target}")
        assertTrue(framed.zoom > 5.0, "zoom: ${framed.zoom}")
    }
}
