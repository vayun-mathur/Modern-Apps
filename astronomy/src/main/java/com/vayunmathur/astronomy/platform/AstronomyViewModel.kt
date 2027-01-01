package com.vayunmathur.astronomy.platform

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.vayunmathur.astronomy.R
import com.vayunmathur.astronomy.data.CatalogRepository
import com.vayunmathur.astronomy.data.model.SatelliteEntry
import com.vayunmathur.astronomy.domain.engine.AltAz
import com.vayunmathur.astronomy.domain.engine.RaDec
import com.vayunmathur.astronomy.domain.engine.RiseSetCalculator
import com.vayunmathur.astronomy.domain.engine.SatellitePass
import com.vayunmathur.astronomy.domain.engine.SatelliteState
import com.vayunmathur.astronomy.domain.engine.TimeEngine
import com.vayunmathur.astronomy.domain.engine.toRad
import com.vayunmathur.astronomy.domain.projection.ViewState
import com.vayunmathur.astronomy.platform.sensor.LocationProvider
import com.vayunmathur.library.sensor.DeviceOrientation
import com.vayunmathur.library.sensor.OrientationManager
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** The observer's geographic position in degrees and radians, with altitude in metres. */
data class ObserverLocation(
    val latRad: Double,
    val lonRad: Double,
    val latDeg: Double,
    val lonDeg: Double,
    val altM: Double = 0.0,
)

/** How the sky-map view center is determined. */
sealed interface CenterOption {
    /** Center follows the device pointing direction. */
    data object DevicePointing : CenterOption

    /** Center is fixed at an explicit azimuth and altitude. */
    data class Manual(
        val azRad: Double,
        val altRad: Double,
    ) : CenterOption

    /** Center is locked to a selected object at an explicit azimuth and altitude. */
    data class TargetObject(
        val objectId: String,
        val azRad: Double,
        val altRad: Double,
    ) : CenterOption
}

/** A catalog star placed in the sky for the current time and observer. */
data class VisibleStar(
    val star: com.vayunmathur.astronomy.data.model.Star,
    val altAz: AltAz,
    val raDec: RaDec,
)

/** A planet placed in the sky for the current time and observer. */
data class VisiblePlanet(
    val id: String,
    val name: String,
    val altAz: AltAz,
    val raDec: RaDec,
    val mag: Double?,
    val distanceAu: Double,
)

/** The Sun placed in the sky for the current time and observer. */
data class VisibleSun(
    val altAz: AltAz,
    val raDec: RaDec,
    val distanceAu: Double,
)

/** The Moon placed in the sky, with its phase and illumination. */
data class VisibleMoon(
    val altAz: AltAz,
    val raDec: RaDec,
    val phase: Double,
    val illumination: Double,
    val ageDays: Double,
)

/** A deep-sky object placed in the sky for the current time and observer. */
data class VisibleDeepSky(
    val obj: com.vayunmathur.astronomy.data.model.DeepSkyObject,
    val altAz: AltAz,
    val raDec: RaDec,
)

/** An artificial Earth satellite propagated for the current time and observer. */
data class VisibleSatellite(
    val entry: SatelliteEntry,
    val state: SatelliteState,
)

/** Whether constellation lines and artwork are hidden, lines-only, or combined. */
enum class ConstellationMode { OFF, LINES, LINES_AND_ART }

/** One anchor of a constellation figure: the image pixel and where it currently sits on the sky. */
data class VisibleArtAnchor(
    val srcX: Float,
    val srcY: Float,
    val altAz: AltAz,
)

/** A constellation figure placed in the sky via its resolved anchors. */
data class VisibleArt(
    val abbr: String,
    val image: String,
    val anchors: List<VisibleArtAnchor>,
)

/** The fully computed sky at one instant for one observer. */
@OptIn(ExperimentalTime::class)
data class VisibleSky(
    val stars: List<VisibleStar> = emptyList(),
    val planets: List<VisiblePlanet> = emptyList(),
    val sun: VisibleSun? = null,
    val moon: VisibleMoon? = null,
    val deepSky: List<VisibleDeepSky> = emptyList(),
    val satellites: List<VisibleSatellite> = emptyList(),
    val lstRad: Double = 0.0,
    val jd: Double = 0.0,
    val observer: ObserverLocation? = null,
    val time: Instant = Clock.System.now(),
    val constellations: List<ConstellationLine> = emptyList(),
    val art: List<VisibleArt> = emptyList(),
)

