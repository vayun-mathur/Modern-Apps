package com.vayunmathur.maps.platform
import com.vayunmathur.maps.data.PoiIndex
import com.vayunmathur.maps.data.localityAt
import com.vayunmathur.maps.data.nearest
import com.vayunmathur.maps.data.regionId
import com.vayunmathur.maps.data.PoiCategories
import com.vayunmathur.maps.data.PoiSearch

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.maps.data.RecentSearchStore
import com.vayunmathur.maps.data.SavedPlaceStore
import com.vayunmathur.maps.data.SpecificFeature
import com.vayunmathur.maps.data.osmPlace
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.vayunmathur.library.map.GeoPoint
import com.vayunmathur.library.util.DataStoreUtils
import java.util.Locale

/** The recency/favorites boost for one search; reads are in-memory, call off the main thread. */
private fun Application.searchBoost(): Map<String, Double> =
    buildSearchBoost(
        RecentSearchStore.get(this).current(),
        SavedPlaceStore(DataStoreUtils.getInstance(this)).savedInitial().map { it.name },
    )

/**
 * A single row in the search list. Results come from the offline OSM POI
 * index: a title, an optional subtitle (category) and a position, so it can
 * both fill the list row and drop a pin on the map.
 */
data class SearchResult(
    val id: String,
    val title: String,
    val subtitle: String?,
    val lat: Double,
    val lon: Double,
    val category: String?,
    /**
     * Tagged OSM boundary id from `poi_region.bin` (low 2 bits are the id
     * space), or 0 when the hit resolves to no boundary. Survives into the
     * sheet's [SpecificFeature.GenericPlace] so a region picked from search
     * masks without an admin-label upgrade round-trip.
     */
    val regionId: Long = 0L,
    /**
     * "City, State, Country" (state only where the archive has one), shown as the row's
     * trailing text; null when the archive cannot say. From the archive's boundary data,
     * never the network — see PoiIndexAdmin.kt.
     */
    val locality: String? = null,
)

/**
 * Weight a saved (starred) place carries in search ranking: the indexed search turns a
 * weight into distance credit capped just below a text-tier step from a typo, so a
 * favorite outranks an equally-matching place several times nearer while an exact match
 * still beats a familiar typo. Still only a reorder — [PoiIndex.searchByName] never
 * returns a non-match.
 */
internal const val SAVED_SEARCH_BOOST = 1_000_000.0

/**
 * The recency/favorites signal for one search: lowercased name → weight.
 *
 * Saved names come first at [SAVED_SEARCH_BOOST]; recent queries follow in
 * most-recent-first order (highest weight = most recent), so a place the user
 * keeps searching for outranks a textually identical one they never tap. Pure
 * so the weighting is unit-testable without DataStore.
 */
internal fun buildSearchBoost(
    recentQueries: List<String>,
    savedNames: List<String>,
): Map<String, Double> {
    if (recentQueries.isEmpty() && savedNames.isEmpty()) return emptyMap()
    val boost = HashMap<String, Double>()
    for (name in savedNames) {
        val key = name.lowercase()
        if (key.isNotBlank()) boost[key] = SAVED_SEARCH_BOOST
    }
    // The store dedupes most-recent-first and caps at 10; weight decays with
    // position so yesterday's query still counts, just less than today's.
    val cap = RecentSearchStore.RECENT_CAP
    recentQueries.forEachIndexed { i, q ->
        val key = q.trim().lowercase()
        if (key.isNotBlank()) boost.putIfAbsent(key, (cap - i).toDouble())
    }
    return boost
}

private fun PoiIndex.PoiRecord.toSearchResult(locality: String?) = SearchResult(
    id = "poi:$latE7:$lonE7:${name.hashCode()}",
    title = name,
    subtitle = PoiCategories.label(type),
    lat = lat,
    lon = lon,
    category = PoiCategories.label(type),
    regionId = regionId,
    // A place label's locality starts with its own name ("Oakland" -> "Oakland, California, …");
    // the row already says it.
    locality = locality?.removePrefix("$name, ")?.takeUnless { it == name },
)

/**
 * Owns the text query and result list for the maps search page.
 *
 * Results come from the offline OSM POI index ([PoiIndex.searchByName]); the map
 * centre is supplied per-query by the calling composable to bias the search. The
 * results flow is also observed by `MapPage` to draw the search-result pin layer.
 */
class MapsSearchViewModel(application: Application) : AndroidViewModel(application) {

