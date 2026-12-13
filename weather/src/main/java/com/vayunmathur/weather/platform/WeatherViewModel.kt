package com.vayunmathur.weather.platform

import android.app.Application
import androidx.glance.appwidget.updateAll
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.friendlyError
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.weather.R
import com.vayunmathur.weather.data.SavedLocation
import com.vayunmathur.weather.data.WeatherCache
import com.vayunmathur.weather.data.WeatherPrefs
import com.vayunmathur.weather.data.WeatherRefreshWorker
import com.vayunmathur.weather.data.WeatherRepository
import com.vayunmathur.weather.data.weatherJson
import com.vayunmathur.weather.domain.SelectedDateOrTime
import com.vayunmathur.weather.domain.roundCoord
import com.vayunmathur.weather.network.AirQualityResponse
import com.vayunmathur.weather.network.ForecastResponse
import com.vayunmathur.weather.network.WeatherApi
import com.vayunmathur.weather.network.WxBundle
import com.vayunmathur.weather.network.toAirQuality
import com.vayunmathur.weather.network.toForecastResponse
import com.vayunmathur.weather.sync.WearWeatherSync
import com.vayunmathur.weather.widget.WeatherBlobGlanceWidget
import com.vayunmathur.weather.widget.WeatherGlanceWidget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Immutable value describing forecast ui state. */
data class ForecastUiState(
    val forecast: ForecastResponse? = null,
    val airQuality: AirQualityResponse? = null,
    val refreshing: Boolean = false,
    val error: String? = null,
    val fetchedAtEpochMs: Long = 0,
)

