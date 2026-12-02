package com.vayunmathur.library.intents.maps

import kotlinx.serialization.Serializable

/**
 * Shared wire types for maps' place assistant intents
 * ([SearchPlacesIntent][com.vayunmathur.maps.intents.SearchPlacesIntent] and
 * [SavedPlacesIntent][com.vayunmathur.maps.intents.SavedPlacesIntent]) — a co-signed caller
 * (OpenAssistant) resolves a place name to coordinates it can chain into `get_directions` /
 * `get_ride_estimate`, or reads the user's saved places back as summaries.
 *
 * Capped by contract, provider-side: at most [MAX_PLACE_RESULTS] rows, and [PlaceData.name] /
 * [PlaceData.address] at most [MAX_PLACE_TEXT_CHARS] chars each. Thin and UI-free; every field
 * has a default so older/newer callers can omit fields without breaking decode (library
 * DTO-compat rule).
 */
/** Hard result cap for both place tools; the provider clamps every limit to `1..MAX`. */
const val MAX_PLACE_RESULTS = 10

/** Per-field text cap for [PlaceData.name] and [PlaceData.address]. */
const val MAX_PLACE_TEXT_CHARS = 120

/** Default result count for [MapsPlaceSearchQuery] when the caller omits [limit]. */
const val DEFAULT_PLACE_LIMIT = 5

/**
 * Text place search: [query] is a place name or a category word (e.g. "coffee");
 * [nearLat]/[nearLng] optionally bias ranking towards a point the caller already holds
 * (never read from family location); [category] optionally filters by category label.
 */
@Serializable
data class MapsPlaceSearchQuery(
    val query: String = "",
    val nearLat: Double? = null,
    val nearLng: Double? = null,
    val category: String? = null,
    val limit: Int = DEFAULT_PLACE_LIMIT,
)

/** The user's saved (starred + listed) places, optionally name-filtered by [query]. */
@Serializable
data class SavedPlacesQuery(
    val query: String? = null,
    val limit: Int = MAX_PLACE_RESULTS,
)

/**
 * One place as the assistant sees it: a short stable [id], capped [name]/[address], and the
 * coordinates a follow-up directions/ride call needs. No phone, hours, photos, or ratings —
 * summaries only.
 */
@Serializable
data class PlaceData(
    val id: String = "",
    val name: String = "",
    val address: String? = null,
    val lat: Double = 0.0,
    val lng: Double = 0.0,
    val category: String? = null,
)