    /** Shared constants and helpers for MapsSearchViewModel. */
    companion object {
        /**
         * Keystroke coalescing (ms) before a query hits the offline index.
         *
         * Was 250 ms, which on its own was a quarter second of dead time on every character:
         * the search was slow enough that stacking one per keystroke hurt, so typing paid for
         * it up front. With superseded searches cancelled cooperatively and serialised on
         * [searchLane] there is nothing left to protect, and the window only has to merge
         * the bursts an IME delivers (autocorrect replacing a word, a paste).
         */
        private const val SEARCH_DEBOUNCE_MS = 50L
    }

    /**
     * One lane for index searches.
     *
     * `searchJob?.cancel()` used to be the only brake, and it does not stop a blocking
     * lookup: the mapped-file walk ignored cancellation, so every superseded keystroke kept
     * reading the archive on its own `Dispatchers.IO` thread, in parallel with — and
     * competing for flash with — the search the user was actually waiting on. Now a
     * superseded search notices it was cancelled at its next checkpoint (see the `cancelled`
     * parameter of [PoiIndex.searchByName]) and the next one never runs beside it.
     */
    private val searchLane: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

    private val recentStore = RecentSearchStore.get(application)

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _results = MutableStateFlow<List<SearchResult>>(emptyList())
    val results: StateFlow<List<SearchResult>> = _results.asStateFlow()

    /**
     * Whether a search is in flight.
     *
     * The view cannot infer this. "Query is long enough and results are empty" is true both
     * while a search runs and after one comes back with nothing, and the search page read it as
     * the second — so it showed "No results found" for the whole debounce plus the offline
     * lookup plus the network round-trip, then replaced it with the results. Only the thing
     * running the search knows which it is, so it is the thing that has to say.
     */
    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching.asStateFlow()

