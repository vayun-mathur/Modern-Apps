package com.vayunmathur.measure.platform

import androidx.lifecycle.viewModelScope
import com.vayunmathur.measure.data.model.Anchor
import com.vayunmathur.measure.data.model.TrackingQuality
import com.vayunmathur.measure.data.model.UnitSystem
import com.vayunmathur.measure.domain.areaIsTrustworthy
import com.vayunmathur.measure.domain.lastSegmentLengthM
import com.vayunmathur.measure.domain.polylineLengthM
import com.vayunmathur.measure.domain.polygonArea
import com.vayunmathur.measure.platform.vio.VioEngine
import com.vayunmathur.measure.domain.polygonPerimeter
import kotlinx.coroutines.launch

// ------------------------------------------------------------------
// Preferences + sensor collectors + lifecycle — moved from
// MeasureViewModel.kt (TooManyFunctions split); behavior identical.
// ------------------------------------------------------------------

internal data class PreferenceValues(
    val system: UnitSystem,
    val fractional: Boolean,
    val trueNorth: Boolean,
    val diagnostics: Boolean,
    val haptics: Boolean,
    val keepOn: Boolean,
    val levelPitch: Double?,
    val levelRoll: Double?,
    val levelEdge: Double?,
)

internal fun MeasureViewModel.loadPreferenceValuesImpl(): PreferenceValues {
    val imperial = ds.getBoolean(KEY_IMPERIAL, false)
    return PreferenceValues(
        system = if (imperial) UnitSystem.Imperial else UnitSystem.Metric,
        fractional = ds.getBoolean(KEY_FRACTIONAL, true),
        trueNorth = ds.getBoolean(KEY_TRUE_NORTH, true),
        diagnostics = ds.getBoolean(KEY_DIAGNOSTICS, false),
        haptics = ds.getBoolean(KEY_HAPTICS, true),
        keepOn = ds.getBoolean(KEY_KEEP_SCREEN_ON, true),
        // Guard against NaN sentinels written by older versions on
        // calibration clear: NaN is a stored value, not an absence.
        levelPitch = ds.getDouble(KEY_LEVEL_PITCH)?.takeUnless { it.isNaN() },
        levelRoll = ds.getDouble(KEY_LEVEL_ROLL)?.takeUnless { it.isNaN() },
        levelEdge = ds.getDouble(KEY_LEVEL_EDGE)?.takeUnless { it.isNaN() },
    )
}

internal fun MeasureViewModel.applyPreferencesImpl(p: PreferenceValues) {
    if (p.levelPitch != null && p.levelRoll != null) {
        tiltSensor.setCalibration(p.levelPitch, p.levelRoll, p.levelEdge ?: 0.0)
    }

    settingsState.value = SettingsUiState(
        unitSystem = p.system,
        useFractionalInches = p.fractional,
        useTrueNorth = p.trueNorth,
        levelCalibrated = p.levelPitch != null,
        showDiagnostics = p.diagnostics,
        hapticsEnabled = p.haptics,
        keepScreenOn = p.keepOn,
    )
    compassState.value = compassState.value.copy(useTrueNorth = p.trueNorth)
    rulerState.value = rulerState.value.copy(
        unitSystem = p.system,
        useFractionalInches = p.fractional,
    )
    levelState.value = levelState.value.copy(
        unitSystem = p.system,
        isCalibrated = p.levelPitch != null,
    )
    arState.value = arState.value.copy(
        unitSystem = p.system,
        useFractionalInches = p.fractional,
    )
    savedState.value = savedState.value.copy(
        unitSystem = p.system,
        useFractionalInches = p.fractional,
    )
}

internal fun MeasureViewModel.loadPreferencesImpl() {
    applyPreferencesImpl(loadPreferenceValuesImpl())
}

