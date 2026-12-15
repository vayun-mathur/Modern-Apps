package com.vayunmathur.measure

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.measure.data.model.Anchor
import com.vayunmathur.measure.data.model.MeasurementKind
import com.vayunmathur.measure.data.model.SavedMeasurement
import com.vayunmathur.measure.data.model.TrackingQuality
import com.vayunmathur.measure.domain.ArFlowState
import com.vayunmathur.measure.domain.ArUnavailableReason
import com.vayunmathur.measure.domain.HeldOrientation
import com.vayunmathur.measure.domain.HitCandidate
import com.vayunmathur.measure.domain.HitKind
import com.vayunmathur.measure.domain.Vec3
import com.vayunmathur.measure.platform.ArMeasureActions
import com.vayunmathur.measure.platform.ArMeasureUiState
import com.vayunmathur.measure.platform.CompassActions
import com.vayunmathur.measure.platform.CompassUiState
import com.vayunmathur.measure.platform.DiagnosticsActions
import com.vayunmathur.measure.platform.DiagnosticsUiState
import com.vayunmathur.measure.platform.LevelActions
import com.vayunmathur.measure.platform.LevelUiState
import com.vayunmathur.measure.platform.SavedActions
import com.vayunmathur.measure.platform.SavedUiState
import com.vayunmathur.measure.platform.SettingsActions
import com.vayunmathur.measure.platform.SettingsUiState
import com.vayunmathur.measure.ui.ArMeasureContent
import com.vayunmathur.measure.ui.CompassContent
import com.vayunmathur.measure.ui.DiagnosticsContent
import com.vayunmathur.measure.ui.LevelContent
import com.vayunmathur.measure.ui.SavedMeasurementsContent
import com.vayunmathur.measure.ui.SettingsContent

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

private val SAMPLE_HIT = HitCandidate(
    kind = HitKind.Plane,
    position = Vec3(0.0, 0.0, -1.6),
    distanceM = 1.6,
    normalDotUp = 1.0,
)

private val SAMPLE_POLYGON_ANCHORS = listOf(
    Anchor(1, 0.0, 0.0, 0.0, onPlane = true),
    Anchor(2, 2.2, 0.0, 0.0, onPlane = true),
    Anchor(3, 2.2, 1.9, 0.0, onPlane = true),
)