/** A constellation's stick-figure segments as star-id polylines for drawing. */
data class ConstellationLine(
    val abbr: String,
    val name: String,
    val segments: List<List<Int>>,
)

/** One sampled point of an object's path: Julian date with horizontal and equatorial positions. */
data class TrajectoryPoint(
    val jd: Double,
    val altAz: AltAz,
    val raDec: RaDec,
)

/** One search hit: stable id, display title and subtitle, and optional equatorial position. */
data class SearchResult(
    val id: String,
    val title: String,
    val subtitle: String,
    val raDec: Pair<Double, Double>?,
)

/** ViewModel owning the computed sky, observer, time, and settings state for the screens. */
@OptIn(ExperimentalTime::class)
class AstronomyViewModel
    @JvmOverloads
    constructor(
        app: Application,
        private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    ) : AndroidViewModel(app),
        SkyMapActions,
        SearchActions,
        SettingsActions {
        private companion object {
            const val TICKER_DELAY_MS = 1000L
            const val STATE_SELECTED_OBJECT_ID = "selected_object_id"
            const val STATE_SIM_TIME_MS = "sim_time_ms"
            const val STATE_IS_LIVE = "is_live"
            const val STATE_IS_AR_MODE = "is_ar_mode"
        }

        private val context = getApplication<Application>()
        val catalog = CatalogRepository(context)
        private var starIndex: Map<Int, com.vayunmathur.astronomy.data.model.Star> = emptyMap()
        private val ds = DataStoreUtils.getInstance(context)
        private val prefs = AstronomyPrefs(ds, viewModelScope)
        internal val orientationMgr = OrientationManager(context)

        // Tracks preference keys mutated during this session so asynchronous cold-start
        // DataStore hydration never overwrites a setting the user just changed.
        private val mutatedPrefs = mutableSetOf<String>()

        private val restoredIsLive = savedStateHandle.get<Boolean>(STATE_IS_LIVE) ?: true
        private val restoredSimTime =
            savedStateHandle
                .get<Long>(STATE_SIM_TIME_MS)
                ?.takeIf { !restoredIsLive }
                ?.let { Instant.fromEpochMilliseconds(it) }
                ?: Clock.System.now()

        private val _simTime = MutableStateFlow(restoredSimTime)
        val simTime: StateFlow<Instant> = _simTime
        private val _isLive = MutableStateFlow(restoredIsLive)
        val isLive: StateFlow<Boolean> = _isLive
        private val _observer = MutableStateFlow<ObserverLocation?>(null)
        val observer: StateFlow<ObserverLocation?> = _observer
        private val _deviceOrientation = MutableStateFlow<DeviceOrientation?>(null)
        val deviceOrientation: StateFlow<DeviceOrientation?> = _deviceOrientation
        private val _viewCenter = MutableStateFlow<CenterOption>(CenterOption.Manual(0.0, 45.0.toRad()))
        val viewCenter: StateFlow<CenterOption> = _viewCenter
        private val _fovDeg = MutableStateFlow(ViewState.DEFAULT_FOV_DEG)
        val fovDeg: StateFlow<Float> = _fovDeg

        private val _constellationMode = MutableStateFlow(ConstellationMode.LINES)
        val constellationMode: StateFlow<ConstellationMode> = _constellationMode
        private val _showGrid = MutableStateFlow(AstronomyPrefs.DEFAULT_SHOW_GRID)
        val showGrid: StateFlow<Boolean> = _showGrid
        private val _showDeepSky = MutableStateFlow(AstronomyPrefs.DEFAULT_SHOW_DEEP)
        val showDeepSky: StateFlow<Boolean> = _showDeepSky
        private val _showPlanets = MutableStateFlow(AstronomyPrefs.DEFAULT_SHOW_PLANETS)
        val showPlanets: StateFlow<Boolean> = _showPlanets
        private val _showSatellites = MutableStateFlow(AstronomyPrefs.DEFAULT_SHOW_SATELLITES)
        val showSatellites: StateFlow<Boolean> = _showSatellites
        private val _magLimit = MutableStateFlow(AstronomyPrefs.DEFAULT_MAG_LIMIT)
        val magLimit: StateFlow<Float> = _magLimit
        private val _nightMode = MutableStateFlow(AstronomyPrefs.DEFAULT_NIGHT_MODE)
        val nightMode: StateFlow<Boolean> = _nightMode
        private val _devicePointingEnabled = MutableStateFlow(false)
        val devicePointingEnabled: StateFlow<Boolean> = _devicePointingEnabled

        // Per request: always show below horizon (full sphere), no still mode
        private val _showBelowHorizon = MutableStateFlow(AstronomyPrefs.DEFAULT_SHOW_BELOW)
        val showBelowHorizon: StateFlow<Boolean> = _showBelowHorizon

        private val _selectedObjectId =
            MutableStateFlow<String?>(savedStateHandle.get<String>(STATE_SELECTED_OBJECT_ID))
        val selectedObjectId: StateFlow<String?> = _selectedObjectId
        private val _isArMode =
            MutableStateFlow(savedStateHandle.get<Boolean>(STATE_IS_AR_MODE) ?: false)
        val isArMode: StateFlow<Boolean> = _isArMode
        private val _trajectory = MutableStateFlow<List<TrajectoryPoint>>(emptyList())
        val trajectory: StateFlow<List<TrajectoryPoint>> = _trajectory
        private val _catalogReady = MutableStateFlow(false)
        val catalogReady: StateFlow<Boolean> = _catalogReady
        private val _riseSet = MutableStateFlow<RiseSetCalculator.RiseTransitSet?>(null)
        val riseSet: StateFlow<RiseSetCalculator.RiseTransitSet?> = _riseSet
        private val _satellitePasses = MutableStateFlow<List<SatellitePass>?>(null)
        val satellitePasses: StateFlow<List<SatellitePass>?> = _satellitePasses

        // _magLimit is an input to computeVisibleSky (it filters the star list), so it
        // must be one of the combined flows: without it, changing the magnitude limit in
        // Settings only took effect on the next one-second tick, and never while paused.
        val visibleSky: StateFlow<VisibleSky> =
            combine(_simTime, _observer, _catalogReady, _magLimit) { time, obs, ready, magLim ->
                if (!ready || obs == null) {
                    VisibleSky(observer = obs, time = time, jd = TimeEngine.instantToJulianDate(time))
                } else {
                    computeVisibleSky(catalog, starIndex, time, obs, magLim.toDouble())
                }
            }.flowOn(Dispatchers.Default)
                .stateIn(viewModelScope, SharingStarted.Eagerly, VisibleSky())

        private var tickerJob: Job? = null
        private var locationJob: Job? = null
        private var trajectoryJob: Job? = null
        private var riseSetJob: Job? = null

        // The device orientation captured when the user took manual control of the view by
        // panning; null while the sensors (or an explicit non-gesture mode change) own the
        // view. A phone rotation of REENGAGE_ROTATION_DEG or more hands the view back.
        private var manualAnchorOrientation: DeviceOrientation? = null

        private val prefsTargets =
            PrefsTargets(
                constellationMode = _constellationMode,
                showGrid = _showGrid,
                showDeepSky = _showDeepSky,
                showPlanets = _showPlanets,
                showSatellites = _showSatellites,
                magLimit = _magLimit,
                nightMode = _nightMode,
                showBelowHorizon = _showBelowHorizon,
                fovDeg = _fovDeg,
                observer = _observer,
            )

        init {
            if (applyPrefsSnapshot(prefsTargets, prefs.load(), onlyUntouched = false, mutatedPrefs)) {
                refreshSelectedObjectData()
            }
            _devicePointingEnabled.value = true
            _viewCenter.value = CenterOption.DevicePointing
            viewModelScope.launch {
                if (applyPrefsSnapshot(prefsTargets, prefs.loadAwait(), onlyUntouched = true, mutatedPrefs)) {
                    refreshSelectedObjectData()
                }
            }
            viewModelScope.launch {
                catalog.loadAll()
                starIndex = catalog.stars.associateBy { it.id }
                _catalogReady.value = true
                // An object can be selected (or restored from SavedStateHandle) before the
                // catalog lands; refresh its derived data now that providers can resolve it.
                refreshSelectedObjectData()
            }
            viewModelScope.launch {
                orientationMgr.orientation.collect { onOrientationSample(it) }
            }
            onLifecycleResume()
            locationJob =
                viewModelScope.launch {
                    if (!LocationProvider.hasPermission(context)) return@launch
                    val loc = fetchObserverLocation(context)
                    if (loc != null) {
                        val latDeg = loc.latitude
                        val lonDeg = loc.longitude
                        mutatedPrefs += AstronomyPrefs.KEY_LAT
                        mutatedPrefs += AstronomyPrefs.KEY_LON
                        _observer.value = ObserverLocation(latDeg.toRad(), lonDeg.toRad(), latDeg, lonDeg, loc.altitude)
                        prefs.saveDouble(AstronomyPrefs.KEY_LAT, latDeg)
                        prefs.saveDouble(AstronomyPrefs.KEY_LON, lonDeg)
                        orientationMgr.updateLocation(latDeg, lonDeg, loc.altitude.toFloat())
                        refreshSelectedObjectData()
                    } else {
                        _observer.value?.let { obs -> orientationMgr.updateLocation(obs.latDeg, obs.lonDeg) }
                    }
                }
        }

        fun getRaDecProvider(objectId: String): (Double) -> RaDec = buildRaDecProvider(catalog, objectId)

        override fun selectObject(id: String) {
            _selectedObjectId.value = id
            savedStateHandle[STATE_SELECTED_OBJECT_ID] = id
            refreshSelectedObjectData()
        }

        override fun clearSelection() {
            _selectedObjectId.value = null
            savedStateHandle[STATE_SELECTED_OBJECT_ID] = null
            trajectoryJob?.cancel()
            riseSetJob?.cancel()
            _trajectory.value = emptyList()
            _riseSet.value = null
            _satellitePasses.value = null
        }

        override fun enableAr(enabled: Boolean) {
            _isArMode.value = enabled
            savedStateHandle[STATE_IS_AR_MODE] = enabled
            if (enabled) {
                manualAnchorOrientation = null
                _viewCenter.value = CenterOption.DevicePointing
                _devicePointingEnabled.value = true
                orientationMgr.refresh()
            }
        }

        override fun setShowConstellations(mode: ConstellationMode) {
            mutatedPrefs += AstronomyPrefs.KEY_CONST_MODE
            _constellationMode.value = mode
            prefs.saveString(AstronomyPrefs.KEY_CONST_MODE, mode.name)
        }

        override fun setShowGrid(v: Boolean) {
            mutatedPrefs += AstronomyPrefs.KEY_SHOW_GRID
            _showGrid.value = v
            prefs.saveBool(AstronomyPrefs.KEY_SHOW_GRID, v)
        }

        override fun setShowDeepSky(v: Boolean) {
            mutatedPrefs += AstronomyPrefs.KEY_SHOW_DEEP
            _showDeepSky.value = v
            prefs.saveBool(AstronomyPrefs.KEY_SHOW_DEEP, v)
        }

        override fun setShowPlanets(v: Boolean) {
            mutatedPrefs += AstronomyPrefs.KEY_SHOW_PLANETS
            _showPlanets.value = v
            prefs.saveBool(AstronomyPrefs.KEY_SHOW_PLANETS, v)
        }

        override fun setShowSatellites(v: Boolean) {
            mutatedPrefs += AstronomyPrefs.KEY_SHOW_SATELLITES
            _showSatellites.value = v
            prefs.saveBool(AstronomyPrefs.KEY_SHOW_SATELLITES, v)
        }

        override fun setNightMode(v: Boolean) {
            mutatedPrefs += AstronomyPrefs.KEY_NIGHT_MODE
            _nightMode.value = v
            prefs.saveBool(AstronomyPrefs.KEY_NIGHT_MODE, v)
        }

        /**
         * Resumes sensor tracking (when enabled) and the live-sky ticker on lifecycle
         * resume or window-focus regain. A transient sensor registration failure at start
         * is retried automatically; already-running sensors and ticker are untouched.
         */
        fun onLifecycleResume() {
            if (_devicePointingEnabled.value) orientationMgr.refresh()
            if (tickerJob?.isActive != true) {
                tickerJob =
                    viewModelScope.launch {
                        while (true) {
                            if (_isLive.value) {
                                _simTime.value = Clock.System.now()
                            }
                            delay(TICKER_DELAY_MS)
                        }
                    }
            }
        }

        /**
         * Pauses orientation sensors and the background sky ticker when the sky screen
         * leaves the foreground, preventing battery drain while backgrounded or off-screen.
         */
        fun onLifecyclePause() {
            orientationMgr.stop()
            tickerJob?.cancel()
            tickerJob = null
        }

        fun setDevicePointing(v: Boolean) {
            manualAnchorOrientation = null
            _devicePointingEnabled.value = v
            prefs.saveBool(AstronomyPrefs.KEY_DEVICE_POINTING, v)
            if (v) {
                orientationMgr.start()
                _viewCenter.value = CenterOption.DevicePointing
            } else {
                orientationMgr.stop()
                _viewCenter.value = CenterOption.Manual(0.0, 45.0.toRad())
            }
        }

        override fun setShowBelowHorizon(v: Boolean) {
            mutatedPrefs += AstronomyPrefs.KEY_SHOW_BELOW
            _showBelowHorizon.value = v
            prefs.saveBool(AstronomyPrefs.KEY_SHOW_BELOW, v)
        }

        override fun setMagLimit(v: Float) {
            if (!v.isFinite()) return
            val clamped = v.coerceIn(AstronomyPrefs.MIN_MAG_LIMIT, AstronomyPrefs.MAX_MAG_LIMIT)
            mutatedPrefs += AstronomyPrefs.KEY_MAG_LIMIT
            _magLimit.value = clamped
            prefs.saveDouble(AstronomyPrefs.KEY_MAG_LIMIT, clamped.toDouble())
        }

        /**
         * Zoom-only entry point (Settings slider and pinch-zoom while the device orientation
         * drives the center): changes the field of view and nothing else.
         */
        override fun setFov(v: Float) {
            val clamped = ViewState.clampFov(v)
            mutatedPrefs += AstronomyPrefs.KEY_FOV
            _fovDeg.value = clamped
            prefs.saveDouble(AstronomyPrefs.KEY_FOV, clamped.toDouble())
        }

        /** Handles one orientation sample, re-engaging sensor tracking after a large manual turn. */
        internal fun onOrientationSample(orientation: DeviceOrientation?) {
            _deviceOrientation.value = orientation
            if (_viewCenter.value is CenterOption.Manual &&
                shouldReengageTracking(manualAnchorOrientation, orientation)
            ) {
                manualAnchorOrientation = null
                _viewCenter.value = CenterOption.DevicePointing
            }
        }

        override fun setView(
            centerAzRad: Double,
            centerAltRad: Double,
            fovDeg: Float,
        ) {
            if (_viewCenter.value is CenterOption.DevicePointing) {
                manualAnchorOrientation = _deviceOrientation.value
            }
            _viewCenter.value =
                CenterOption.Manual(
                    centerAzRad,
                    centerAltRad.coerceIn(-Math.PI / 2, Math.PI / 2),
                )
            setFov(fovDeg)
        }

        override fun setManualLocation(
            latDeg: Double,
            lonDeg: Double,
        ) {
            val valid =
                latDeg.isFinite() &&
                    lonDeg.isFinite() &&
                    latDeg in AstronomyPrefs.MIN_LAT_DEG..AstronomyPrefs.MAX_LAT_DEG &&
                    lonDeg in AstronomyPrefs.MIN_LON_DEG..AstronomyPrefs.MAX_LON_DEG
            if (!valid) return
            mutatedPrefs += AstronomyPrefs.KEY_LAT
            mutatedPrefs += AstronomyPrefs.KEY_LON
            _observer.value = ObserverLocation(latDeg.toRad(), lonDeg.toRad(), latDeg, lonDeg)
            prefs.saveDouble(AstronomyPrefs.KEY_LAT, latDeg)
            prefs.saveDouble(AstronomyPrefs.KEY_LON, lonDeg)
            orientationMgr.updateLocation(latDeg, lonDeg)
            refreshSelectedObjectData()
        }

        override fun refreshLocation() {
            locationJob?.cancel()
            locationJob =
                viewModelScope.launch {
                    if (!LocationProvider.hasPermission(context)) {
                        AppMessages.show(context.getString(R.string.location_unavailable))
                        return@launch
                    }
                    val loc = fetchObserverLocation(context)
                    if (loc != null) {
                        val latDeg = loc.latitude
                        val lonDeg = loc.longitude
                        mutatedPrefs += AstronomyPrefs.KEY_LAT
                        mutatedPrefs += AstronomyPrefs.KEY_LON
                        _observer.value = ObserverLocation(latDeg.toRad(), lonDeg.toRad(), latDeg, lonDeg, loc.altitude)
                        prefs.saveDouble(AstronomyPrefs.KEY_LAT, latDeg)
                        prefs.saveDouble(AstronomyPrefs.KEY_LON, lonDeg)
                        orientationMgr.updateLocation(latDeg, lonDeg, loc.altitude.toFloat())
                        refreshSelectedObjectData()
                    } else {
                        _observer.value?.let { obs -> orientationMgr.updateLocation(obs.latDeg, obs.lonDeg) }
                        AppMessages.show(context.getString(R.string.location_unavailable))
                    }
                }
        }

        override fun setTime(
            instant: Instant,
            live: Boolean,
        ) {
            _simTime.value = instant
            _isLive.value = live
            savedStateHandle[STATE_SIM_TIME_MS] = instant.toEpochMilliseconds()
            savedStateHandle[STATE_IS_LIVE] = live
            refreshSelectedObjectData()
        }

        fun setLiveNow() {
            val now = Clock.System.now()
            _simTime.value = now
            _isLive.value = true
            savedStateHandle[STATE_SIM_TIME_MS] = now.toEpochMilliseconds()
            savedStateHandle[STATE_IS_LIVE] = true
            refreshSelectedObjectData()
        }

        private fun refreshSelectedObjectData() {
            val id = _selectedObjectId.value ?: return
            val obs = _observer.value ?: return
            val time = _simTime.value
            trajectoryJob?.cancel()
            trajectoryJob =
                viewModelScope.launch(Dispatchers.Default) {
                    _trajectory.value = computeObjectTrajectory(catalog, id, time, obs)
                }
            riseSetJob?.cancel()
            if (id.startsWith("SAT_")) {
                _riseSet.value = null
                _satellitePasses.value = null
                riseSetJob =
                    viewModelScope.launch(Dispatchers.Default) {
                        _satellitePasses.value = computeSatellitePasses(catalog, id, time, obs)
                    }
            } else {
                _satellitePasses.value = null
                riseSetJob =
                    viewModelScope.launch(Dispatchers.Default) {
                        _riseSet.value = computeObjectRiseSet(catalog, id, time, obs)
                    }
            }
        }

        override fun search(query: String): List<SearchResult> = searchCatalog(context, catalog, query)

        override fun onCleared() {
            onLifecyclePause()
            locationJob?.cancel()
            trajectoryJob?.cancel()
            riseSetJob?.cancel()
        }
    }

