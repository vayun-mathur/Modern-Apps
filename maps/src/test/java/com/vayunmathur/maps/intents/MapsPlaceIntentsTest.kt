package com.vayunmathur.maps.intents

import com.vayunmathur.library.intents.maps.MAX_PLACE_RESULTS
import com.vayunmathur.library.intents.maps.MAX_PLACE_TEXT_CHARS
import com.vayunmathur.maps.data.PoiIndex
import com.vayunmathur.maps.data.SavedPlace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Provider-side caps for the maps place assistant intents: limits clamp to
 * `1..[MAX_PLACE_RESULTS]`, names/addresses truncate to [MAX_PLACE_TEXT_CHARS], and the saved
 * mapping returns summaries only. Pure helpers — no archive or DataStore needed.
 */
class MapsPlaceIntentsTest {

    @Test
    fun `place limit clamps to the hard cap`() {
        assertEquals(MAX_PLACE_RESULTS, clampPlaceLimit(999, 5))
        assertEquals(MAX_PLACE_RESULTS, clampPlaceLimit(MAX_PLACE_RESULTS + 1, 5))
        assertEquals(3, clampPlaceLimit(3, 5))
        assertEquals(1, clampPlaceLimit(1, 5))
    }

    @Test
    fun `non-positive place limit falls back to the default`() {
        assertEquals(5, clampPlaceLimit(0, 5))
        assertEquals(5, clampPlaceLimit(-4, 5))
        assertEquals(MAX_PLACE_RESULTS, clampPlaceLimit(0, MAX_PLACE_RESULTS))
    }

    @Test
    fun `near bias is validated to WGS84 ranges`() {
        assertEquals(37.8, validLat(37.8))
        assertEquals(-122.4, validLng(-122.4))
        assertNull(validLat(91.0))
        assertNull(validLat(-90.1))
        assertNull(validLng(181.0))
        assertNull(validLat(null))
        assertNull(validLng(null))
    }

    @Test
    fun `search rows truncate name and address and carry chainable coordinates`() {
        val longName = "N".repeat(300)
        val longAddress = "A".repeat(300)
        val record = PoiIndex.PoiRecord(
            latE7 = 378_000_000, lonE7 = -1_224_000_000, type = 1, name = longName,
        )
        val data = record.toPlaceData(longAddress)
        assertEquals(MAX_PLACE_TEXT_CHARS, data.name.length)
        assertEquals(MAX_PLACE_TEXT_CHARS, data.address?.length)
        assertEquals(37.8, data.lat, 1e-9)
        assertEquals(-122.4, data.lng, 1e-9)
        assertEquals("Cafe", data.category)
        assertTrue(data.id.startsWith("poi:"))
    }

    @Test
    fun `saved places cap count and name length and stay summaries only`() {
        val places = (1..25).map { SavedPlace("P".repeat(200) + it, it.toDouble(), (-it).toDouble()) }
        val out = savedPlacesToData(places, query = null, limit = 999)
        assertEquals(MAX_PLACE_RESULTS, out.size)
        assertTrue(out.all { it.name.length == MAX_PLACE_TEXT_CHARS })
        assertTrue(out.all { it.address == null && it.category == null })
        assertTrue(out.all { it.id.startsWith("saved:") })
    }

    @Test
    fun `saved places filter by name substring case-insensitively`() {
        val places = listOf(
            SavedPlace("Home", 1.0, 2.0),
            SavedPlace("home office", 3.0, 4.0),
            SavedPlace("Gym", 5.0, 6.0),
        )
        assertEquals(
            listOf("Home", "home office"),
            savedPlacesToData(places, "HOME", 10).map { it.name },
        )
        assertEquals(3, savedPlacesToData(places, "  ", 10).size)
        assertEquals(3, savedPlacesToData(places, null, 10).size)
        assertEquals(1, savedPlacesToData(places, null, 1).size)
    }
}