class TranslatePreviews {
    @PreviewTest
    @Preview(name = "90-compass-magnetic-tilt", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90CompassMagneticTilt() {
        DynamicTheme(darkTheme = true) {
            CompassContent(
                state = CompassUiState(
                    azimuthTrueDeg = 128.0,
                    azimuthMagDeg = 141.0,
                    useTrueNorth = false,
                    hasLocation = false,
                    heldBearingDeg = 90.0,
                    tiltWarning = true,
                ),
                actions = CompassActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-level-portrait", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91LevelPortrait() {
        DynamicTheme(darkTheme = true) {
            LevelContent(
                state = LevelUiState(
                    edgeAngleDeg = 1.4,
                    isFlat = false,
                    orientation = HeldOrientation.Portrait,
                    isCalibrated = true,
                ),
                actions = LevelActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-level-portrait-upside-down", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92LevelPortraitUpsideDown() {
        DynamicTheme(darkTheme = true) {
            LevelContent(
                state = LevelUiState(
                    edgeAngleDeg = -2.1,
                    isFlat = false,
                    orientation = HeldOrientation.PortraitUpsideDown,
                ),
                actions = LevelActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-level-landscape-left", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93LevelLandscapeLeft() {
        DynamicTheme(darkTheme = true) {
            LevelContent(
                state = LevelUiState(
                    edgeAngleDeg = 0.8,
                    isFlat = false,
                    orientation = HeldOrientation.LandscapeLeft,
                ),
                actions = LevelActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-level-landscape-right", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94LevelLandscapeRight() {
        DynamicTheme(darkTheme = true) {
            LevelContent(
                state = LevelUiState(
                    edgeAngleDeg = -0.6,
                    isFlat = false,
                    orientation = HeldOrientation.LandscapeRight,
                ),
                actions = LevelActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-level-orientation-flat", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95LevelOrientationFlat() {
        DynamicTheme(darkTheme = true) {
            LevelContent(
                state = LevelUiState(
                    edgeAngleDeg = 0.2,
                    isFlat = false,
                    orientation = HeldOrientation.Flat,
                ),
                actions = LevelActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-ar-ready-area-perimeter", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96ArReadyAreaPerimeter() {
        DynamicTheme(darkTheme = true) {
            ArMeasureContent(
                state = ArMeasureUiState(
                    quality = TrackingQuality.Good,
                    hasPlane = true,
                    cameraPermissionGranted = true,
                    flowState = ArFlowState.Ready(SAMPLE_HIT),
                    anchors = SAMPLE_POLYGON_ANCHORS,
                    distanceM = 1.90,
                    totalDistanceM = 4.10,
                    areaM2 = 4.18,
                    areaTrustworthy = true,
                    perimeterM = 8.20,
                    polygonClosed = true,
                ),
                actions = ArMeasureActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-ar-searching-area-unreliable", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97ArSearchingAreaUnreliable() {
        DynamicTheme(darkTheme = true) {
            ArMeasureContent(
                state = ArMeasureUiState(
                    quality = TrackingQuality.Good,
                    hasPlane = false,
                    cameraPermissionGranted = true,
                    flowState = ArFlowState.Searching,
                    anchors = SAMPLE_POLYGON_ANCHORS,
                    distanceM = 1.90,
                    areaTrustworthy = false,
                    perimeterM = 6.20,
                    polygonClosed = true,
                ),
                actions = ArMeasureActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-ar-scanning", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98ArScanning() {
        DynamicTheme(darkTheme = true) {
            ArMeasureContent(
                state = ArMeasureUiState(
                    quality = TrackingQuality.Initialising,
                    cameraPermissionGranted = true,
                    flowState = ArFlowState.Scanning(timedOut = false),
                ),
                actions = ArMeasureActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-ar-scanning-limited", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99ArScanningLimited() {
        DynamicTheme(darkTheme = true) {
            ArMeasureContent(
                state = ArMeasureUiState(
                    quality = TrackingQuality.Limited,
                    cameraPermissionGranted = true,
                    flowState = ArFlowState.Scanning(timedOut = false),
                ),
                actions = ArMeasureActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "100-ar-scanning-timeout", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview100ArScanningTimeout() {
        DynamicTheme(darkTheme = true) {
            ArMeasureContent(
                state = ArMeasureUiState(
                    quality = TrackingQuality.Initialising,
                    cameraPermissionGranted = true,
                    flowState = ArFlowState.Scanning(timedOut = true),
                ),
                actions = ArMeasureActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "101-ar-lost-timeout", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview101ArLostTimeout() {
        DynamicTheme(darkTheme = true) {
            ArMeasureContent(
                state = ArMeasureUiState(
                    quality = TrackingQuality.Lost,
                    cameraPermissionGranted = true,
                    flowState = ArFlowState.TrackingLost(timedOut = true),
                ),
                actions = ArMeasureActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "102-ar-lost-camera-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview102ArLostCameraError() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                ArMeasureContent(
                    state = ArMeasureUiState(
                        quality = TrackingQuality.Lost,
                        cameraPermissionGranted = true,
                        flowState = ArFlowState.TrackingLost(timedOut = false),
                    ),
                    actions = ArMeasureActions.Noop,
                )
                Snackbar(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(16.dp),
                ) {
                    Text(stringResource(R.string.ar_camera_error))
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "103-ar-initialising", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview103ArInitialising() {
        DynamicTheme(darkTheme = true) {
            ArMeasureContent(
                state = ArMeasureUiState(
                    quality = TrackingQuality.Initialising,
                    cameraPermissionGranted = true,
                    flowState = ArFlowState.NoSession,
                ),
                actions = ArMeasureActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "104-ar-ready-no-surface", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview104ArReadyNoSurface() {
        DynamicTheme(darkTheme = true) {
            ArMeasureContent(
                state = ArMeasureUiState(
                    quality = TrackingQuality.Good,
                    hasPlane = false,
                    cameraPermissionGranted = true,
                    flowState = ArFlowState.NoSession,
                ),
                actions = ArMeasureActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "105-ar-unavailable-native", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview105ArUnavailableNative() {
        DynamicTheme(darkTheme = true) {
            ArMeasureContent(
                state = ArMeasureUiState(
                    flowState = ArFlowState.Unavailable(ArUnavailableReason.NativeEngineMissing),
                ),
                actions = ArMeasureActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "106-ar-unavailable-camera", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview106ArUnavailableCamera() {
        DynamicTheme(darkTheme = true) {
            ArMeasureContent(
                state = ArMeasureUiState(
                    flowState = ArFlowState.Unavailable(ArUnavailableReason.CameraPermissionDenied),
                ),
                actions = ArMeasureActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "107-ar-unavailable-timestamps", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview107ArUnavailableTimestamps() {
        DynamicTheme(darkTheme = true) {
            ArMeasureContent(
                state = ArMeasureUiState(
                    flowState = ArFlowState.Unavailable(ArUnavailableReason.CameraTimestampMismatch),
                ),
                actions = ArMeasureActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "108-ar-unavailable-sensors", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview108ArUnavailableSensors() {
        DynamicTheme(darkTheme = true) {
            ArMeasureContent(
                state = ArMeasureUiState(
                    flowState = ArFlowState.Unavailable(ArUnavailableReason.MotionSensorsMissing),
                ),
                actions = ArMeasureActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "109-saved-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview109SavedEmpty() {
        DynamicTheme(darkTheme = true) {
            SavedMeasurementsContent(
                state = SavedUiState(measurements = emptyList()),
                actions = SavedActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "110-saved-default-label", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview110SavedDefaultLabel() {
        DynamicTheme(darkTheme = true) {
            SavedMeasurementsContent(
                state = SavedUiState(
                    measurements = listOf(
                        SavedMeasurement(
                            id = 1,
                            label = stringResource(R.string.saved_default_label),
                            kind = MeasurementKind.Distance,
                            value = 1.85,
                            recordedAtEpochMs = 0L,
                        ),
                    ),
                ),
                actions = SavedActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "111-settings-uncalibrated-diagnostics", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview111SettingsUncalibratedDiagnostics() {
        DynamicTheme(darkTheme = true) {
            SettingsContent(
                state = SettingsUiState(
                    levelCalibrated = false,
                    showDiagnostics = true,
                ),
                actions = SettingsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "112-diagnostics-unavailable", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview112DiagnosticsUnavailable() {
        DynamicTheme(darkTheme = true) {
            DiagnosticsContent(
                state = DiagnosticsUiState(nativeEngineAvailable = false),
                actions = DiagnosticsActions.Noop,
            )
        }
    }
}