internal fun MeasureViewModel.observeSensorsImpl() {
    viewModelScope.launch {
        orientationManager.orientation.collect { o ->
            if (o == null) return@collect
            compassState.value = compassState.value.copy(
                azimuthTrueDeg = o.azimuthTrueDeg,
                azimuthMagDeg = o.azimuthMagDeg,
                declinationDeg = o.declinationDeg,
                accuracy = o.accuracy,
                hasLocation = o.declinationDeg != 0.0,
            )
        }
    }
    viewModelScope.launch {
        tiltSensor.tilt.collect { t ->
            if (t == null) return@collect
            levelState.value = levelState.value.copy(
                pitchDeg = t.pitchDeg,
                rollDeg = t.rollDeg,
                edgeAngleDeg = t.edgeAngleDeg,
                isFlat = t.isFlat,
                orientation = t.orientation,
                uiRotationDeg = t.uiRotationDeg,
            )
            // Gravity-derived tilt, not the orientation pitch: OrientationManager's
            // remap targets the AR "window" model, where a phone lying flat reads
            // near -90 rather than 0, which would keep this warning permanently on.
            compassState.value = compassState.value.copy(
                tiltWarning = kotlin.math.abs(t.pitchDeg) > MeasureViewModel.COMPASS_TILT_LIMIT_DEG ||
                    kotlin.math.abs(t.rollDeg) > MeasureViewModel.COMPASS_TILT_LIMIT_DEG,
            )
        }
    }
}

// ------------------------------------------------------------------
// Sensor lifecycle + AR anchors + saved measurements + settings + level
// calibration + diagnostics — moved from MeasureViewModel.kt
// (TooManyFunctions split); behavior identical.
// ------------------------------------------------------------------

internal fun MeasureViewModel.startSensorsImpl() {
    orientationManager.start()
    tiltSensor.start()
}

internal fun MeasureViewModel.stopSensorsImpl() {
    orientationManager.stop()
    tiltSensor.stop()
}

/** Set the observer location so magnetic declination can be resolved. */
internal fun MeasureViewModel.updateLocation(lat: Double, lon: Double) {
    orientationManager.updateLocation(lat, lon)
}

/** Ruler scale, taken from the display's reported physical pixel density. */
internal fun MeasureViewModel.setPixelsPerMmImpl(v: Float) {
    if (v > 0f) rulerState.value = rulerState.value.copy(pixelsPerMm = v)
}

internal fun MeasureViewModel.onTrackingUpdate(quality: TrackingQuality, hasPlane: Boolean) {
    val now = System.currentTimeMillis()
    when (quality) {
        TrackingQuality.Initialising, TrackingQuality.Limited ->
            if (scanningSinceMs == null) scanningSinceMs = now
        TrackingQuality.Good -> scanningSinceMs = null
        TrackingQuality.Lost -> if (lostSinceMs == null) lostSinceMs = now
    }
    if (quality != TrackingQuality.Lost) lostSinceMs = null
    arState.value = if (quality == TrackingQuality.Lost) {
        // Anchors from before a loss sit in a world frame the engine can
        // no longer re-observe (see TrackingQuality.Lost); leaving them
        // on screen would keep quoting distances that are not anchored
        // to anything.
        arState.value.copy(
            quality = quality,
            hasPlane = hasPlane,
            anchors = emptyList(),
            distanceM = null,
            totalDistanceM = null,
            areaM2 = null,
            areaTrustworthy = true,
            perimeterM = null,
            polygonClosed = false,
        )
    } else {
        arState.value.copy(quality = quality, hasPlane = hasPlane)
    }
    if (quality == TrackingQuality.Lost) {
        arState.value = arState.value.copy(reticleHit = null)
    }
    refreshFlowImpl()
}

internal fun MeasureViewModel.setCameraPermission(granted: Boolean) {
    if (!granted) {
        unavailableReason = com.vayunmathur.measure.domain.ArUnavailableReason.CameraPermissionDenied
    } else if (unavailableReason ==
        com.vayunmathur.measure.domain.ArUnavailableReason.CameraPermissionDenied
    ) {
        unavailableReason = null
    }
    arState.value = arState.value.copy(cameraPermissionGranted = granted)
    refreshFlowImpl()
}