    /** Recent queries, most-recent first, for the pre-search suggestions. */
    val recents: StateFlow<List<String>> = recentStore.recents
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), recentStore.current())

    /** In-flight search job — cancelled on each new keystroke so an older scrape
     *  doesn't race ahead of a newer one and overwrite the result list. */
    private var searchJob: Job? = null

    /**
     * Updates the search text and (asynchronously) the result list from the
     * offline OSM POI index, biased toward [nearLat],[nearLon] (the map centre).
     * Queries shorter than two characters clear the results without searching.
     *
     * Coalesced over [SEARCH_DEBOUNCE_MS] (Decision D7, shortened); the previous job is
     * cancelled on every call and stops at its next checkpoint.
     */
    fun setQuery(query: String, nearLat: Double, nearLon: Double) {
        _query.value = query
        searchJob?.cancel()
        // A "lat,lon" query is a place in itself: resolve it directly
        // instead of asking the name index, which can only answer empty.
        PoiSearch.parseCoordinateQuery(query)?.let { (lat, lon) ->
            _results.value = listOf(
                SearchResult(
                    id = "coord:$lat:$lon",
                    title = "%.5f, %.5f".format(lat, lon),
                    subtitle = null,
                    lat = lat,
                    lon = lon,
                    category = null,
                )
            )
            _searching.value = false
            return
        }
        if (query.length < 2) {
            _results.value = emptyList()
            _searching.value = false
            return
        }
        // Set before the launch, not inside it: a coroutine does not necessarily start before
        // the next recomposition, and a frame rendered in that gap is the bug all over again.
        _searching.value = true
        searchJob = viewModelScope.launch {
            val myJob = currentCoroutineContext()[Job]
            try {
                delay(SEARCH_DEBOUNCE_MS)
                // Offline OSM POI index only (P27). Addresses are not carried by
                // the index, so they resolve to empty. Any offline failure
                // (unmapped/poisoned index, decode error) is swallowed to empty.
                _results.value = withContext(searchLane) { offlineSearch(query, nearLat, nearLon) }
            } finally {
                // Only clear `_searching` if this job is still the active search: a superseded
                // cancelled job's finally must not clobber the newer job's `_searching = true`.
                if (searchJob === myJob) {
                    _searching.value = false
                }
            }
        }
    }

    /**
     * Runs the offline OSM search for [query] immediately (no debounce),
     * publishes the results so the list + map pins update, and hands back the
     * FIRST result (or null) so a caller can auto-select it programmatically.
     *
     * Used by the P17 contact-address shortcut: pick a POI name → search → open
     * the top hit without a user tap. Cancels any in-flight keystroke search
     * first so results don't race. Free-text addresses have no OSM path and
     * resolve to null.
     */
    fun searchAndSelectFirst(
        query: String,
        nearLat: Double,
        nearLon: Double,
        onFirst: suspend (SearchResult?) -> Unit,
    ) {
        _query.value = query
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            val results = withContext(searchLane) { offlineSearch(query, nearLat, nearLon) }
            _results.value = results
            onFirst(results.firstOrNull())
        }
    }

    /**
     * Resolve a free-text [address] (e.g. a picked contact postal address) to a
     * single place and hand it back — WITHOUT touching the query text or the
     * result list. The contact-address shortcut (P17/P31) opens the place
     * directly instead of going through the search box, so this must NOT set
     * [_query] or populate [_results] (that would prefill the search bar and
     * draw the search-result pins).
     *
     * Offline-only: a POI-name query resolves through the OSM index; a full
     * postal address has no OSM path and resolves to null. [onResolved] fires
     * on the main thread so the caller can safely drive
     * [SelectedFeatureViewModel.selectAndFocus].
     */
    fun resolveAndSelect(
        address: String,
        nearLat: Double,
        nearLon: Double,
        onResolved: (SpecificFeature.GenericPlace?) -> Unit,
    ) {
        if (address.isBlank()) {
            onResolved(null)
            return
        }
        viewModelScope.launch {
            // Reuse the POI-name path: named places resolve, street addresses
            // (which the OSM index doesn't carry) resolve to null.
            searchAndSelectFirst(address, nearLat, nearLon) { first ->
                onResolved(
                    first?.let {
                        osmPlace(
                            name = it.title.ifBlank { address },
                            position = GeoPoint(it.lon, it.lat),
                            poiType = null,
                            regionId = it.regionId,
                        )
                    }
                )
            }
        }
    }

    /**
     * The offline index search plus each row's locality, run on [searchLane]. Any offline
     * failure (unmapped/poisoned index, decode error) is swallowed to empty; a cancelled
     * caller makes it return early.
     */
    private suspend fun offlineSearch(
        query: String,
        nearLat: Double,
        nearLon: Double,
    ): List<SearchResult> {
        val app = getApplication<Application>()
        val context = currentCoroutineContext()
        val english = Locale.getDefault().language == Locale.ENGLISH.language
        return runCatching {
            PoiIndex.initialize(app)
            PoiIndex.searchByName(
                query, nearLat, nearLon, limit = 20, boost = app.searchBoost(),
                cancelled = { !context.isActive },
            ).map { it.toSearchResult(PoiIndex.localityAt(it.ordinal, english)) }
        }.getOrDefault(emptyList())
    }

    /** Resets the search state (keeps recents). */
    fun reset() {
        searchJob?.cancel()
        searchJob = null
        _query.value = ""
        _results.value = emptyList()
        _searching.value = false
    }

    /** Record a committed query in the recents store. */
    fun recordRecent(query: String) {
        viewModelScope.launch { recentStore.add(query) }
    }

    fun clearRecents() {
        viewModelScope.launch { recentStore.clear() }
    }

    /**
     * Build a [SpecificFeature.GenericPlace] for a picked search result. It flows
     * through the same selection path as a tapped map pin.
     *
     * The sidecar lookup matters most here: an offline result has no remote
     * enrichment coming, so without it the sheet opens with a title and nothing
     * else. It is also a mapped-file read, hence [osmPlace] and this suspend.
     */
    suspend fun toFeature(result: SearchResult): SpecificFeature.GenericPlace =
        osmPlace(
            name = result.title,
            position = GeoPoint(result.lon, result.lat),
            regionId = result.regionId,
        )

    /**
     * Reverse-geocode [lat],[lon] to the nearest offline POI and hand it back
     * as a [SpecificFeature.GenericPlace] (or null when nothing is nearby).
     * Used for "what's here?" taps on empty map. Street addresses have no OSM
     * path — the result is the nearest named POI within 250 m, or null.
     */
    fun reverseGeocode(lat: Double, lon: Double, onResult: (SpecificFeature.GenericPlace?) -> Unit) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val hit = withContext(Dispatchers.IO) {
                runCatching {
                    PoiIndex.initialize(app)
                    PoiIndex.nearest(lat, lon, limit = 1).firstOrNull()
                }.getOrNull()
            }
            onResult(
                hit?.let {
                    osmPlace(
                        name = it.name,
                        position = GeoPoint(it.lon, it.lat),
                        regionId = it.regionId,
                    )
                }
            )
        }
    }
}