/** View model for the weather screen: holds UI state and handles its actions. */
class WeatherViewModel(
    application: Application,
    private val repository: WeatherRepository,
    // Test seam: the bundle fetch, so unit tests can force the offline path
    // instead of depending on the ambient network being unreachable (on a
    // box with internet the old tests' "network failure" never happened and
    // live data flowed into assertions). Production uses WeatherApi.
    private val bundleFetcher: suspend (Double, Double) -> WxBundle = { lat, lon ->
        WeatherApi.bundle(lat, lon)
    },
) : AndroidViewModel(application),
    WeatherActions {
    /** The app's only preferences owner; the settings page binds through it. */
    val prefs: WeatherPrefs = WeatherPrefs(application)

    /** Background hourly refresh setting; true until the user turns it off. */
    val backgroundRefresh: StateFlow<Boolean> =
        prefs.backgroundRefresh
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    fun setBackgroundRefresh(enabled: Boolean) {
        viewModelScope.launch { prefs.setBackgroundRefresh(enabled) }
    }

    private val locationsFlow = repository.locations
    private val _savedLocations = MutableStateFlow<List<SavedLocation>?>(null)
    val savedLocations: StateFlow<List<SavedLocation>?> = _savedLocations.asStateFlow()

    private val _hasLoaded = MutableStateFlow(false)

    /**
     * Flips true once Room emits its initial saved-locations snapshot (and
     * hydrates any cached forecast for the first location), even when no
     * locations are saved yet. Never inferred from `isNotEmpty()`.
     */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    private val _forecasts = MutableStateFlow<Map<Long, ForecastUiState>>(emptyMap())
    val forecasts: StateFlow<Map<Long, ForecastUiState>> = _forecasts.asStateFlow()

    private val inFlight = mutableSetOf<Long>()

    // Serializes addLocation's check-then-insert so two rapid taps on the same
    // search result can't both slip past the duplicate check.
    private val addMutex = Mutex()

    private val _selectedDateOrTime = MutableStateFlow<SelectedDateOrTime?>(null)
    val selectedDateOrTime: StateFlow<SelectedDateOrTime?> = _selectedDateOrTime.asStateFlow()

    fun selectTime(isoTime: String) {
        _selectedDateOrTime.value = SelectedDateOrTime.Time(isoTime)
    }

    fun selectDay(isoDate: String) {
        _selectedDateOrTime.value = SelectedDateOrTime.Day(isoDate)
    }

    override fun clearSelection() {
        _selectedDateOrTime.value = null
    }

    override fun toggleTime(isoTime: String) {
        val current = _selectedDateOrTime.value
        _selectedDateOrTime.value =
            if (current is SelectedDateOrTime.Time && current.isoTime == isoTime) {
                null
            } else {
                SelectedDateOrTime.Time(isoTime)
            }
    }

    override fun toggleDay(isoDate: String) {
        val current = _selectedDateOrTime.value
        _selectedDateOrTime.value =
            if (current is SelectedDateOrTime.Day && current.isoDate == isoDate) {
                null
            } else {
                SelectedDateOrTime.Day(isoDate)
            }
    }

    init {
        viewModelScope.launch {
            locationsFlow.collect { list ->
                _savedLocations.value = list
                if (!_hasLoaded.value) {
                    try {
                        list.firstOrNull()?.let { first ->
                            hydrateInitialCache(first)
                        }
                    } finally {
                        _hasLoaded.value = true
                    }
                }
            }
        }
        // The hourly worker follows the background-refresh setting: schedule
        // while it is on, cancel while it is off (the default is on).
        viewModelScope.launch(Dispatchers.IO) {
            prefs.backgroundRefresh.collect { enabled ->
                if (enabled) {
                    WeatherRefreshWorker.scheduleHourlyRefresh(application)
                } else {
                    WeatherRefreshWorker.cancelHourlyRefresh(application)
                }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            WearWeatherSync.get(application).start()
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun hydrateInitialCache(location: SavedLocation) {
        try {
            hydrateFromCache(location)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.error(TAG, "Initial cache hydration failed for ${location.name}", e)
        }
    }

    internal fun setHasLoadedForTest(loaded: Boolean) {
        _hasLoaded.value = loaded
    }

    fun ensureForecast(
        location: SavedLocation,
        force: Boolean = false,
    ) {
        synchronized(inFlight) {
            if (location.id in inFlight) return
            val existing = _forecasts.value[location.id]
            val memStale =
                existing?.forecast == null ||
                    (System.currentTimeMillis() - existing.fetchedAtEpochMs) >= STALE_THRESHOLD_MS
            if (!force && !memStale) return
            inFlight.add(location.id)
        }

        viewModelScope.launch {
            try {
                val haveFreshCache = hydrateFromCache(location)
                if (!force && haveFreshCache) return@launch
                fetchFresh(location, notifyOnFailure = force)
            } finally {
                synchronized(inFlight) { inFlight.remove(location.id) }
            }
        }
    }

    private data class DecodedCache(
        val forecast: ForecastResponse,
        val airQuality: AirQualityResponse?,
        val fetchedAtEpochMs: Long,
    )

    private fun decodeCache(cache: WeatherCache): DecodedCache? =
        runCatching { weatherJson.decodeFromString<ForecastResponse>(cache.forecastJson) }
            .getOrNull()
            ?.let { forecast ->
                val cachedAir =
                    cache.airQualityJson?.let { json ->
                        runCatching {
                            weatherJson.decodeFromString<AirQualityResponse>(json)
                        }.getOrNull()
                    }
                DecodedCache(forecast, cachedAir, cache.fetchedAtEpochMs)
            }

    private suspend fun hydrateFromCache(location: SavedLocation): Boolean {
        if (_forecasts.value[location.id]?.forecast != null) return false
        val lat = roundCoord(location.latitude)
        val lon = roundCoord(location.longitude)
        val cache = withContext(Dispatchers.IO) { repository.getCache(lat, lon) } ?: return false
        val decoded =
            withContext(Dispatchers.Default) {
                onCacheDecodeForTest?.invoke()
                decodeCache(cache)
            } ?: return false
        _forecasts.update { current ->
            if (current[location.id]?.forecast != null) {
                current
            } else {
                current + (
                    location.id to
                        ForecastUiState(
                            forecast = decoded.forecast,
                            airQuality = decoded.airQuality,
                            refreshing = false,
                            fetchedAtEpochMs = decoded.fetchedAtEpochMs,
                        )
                )
            }
        }
        return (System.currentTimeMillis() - decoded.fetchedAtEpochMs) < STALE_THRESHOLD_MS
    }

    private data class FetchResult(
        val forecast: kotlin.Result<ForecastResponse>,
        val air: AirQualityResponse?,
    )

    // Broad catch is deliberate: bundleFetcher spans network/JSON/IO and test seams
    // that may throw undocumented RuntimeExceptions; CancellationException is rethrown.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun fetchFresh(
        location: SavedLocation,
        notifyOnFailure: Boolean = false,
    ) {
        val target =
            if (location.isCurrent) {
                refreshDeviceLocationFix(location)
            } else {
                location
            }
        _forecasts.update { current ->
            val prev = current[location.id]
            val refreshing = prev?.copy(refreshing = true) ?: ForecastUiState(refreshing = true)
            current + (location.id to refreshing)
        }
        // One bundle call carries forecast + AQ (same object, zero extra I/O).
        val bundle =
            try {
                kotlin.Result.success(bundleFetcher(target.latitude, target.longitude))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                kotlin.Result.failure(e)
            }
        val fetched =
            withContext(Dispatchers.Default) {
                FetchResult(
                    forecast = bundle.map { it.toForecastResponse() },
                    air = bundle.map { it.toAirQuality() }.getOrNull(),
                )
            }
        applyFetched(location, target, fetched, notifyOnFailure)
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun updateWidgets() {
        val app = getApplication<Application>()
        if (FormFactor.isWatch(app)) return
        try {
            WeatherGlanceWidget().updateAll(app)
            WeatherBlobGlanceWidget().updateAll(app)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.status(TAG, "Widget refresh failed: ${e.message}")
        }
    }

    private suspend fun applyFetched(
        location: SavedLocation,
        target: SavedLocation,
        fetched: FetchResult,
        notifyOnFailure: Boolean = false,
    ) {
        val airQuality = fetched.air
        fetched.forecast
            .onSuccess { fresh ->
                val now = System.currentTimeMillis()
                val resolvedAir = airQuality ?: _forecasts.value[location.id]?.airQuality
                withContext(Dispatchers.IO) {
                    repository.writeForecastCache(
                        target.latitude,
                        target.longitude,
                        fresh,
                        resolvedAir,
                        now,
                    )
                }
                _forecasts.update { current ->
                    current + (
                        location.id to
                            ForecastUiState(
                                forecast = fresh,
                                airQuality = resolvedAir,
                                refreshing = false,
                                error = null,
                                fetchedAtEpochMs = now,
                            )
                    )
                }
                updateWidgets()
                com.vayunmathur.weather.sync.WearWeatherSync
                    .get(getApplication<Application>())
                    .onForecastRefreshed()
            }.onFailure { e ->
                val errorMessage = getApplication<Application>().friendlyError(e)
                Log.status(TAG, "Forecast fetch failed for ${location.name}: ${e.message}")
                val hadCachedForecast = _forecasts.value[location.id]?.forecast != null
                _forecasts.update { current ->
                    val prev = current[location.id]
                    current + (
                        location.id to (
                            prev?.copy(
                                airQuality = airQuality ?: prev.airQuality,
                                refreshing = false,
                                error = errorMessage,
                            ) ?: ForecastUiState(
                                airQuality = airQuality,
                                refreshing = false,
                                error = errorMessage,
                            )
                        )
                    )
                }
                if (notifyOnFailure && hadCachedForecast) {
                    AppMessages.show(errorMessage)
                }
            }
    }

    override fun refreshAll(force: Boolean) {
        for (location in savedLocations.value.orEmpty()) {
            ensureForecast(location, force)
        }
    }

    override fun deleteLocation(location: SavedLocation) {
        viewModelScope.launch {
            repository.deleteLocation(location)
            _forecasts.update { it - location.id }
            updateWidgets()
            WearWeatherSync.get(getApplication<Application>()).onForecastRefreshed()
        }
    }

    override fun reorderLocations(ordered: List<SavedLocation>) {
        viewModelScope.launch {
            ordered.forEachIndexed { index, loc ->
                if (loc.displayOrder != index) repository.setOrder(loc.id, index)
            }
            updateWidgets()
            WearWeatherSync.get(getApplication<Application>()).onForecastRefreshed()
        }
    }

    /**
     * Adds (or, for an exact-coordinate duplicate, re-selects) a location.
     * [onAdded] receives the new or existing row id so the caller can put
     * the selection in the back stack as `Route.Home(id)`.
     */
    fun addLocation(
        name: String,
        country: String,
        latitude: Double,
        longitude: Double,
        onAdded: (Long) -> Unit = {},
    ) {
        viewModelScope.launch {
            addMutex.withLock {
                val existing = repository.getLocations()
                // The same city tapped twice (or re-added after a new search)
                // arrives with bit-identical coordinates, so exact equality
                // only ever matches true duplicates — never two distinct
                // nearby places. The live-GPS row is excluded: pinning the
                // city you're standing in is deliberate, not a duplicate.
                val duplicate =
                    existing.firstOrNull {
                        !it.isCurrent && it.latitude == latitude && it.longitude == longitude
                    }
                if (duplicate != null) {
                    onAdded(duplicate.id)
                    return@withLock
                }
                val newId =
                    repository.insertLocation(
                        SavedLocation(
                            name = name,
                            country = country,
                            latitude = latitude,
                            longitude = longitude,
                            displayOrder = existing.size,
                            isCurrent = false,
                        ),
                    )
                onAdded(newId)
            }
        }
    }

    fun setCurrentLocation(
        name: String,
        latitude: Double,
        longitude: Double,
    ) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val defaultName = app.getString(R.string.current_location)
            val resolved = reverseGeocodeName(app, latitude, longitude)
            repository.replaceCurrentDeviceLocation(
                SavedLocation(
                    name = resolved?.first ?: name.ifBlank { defaultName },
                    country = resolved?.second.orEmpty(),
                    latitude = latitude,
                    longitude = longitude,
                    displayOrder = -1,
                    isCurrent = true,
                ),
            )
            updateWidgets()
            WearWeatherSync.get(app).onForecastRefreshed()
        }
    }

    private suspend fun refreshDeviceLocationFix(location: SavedLocation): SavedLocation {
        val context = getApplication<Application>()
        if (!LocationProvider.hasPermission(context)) return location
        val fix =
            withTimeoutOrNull(LOCATION_FIX_TIMEOUT_MS) {
                LocationProvider.currentLocation(context)
            } ?: return location
        val distance = FloatArray(1)
        android.location.Location.distanceBetween(
            location.latitude,
            location.longitude,
            fix.latitude,
            fix.longitude,
            distance,
        )
        if (distance[0] < MIN_LOCATION_MOVE_METERS) return location
        val resolved = reverseGeocodeName(context, fix.latitude, fix.longitude)
        if (resolved != null) repository.updateName(location.id, resolved.first, resolved.second)
        repository.updateCoordinates(location.id, fix.latitude, fix.longitude)
        return location.copy(
            name = resolved?.first ?: location.name,
            country = resolved?.second ?: location.country,
            latitude = fix.latitude,
            longitude = fix.longitude,
        )
    }

    /** Shared constants and helpers for WeatherViewModel. */
    companion object {
        private const val TAG = "WeatherViewModel"
        const val STALE_THRESHOLD_MS = 15 * 60 * 1000L
        private const val LOCATION_FIX_TIMEOUT_MS = 8_000L
        private const val MIN_LOCATION_MOVE_METERS = 500f

        @Volatile
        @androidx.annotation.VisibleForTesting
        internal var onCacheDecodeForTest: (() -> Unit)? = null
    }
}

/** Creates weather view model instances. */
class WeatherViewModelFactory(
    private val application: Application,
    private val repository: WeatherRepository,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = WeatherViewModel(application, repository) as T
}
