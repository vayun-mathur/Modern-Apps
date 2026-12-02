package com.vayunmathur.maps.intents

import com.vayunmathur.library.intents.maps.MAX_PLACE_RESULTS
import com.vayunmathur.library.intents.maps.MAX_PLACE_TEXT_CHARS
import com.vayunmathur.library.intents.maps.PlaceData
import com.vayunmathur.library.intents.maps.SavedPlacesQuery
import com.vayunmathur.library.util.AssistantIntent
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.maps.data.SavedPlace
import com.vayunmathur.maps.data.SavedPlaceStore
import kotlinx.serialization.builtins.ListSerializer

/**
 * Assistant tool `maps_get_saved_places`: the user's saved places as summaries, exported as a
 * signature-guarded (`com.vayunmathur.maps.permissions.ACCESS_MAPS`) NoDisplay
 * [AssistantIntent].
 *
 * Provider-side caps: the limit is clamped to `1..[MAX_PLACE_RESULTS]` and every name to
 * [MAX_PLACE_TEXT_CHARS] chars. Summaries only — a [SavedPlace] holds just a name and
 * coordinates, which is all that crosses: no list names, no timestamps, nothing else the
 * store keeps. Reads the local DataStore only; never triggers a sync or a network call.
 */
class SavedPlacesIntent : AssistantIntent<SavedPlacesQuery, List<PlaceData>>(
    SavedPlacesQuery.serializer(),
    ListSerializer(PlaceData.serializer()),
) {
    override suspend fun performCalculation(input: SavedPlacesQuery): List<PlaceData> {
        val store = SavedPlaceStore(DataStoreUtils.getInstance(this))
        val all = (store.savedInitial() + store.listsInitial().values.flatten())
            .distinctBy { it.name to (it.lat to it.lon) }
        return savedPlacesToData(all, input.query, input.limit)
    }
}

/**
 * Pure provider mapping for [SavedPlacesIntent]: optional case-insensitive name filter,
 * clamped limit, capped names. Kept free of DataStore so the caps are unit-testable.
 */
internal fun savedPlacesToData(
    places: List<SavedPlace>,
    query: String?,
    limit: Int,
): List<PlaceData> {
    val needle = query?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
    val filtered = if (needle == null) {
        places
    } else {
        places.filter { it.name.lowercase().contains(needle) }
    }
    return filtered.take(clampPlaceLimit(limit, MAX_PLACE_RESULTS)).map { place ->
        PlaceData(
            id = "saved:${place.lat}:${place.lon}:${place.name.hashCode()}",
            name = place.name.take(MAX_PLACE_TEXT_CHARS),
            address = null,
            lat = place.lat,
            lng = place.lon,
            category = null,
        )
    }
}
