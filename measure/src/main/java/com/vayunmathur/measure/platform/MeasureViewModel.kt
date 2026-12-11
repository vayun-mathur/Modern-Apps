package com.vayunmathur.measure.platform

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.sensor.OrientationManager
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.measure.R
import com.vayunmathur.measure.data.MeasurePrefs
import com.vayunmathur.measure.data.model.MeasurementKind
import com.vayunmathur.measure.data.model.SavedMeasurement
import com.vayunmathur.measure.data.model.TrackingQuality
import com.vayunmathur.measure.data.model.UnitSystem
import com.vayunmathur.measure.domain.ArFlow
import com.vayunmathur.measure.domain.ArUnavailableReason
import com.vayunmathur.measure.domain.HitKind
import com.vayunmathur.measure.platform.sensor.ImuRecorder
import com.vayunmathur.measure.platform.sensor.TiltSensor
import com.vayunmathur.measure.platform.vio.VioEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Owns the sensor lifecycles and the VIO session, and implements every actions
 * interface in the UI contract so pages can stay previewable.
 */
class MeasureViewModel(
    app: Application,
) : AndroidViewModel(app),
    CompassActions,
    LevelActions,
    ArMeasureActions,
    SavedActions,
    SettingsActions,
    DiagnosticsActions {
    internal val prefs = MeasurePrefs(app, viewModelScope)
    internal val ds: DataStoreUtils get() = prefs.ds

    internal val orientationManager = OrientationManager(app)
    internal val tiltSensor = TiltSensor(app)
    internal val imuRecorder = ImuRecorder(app)

    internal val compassState = MutableStateFlow(CompassUiState())
    val compass: StateFlow<CompassUiState> = compassState

    internal val levelState = MutableStateFlow(LevelUiState())
    val level: StateFlow<LevelUiState> = levelState

    internal val rulerState = MutableStateFlow(RulerUiState())
    val ruler: StateFlow<RulerUiState> = rulerState

    internal val arState = MutableStateFlow(ArMeasureUiState())
    val ar: StateFlow<ArMeasureUiState> = arState

    internal val savedState = MutableStateFlow(SavedUiState())
    val saved: StateFlow<SavedUiState> = savedState

    internal val settingsState = MutableStateFlow(SettingsUiState())
    val settings: StateFlow<SettingsUiState> = settingsState

    internal val diagnosticsState = MutableStateFlow(DiagnosticsUiState())
    val diagnostics: StateFlow<DiagnosticsUiState> = diagnosticsState

    /** Rust VIO engine, mirrored from the AR page so reset can reach it. */
    internal var vioEngine: VioEngine? = null

    /**
     * Whether the tracking engine can run here. A seam (not a direct
     * static read) so flow tests can simulate a capable device:
     * native availability is false on every JVM test host.
     */
    internal var engineAvailable: Boolean = VioEngine.available

    internal var scanningSinceMs: Long? = null
    internal var lostSinceMs: Long? = null
    internal var unavailableReason: ArUnavailableReason? = null

    /** Hit provider seam; the page swaps in the native-backed one. */
    var hitProvider: ArHitProvider = FakeArHitProvider()

    internal var nextAnchorId = 1L
    internal var nextMeasurementId = 1L

    /** Set once the user or caller mutates any preference so cold-start hydration never overwrites it. */
    @Volatile
    internal var userMutatedPrefs = false

    init {
        loadPreferencesImpl()
        viewModelScope.launch {
            val hydrated = prefs.loadAwait()
            if (!userMutatedPrefs) {
                applyPreferencesImpl(hydrated)
            }
        }
        observeSensorsImpl()
    }

    // ---- CompassActions ----

    override fun setUseTrueNorth(v: Boolean) {
        userMutatedPrefs = true
        compassState.value = compassState.value.copy(useTrueNorth = v)
        settingsState.value = settingsState.value.copy(useTrueNorth = v)
        prefs.saveBoolean(KEY_TRUE_NORTH, v)
    }

    override fun holdBearing() {
        val s = compassState.value
        val bearing = if (s.useTrueNorth) s.azimuthTrueDeg else s.azimuthMagDeg
        compassState.value = s.copy(heldBearingDeg = bearing)
    }

    override fun clearHeldBearing() {
        compassState.value = compassState.value.copy(heldBearingDeg = null)
    }

    // ---- LevelActions ----

    override fun calibrateZero() {
        userMutatedPrefs = true
        val (pitch, roll, edge) = tiltSensor.captureZero()
        levelState.value = levelState.value.copy(isCalibrated = true)
        settingsState.value = settingsState.value.copy(levelCalibrated = true)
        prefs.saveLevelCalibration(pitch, roll, edge)
    }

    override fun clearCalibration() {
        userMutatedPrefs = true
        tiltSensor.clearCalibration()
        levelState.value = levelState.value.copy(isCalibrated = false)
        settingsState.value = settingsState.value.copy(levelCalibrated = false)
        prefs.clearLevelCalibration()
    }

    // ---- ArMeasureActions ----

    override fun placeAtReticle() {
        val hit = arState.value.reticleHit ?: return
        if (!ArFlow.canPlace(arState.value.flowState)) return
        // XR providers additionally fix the point with a world anchor;
        // the phone VIO provider does not implement the sink and its
        // anchors stay engine-tracked exactly as before.
        (hitProvider as? ArAnchorSink)?.anchor(hit)
        addResolvedAnchor(
            hit.position.x,
            hit.position.y,
            hit.position.z,
            onPlane = hit.kind == HitKind.Plane,
        )
    }

    override fun removeAnchor(id: Long) {
        val anchors = arState.value.anchors.filterNot { it.id == id }
        arState.value =
            arState.value
                .copy(anchors = anchors, polygonClosed = false)
                .recomputedImpl()
    }

    override fun undoAnchor() {
        val anchors = arState.value.anchors.dropLast(1)
        arState.value = arState.value.copy(anchors = anchors, polygonClosed = false).recomputedImpl()
    }

    override fun clearAnchors() {
        arState.value =
            arState.value.copy(
                anchors = emptyList(),
                distanceM = null,
                totalDistanceM = null,
                areaM2 = null,
                areaTrustworthy = true,
                perimeterM = null,
                polygonClosed = false,
            )
    }

    override fun closePolygon() {
        if (arState.value.anchors.size < MIN_POLYGON_ANCHORS) return
        arState.value = arState.value.copy(polygonClosed = true).recomputedImpl()
    }

    override fun saveCurrentMeasurement(label: String) {
        val s = arState.value
        val (kind, value) =
            when {
                s.polygonClosed && s.areaM2 != null -> MeasurementKind.Area to s.areaM2
                s.distanceM != null -> MeasurementKind.Distance to s.distanceM
                else -> return
            }
        val m =
            SavedMeasurement(
                id = nextMeasurementId++,
                label =
                    label.trim().ifBlank {
                        getApplication<Application>().getString(R.string.saved_default_label)
                    },
                kind = kind,
                value = value,
                recordedAtEpochMs = System.currentTimeMillis(),
            )
        savedState.value = savedState.value.copy(measurements = savedState.value.measurements + m)
    }

    override fun resetTracking() {
        // Actually reset the engine, not just the UI: without this the
        // diagnostics Reset button cleared the anchor list while the
        // engine kept its (possibly diverged) pose and map.
        vioEngine?.reset()
        clearAnchors()
        arState.value = arState.value.copy(quality = TrackingQuality.Initialising, hasPlane = false)
    }

    // ---- SavedActions ----

    override fun delete(id: Long) {
        savedState.value =
            savedState.value.copy(
                measurements = savedState.value.measurements.filterNot { it.id == id },
            )
    }

    override fun rename(
        id: Long,
        label: String,
    ) {
        val trimmed = label.trim()
        if (trimmed.isEmpty()) return
        savedState.value =
            savedState.value.copy(
                measurements =
                    savedState.value.measurements.map {
                        if (it.id == id) it.copy(label = trimmed) else it
                    },
            )
    }

    // ---- SettingsActions ----

    override fun setUnitSystem(v: UnitSystem) {
        userMutatedPrefs = true
        settingsState.value = settingsState.value.copy(unitSystem = v)
        rulerState.value = rulerState.value.copy(unitSystem = v)
        levelState.value = levelState.value.copy(unitSystem = v)
        arState.value = arState.value.copy(unitSystem = v)
        savedState.value = savedState.value.copy(unitSystem = v)
        prefs.saveBoolean(KEY_IMPERIAL, v == UnitSystem.Imperial)
    }

    override fun setUseFractionalInches(v: Boolean) {
        userMutatedPrefs = true
        settingsState.value = settingsState.value.copy(useFractionalInches = v)
        rulerState.value = rulerState.value.copy(useFractionalInches = v)
        arState.value = arState.value.copy(useFractionalInches = v)
        savedState.value = savedState.value.copy(useFractionalInches = v)
        prefs.saveBoolean(KEY_FRACTIONAL, v)
    }

    override fun setShowDiagnostics(v: Boolean) {
        userMutatedPrefs = true
        settingsState.value = settingsState.value.copy(showDiagnostics = v)
        prefs.saveBoolean(KEY_DIAGNOSTICS, v)
    }

    override fun setHapticsEnabled(v: Boolean) {
        userMutatedPrefs = true
        settingsState.value = settingsState.value.copy(hapticsEnabled = v)
        prefs.saveBoolean(KEY_HAPTICS, v)
    }

    override fun setKeepScreenOn(v: Boolean) {
        userMutatedPrefs = true
        settingsState.value = settingsState.value.copy(keepScreenOn = v)
        prefs.saveBoolean(KEY_KEEP_SCREEN_ON, v)
    }

    override fun clearLevelCalibration() = clearCalibration()

    // ---- DiagnosticsActions ----

    override fun onCleared() {
        stopSensorsImpl()
        imuRecorder.stop()
    }

    /** Tuning constants for [MeasureViewModel], including the compass tilt limit and minimum polygon size. */
    companion object {
        internal const val COMPASS_TILT_LIMIT_DEG = 35.0

        /** Anchors needed before a polygon can be closed (area/perimeter need 3+). */
        internal const val MIN_POLYGON_ANCHORS = 3
    }
}

/** Preference keys for the measure settings (owned by [MeasurePrefs]). */
internal const val KEY_IMPERIAL = MeasurePrefs.KEY_IMPERIAL
internal const val KEY_FRACTIONAL = MeasurePrefs.KEY_FRACTIONAL
internal const val KEY_TRUE_NORTH = MeasurePrefs.KEY_TRUE_NORTH
internal const val KEY_DIAGNOSTICS = MeasurePrefs.KEY_DIAGNOSTICS
internal const val KEY_HAPTICS = MeasurePrefs.KEY_HAPTICS
internal const val KEY_KEEP_SCREEN_ON = MeasurePrefs.KEY_KEEP_SCREEN_ON
internal const val KEY_LEVEL_PITCH = MeasurePrefs.KEY_LEVEL_PITCH
internal const val KEY_LEVEL_ROLL = MeasurePrefs.KEY_LEVEL_ROLL
internal const val KEY_LEVEL_EDGE = MeasurePrefs.KEY_LEVEL_EDGE
