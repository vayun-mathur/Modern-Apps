package com.vayunmathur.library.intents

import com.vayunmathur.library.intents.maps.DEFAULT_PLACE_LIMIT
import com.vayunmathur.library.intents.maps.MAX_PLACE_RESULTS
import com.vayunmathur.library.intents.maps.MAX_PLACE_TEXT_CHARS
import com.vayunmathur.library.intents.maps.MapsPlaceSearchQuery
import com.vayunmathur.library.intents.maps.PlaceData
import com.vayunmathur.library.intents.maps.SavedPlacesQuery
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The maps place DTOs travel as JSON over the `AssistantIntent` binder. These pin the wire
 * shape, the all-defaults decode compatibility, and the shared cap constants both the maps
 * provider and the OpenAssistant host clamp to.
 */
class MapsPlaceDtoTest {
    private val json = Json

    @Test
    fun placeCaps_areTheContractValues() {
        assertEquals(10, MAX_PLACE_RESULTS)
        assertEquals(120, MAX_PLACE_TEXT_CHARS)
        assertEquals(5, DEFAULT_PLACE_LIMIT)
    }

    @Test
    fun searchQuery_roundTrips_withAllFields() {
        val original = MapsPlaceSearchQuery(
            query = "coffee", nearLat = 37.8, nearLng = -122.4, category = "Cafe", limit = 7,
        )
        val decoded = json.decodeFromString(
            MapsPlaceSearchQuery.serializer(),
            json.encodeToString(MapsPlaceSearchQuery.serializer(), original),
        )
        assertEquals(original, decoded)
    }

    @Test
    fun searchQuery_decodesFromEmptyObject_withDefaults() {
        val decoded = json.decodeFromString(MapsPlaceSearchQuery.serializer(), "{}")
        assertEquals(MapsPlaceSearchQuery(), decoded)
        assertNull(decoded.nearLat)
        assertNull(decoded.category)
    }

    @Test
    fun savedQuery_andPlaceData_roundTrip() {
        val query = SavedPlacesQuery(query = "home", limit = 3)
        assertEquals(
            query,
            json.decodeFromString(
                SavedPlacesQuery.serializer(),
                json.encodeToString(SavedPlacesQuery.serializer(), query),
            ),
        )
        val place = PlaceData(
            id = "poi:1:2:3", name = "Cafe", address = "1 Main St",
            lat = 37.8, lng = -122.4, category = "Cafe",
        )
        assertEquals(
            place,
            json.decodeFromString(
                PlaceData.serializer(),
                json.encodeToString(PlaceData.serializer(), place),
            ),
        )
        assertEquals(SavedPlacesQuery(), json.decodeFromString(SavedPlacesQuery.serializer(), "{}"))
    }
}