private class PrefsTargets(
    val constellationMode: MutableStateFlow<ConstellationMode>,
    val showGrid: MutableStateFlow<Boolean>,
    val showDeepSky: MutableStateFlow<Boolean>,
    val showPlanets: MutableStateFlow<Boolean>,
    val showSatellites: MutableStateFlow<Boolean>,
    val magLimit: MutableStateFlow<Float>,
    val nightMode: MutableStateFlow<Boolean>,
    val showBelowHorizon: MutableStateFlow<Boolean>,
    val fovDeg: MutableStateFlow<Float>,
    val observer: MutableStateFlow<ObserverLocation?>,
)

private fun applyPrefsSnapshot(
    targets: PrefsTargets,
    snapshot: AstronomyPrefsSnapshot,
    onlyUntouched: Boolean,
    mutatedPrefs: Set<String>,
): Boolean {
    fun <T> applyIfAllowed(
        key: String,
        target: MutableStateFlow<T>,
        value: T,
    ) {
        if (!onlyUntouched || key !in mutatedPrefs) target.value = value
    }
    applyIfAllowed(AstronomyPrefs.KEY_CONST_MODE, targets.constellationMode, snapshot.constellationMode)
    applyIfAllowed(AstronomyPrefs.KEY_SHOW_GRID, targets.showGrid, snapshot.showGrid)
    applyIfAllowed(AstronomyPrefs.KEY_SHOW_DEEP, targets.showDeepSky, snapshot.showDeepSky)
    applyIfAllowed(AstronomyPrefs.KEY_SHOW_PLANETS, targets.showPlanets, snapshot.showPlanets)
    applyIfAllowed(AstronomyPrefs.KEY_SHOW_SATELLITES, targets.showSatellites, snapshot.showSatellites)
    applyIfAllowed(AstronomyPrefs.KEY_MAG_LIMIT, targets.magLimit, snapshot.magLimit)
    applyIfAllowed(AstronomyPrefs.KEY_NIGHT_MODE, targets.nightMode, snapshot.nightMode)
    applyIfAllowed(AstronomyPrefs.KEY_SHOW_BELOW, targets.showBelowHorizon, snapshot.showBelowHorizon)
    applyIfAllowed(AstronomyPrefs.KEY_FOV, targets.fovDeg, snapshot.fovDeg)
    val latDeg = snapshot.latDeg
    val lonDeg = snapshot.lonDeg
    val canRestoreLocation =
        !onlyUntouched || (targets.observer.value == null && AstronomyPrefs.KEY_LAT !in mutatedPrefs)
    if (canRestoreLocation && latDeg != null && lonDeg != null) {
        targets.observer.value = ObserverLocation(latDeg.toRad(), lonDeg.toRad(), latDeg, lonDeg, 0.0)
        return true
    }
    return false
}