/** Recompute the typed flow state from availability/session/quality/reticle. */
internal fun MeasureViewModel.refreshFlowImpl(nowMs: Long = System.currentTimeMillis()) {
    val s = arState.value
    // Camera permission outranks device-capability reasons: it is the
    // one the user can fix on the spot, after which the rest re-check.
    // An XR perception session replaces the camera/VIO path wholesale:
    // no native engine, no camera permission and no phone availability
    // reason may gate it (the XR path never loads measure_cv).
    val unavailable = when {
        s.xrSessionActive -> null
        !engineAvailable ->
            com.vayunmathur.measure.domain.ArUnavailableReason.NativeEngineMissing
        !s.cameraPermissionGranted ->
            com.vayunmathur.measure.domain.ArUnavailableReason.CameraPermissionDenied
        else -> unavailableReason
    }
    val flow = com.vayunmathur.measure.domain.ArFlow.derive(
        unavailable = unavailable,
        hasSession = if (s.xrSessionActive) true else vioEngine != null && s.cameraPermissionGranted,
        quality = s.quality,
        reticleHit = s.reticleHit,
        scanningSinceMs = scanningSinceMs,
        lostSinceMs = lostSinceMs,
        nowMs = nowMs,
    )
    if (flow != s.flowState) {
        com.vayunmathur.library.log.Log.dev(
            "MeasureCv",
            "flow ${s.flowState} -> $flow quality=${s.quality} hasSession=${vioEngine != null}",
        )
        arState.value = s.copy(flowState = flow)
    }
}

internal fun MeasureViewModel.onReticleHit(
    hit: com.vayunmathur.measure.domain.HitCandidate?,
) {
    arState.value = arState.value.copy(reticleHit = hit)
    refreshFlowImpl()
}

internal fun MeasureViewModel.onEngineChanged(engine: VioEngine?) {
    vioEngine = engine
    if (engine == null) {
        arState.value = arState.value.copy(reticleHit = null)
    }
    refreshFlowImpl()
}

/** Called by the AR page with a world point resolved by the native engine. */
internal fun MeasureViewModel.addResolvedAnchor(x: Double, y: Double, z: Double, onPlane: Boolean) {
    val anchor = Anchor(nextAnchorId++, x, y, z, onPlane)
    val anchors = arState.value.anchors + anchor
    arState.value = arState.value.copy(anchors = anchors).recomputedImpl()
}

/** Switch the AR screen between the phone camera/VIO path and an XR perception session. */
internal fun MeasureViewModel.setXrSessionActive(active: Boolean) {
    arState.value = arState.value.copy(xrSessionActive = active)
    refreshFlowImpl()
}

internal fun MeasureViewModel.setUnavailableReason(
    reason: com.vayunmathur.measure.domain.ArUnavailableReason?,
) {
    unavailableReason = reason
    refreshFlowImpl()
}

/** Re-derive the flow state (drives scanning/lost timeouts). */
internal fun MeasureViewModel.tickFlow() = refreshFlowImpl()

/** Poll the hit provider for the centre reticle and publish the result. */
internal fun MeasureViewModel.refreshReticle() {
    onReticleHit(hitProvider.centreHit(0L))
}

internal fun MeasureViewModel.updateDiagnosticsImpl(update: DiagnosticsUiState.() -> DiagnosticsUiState) {
    diagnosticsState.value = diagnosticsState.value.update()
}

/**
 * Recompute derived measurements from the anchor list.
 *
 * Distance is between the last two anchors; area and perimeter only once the
 * polygon is explicitly closed, since an open chain has no meaningful area.
 */
internal fun ArMeasureUiState.recomputedImpl(): ArMeasureUiState {
    val trustworthy = areaIsTrustworthy(anchors)
    val area = if (polygonClosed && anchors.size >= 3 && trustworthy) {
        polygonArea(anchors)
    } else {
        null
    }
    val perimeter = if (polygonClosed && anchors.size >= 3) {
        polygonPerimeter(anchors, closed = true)
    } else {
        null
    }
    return copy(
        distanceM = lastSegmentLengthM(anchors),
        totalDistanceM = polylineLengthM(anchors),
        areaM2 = area,
        areaTrustworthy = trustworthy,
        perimeterM = perimeter,
    )
}
