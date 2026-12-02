package com.vayunmathur.maps.intents

import com.vayunmathur.library.intents.maps.DEFAULT_PLACE_LIMIT
import com.vayunmathur.library.intents.maps.MAX_PLACE_RESULTS
import com.vayunmathur.library.intents.maps.MAX_PLACE_TEXT_CHARS
import com.vayunmathur.library.intents.maps.MapsPlaceSearchQuery
import com.vayunmathur.library.intents.maps.PlaceData
import com.vayunmathur.library.util.AssistantIntent
import com.vayunmathur.maps.data.PoiCategories
import com.vayunmathur.maps.data.PoiIndex
import kotlinx.serialization.builtins.ListSerializer

/**
 * Assistant tool `maps_search_places`: text search over the offline POI index, exported as a
 * signature-guarded (`com.vayunmathur.maps.permissions.ACCESS_MAPS`) NoDisplay
 * [AssistantIntent]. This is the front door that resolves a place name to the coordinates
 * `get_directions` / `get_ride_estimate` consume.
 *
 * Provider-side caps (the catalogue spec is model-facing text, not enforcement): the limit is
 * clamped to `1..[MAX_PLACE_RESULTS]`, the query to [MAX_QUERY_CHARS] chars, and every returned
 * name/address to [MAX_PLACE_TEXT_CHARS] chars. Reads the local index only — no network, no
 * Google calls, and no family location: the near bias is whatever coordinates the caller
 * already holds, validated to WGS84 ranges or ignored.
 */
class SearchPlacesIntent : AssistantIntent<MapsPlaceSearchQuery, List<PlaceData>>(
    MapsPlaceSearchQuery.serializer(),
    ListSerializer(PlaceData.serializer()),
) {
    override suspend fun performCalculation(input: MapsPlaceSearchQuery): List<PlaceData> {
        val query = input.query.trim().take(MAX_QUERY_CHARS)
        val category = input.category?.trim()?.takeIf { it.isNotEmpty() }
        // A category-only ask ("coffee near me") is itself a valid offline query: the index
        // answers purely categorical words with the nearest places of that kind.
        val effectiveQuery = query.ifEmpty { category.orEmpty() }
        if (effectiveQuery.isEmpty()) return emptyList()
        val limit = clampPlaceLimit(input.limit, DEFAULT_PLACE_LIMIT)
        PoiIndex.initialize(this)
        val records = runCatching {
            PoiIndex.searchByName(
                effectiveQuery,
                validLat(input.nearLat) ?: 0.0,
                validLng(input.nearLng) ?: 0.0,
                // Over-fetch when a category post-filter will drop rows, then re-cap.
                limit = if (category != null && query.isNotEmpty()) MAX_PLACE_RESULTS * 2 else limit,
            )
        }.getOrDefault(emptyList())
        return records
            .filter { category == null || query.isEmpty() ||
                PoiCategories.label(it.type).equals(category, ignoreCase = true) }
            .take(limit)
            .map { record ->
                record.toPlaceData(
                    address = runCatching { PoiIndex.attributesAt(record.ordinal)?.address }.getOrNull(),
                )
            }
    }
}

/** Longest query the provider will search for; longer input is truncated, not rejected. */
private const val MAX_QUERY_CHARS = 200

/** Clamp a caller-supplied limit to `1..[MAX_PLACE_RESULTS]`; non-positive means default. */
internal fun clampPlaceLimit(limit: Int, default: Int): Int =
    if (limit <= 0) default else limit.coerceAtMost(MAX_PLACE_RESULTS)

/** A latitude is usable only inside WGS84 range; anything else is no bias, not an error. */
internal fun validLat(lat: Double?): Double? = lat?.takeIf { it in -90.0..90.0 }

/** A longitude is usable only inside WGS84 range; anything else is no bias, not an error. */
internal fun validLng(lng: Double?): Double? = lng?.takeIf { it in -180.0..180.0 }

/** Map one index record to the capped wire row; [address] comes from the attribute sidecar. */
internal fun PoiIndex.PoiRecord.toPlaceData(address: String?): PlaceData = PlaceData(
    id = "poi:$latE7:$lonE7:${name.hashCode()}",
    name = name.take(MAX_PLACE_TEXT_CHARS),
    address = address?.take(MAX_PLACE_TEXT_CHARS),
    lat = lat,
    lng = lon,
    category = PoiCategories.label(type),
)
