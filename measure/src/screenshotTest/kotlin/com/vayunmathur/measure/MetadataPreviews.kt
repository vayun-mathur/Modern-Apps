package com.vayunmathur.measure

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.measure.data.model.Anchor
import com.vayunmathur.measure.data.model.MeasurementKind
import com.vayunmathur.measure.data.model.SavedMeasurement
import com.vayunmathur.measure.data.model.TrackingQuality
import com.vayunmathur.measure.platform.ArMeasureActions
import com.vayunmathur.measure.platform.ArMeasureUiState
import com.vayunmathur.measure.platform.CompassActions
import com.vayunmathur.measure.platform.CompassUiState
import com.vayunmathur.measure.platform.LevelActions
import com.vayunmathur.measure.platform.LevelUiState
import com.vayunmathur.measure.platform.RulerUiState
import com.vayunmathur.measure.platform.SavedActions
import com.vayunmathur.measure.platform.SavedUiState
import com.vayunmathur.measure.platform.SettingsActions
import com.vayunmathur.measure.platform.SettingsUiState
import com.vayunmathur.measure.platform.DiagnosticsActions
import com.vayunmathur.measure.platform.DiagnosticsUiState
import com.vayunmathur.measure.ui.ArMeasureContent
import com.vayunmathur.measure.ui.CompassContent
import com.vayunmathur.measure.ui.LevelContent
import com.vayunmathur.measure.ui.RulerContent
import com.vayunmathur.measure.ui.SavedMeasurementsContent
import com.vayunmathur.measure.ui.SettingsContent
import com.vayunmathur.measure.ui.DiagnosticsContent

/**
 * Store listing screenshots, rendered from Compose previews rather than an instrumented
 * test. Numbered so the collected image order matches the listing order.
 */

/** Desktop-wide (1280dp >= 840dp), so the letterboxed expanded layout renders. */
private const val EXPANDED = "spec:width=1280dp,height=800dp,dpi=240"

class PhonePreviews {
    @PreviewTest
    @Preview(name = "1-compass", showBackground = true, widthDp = 412, heightDp = 915, group = "phone")
    @Composable
    fun Preview1Compass() {
        DynamicTheme {
            CompassContent(
                state = CompassUiState(
                    azimuthTrueDeg = 41.0,
                    azimuthMagDeg = 54.0,
                    declinationDeg = -13.0,
                    hasLocation = true,
                ),
                actions = CompassActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "2-level", showBackground = true, widthDp = 412, heightDp = 915, group = "phone")
    @Composable
    fun Preview2Level() {
        DynamicTheme {
            LevelContent(
                state = LevelUiState(pitchDeg = 0.2, rollDeg = -0.1, isFlat = true),
                actions = LevelActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "3-ruler", showBackground = true, widthDp = 412, heightDp = 915, group = "phone")
    @Composable
    fun Preview3Ruler() {
        DynamicTheme {
            RulerContent(state = RulerUiState(pixelsPerMm = 9.5f))
        }
    }

    @PreviewTest
    @Preview(name = "4-ar-measure", showBackground = true, widthDp = 412, heightDp = 915, group = "phone")
    @Composable
    fun Preview4ArMeasure() {
        DynamicTheme {
            ArMeasureContent(
                state = ArMeasureUiState(
                    quality = TrackingQuality.Good,
                    hasPlane = true,
                    cameraPermissionGranted = true,
                    anchors = listOf(
                        Anchor(1, 0.25, 0.62, 0.0, onPlane = true),
                        Anchor(2, 0.72, 0.55, 0.0, onPlane = true),
                    ),
                    distanceM = 2.436,
                ),
                actions = ArMeasureActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "5-saved", showBackground = true, widthDp = 412, heightDp = 915, group = "phone")
    @Composable
    fun Preview5Saved() {
        DynamicTheme {
            SavedMeasurementsContent(
                state = SavedUiState(
                    measurements = listOf(
                        SavedMeasurement(1, "Kitchen wall", MeasurementKind.Distance, 3.42, 0L),
                        SavedMeasurement(2, "Rug", MeasurementKind.Area, 4.18, 0L),
                        SavedMeasurement(3, "Desk depth", MeasurementKind.Distance, 0.735, 0L),
                    ),
                ),
                actions = SavedActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "6-settings", showBackground = true, widthDp = 412, heightDp = 915, group = "phone")
    @Composable
    fun Preview6Settings() {
        DynamicTheme {
            SettingsContent(
                state = SettingsUiState(levelCalibrated = true),
                actions = SettingsActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "8-diagnostics", showBackground = true, widthDp = 412, heightDp = 915, group = "phone")
    @Composable
    fun Preview8Diagnostics() {
        DynamicTheme {
            DiagnosticsContent(
                state = DiagnosticsUiState(
                    featureCount = 184,
                    trackedCount = 152,
                    imuRateHz = 208.0,
                    frameRateHz = 29.8,
                    timestampSkewMs = 1.2,
                    nativeEngineAvailable = true,
                    focalPx = 1480.0,
                    principalPointPx = 540.0 to 1170.0,
                    landmarkCount = 12,
                    scaleConfidence = 0.87,
                ),
                actions = DiagnosticsActions.Noop,
            )
        }
    }
}

class ExpandedPreviews {
    @PreviewTest
    @Preview(name = "7-saved-expanded", device = EXPANDED, group = "large-tablet", showSystemUi = true)
    @Composable
    fun Preview7SavedExpanded() {
        DynamicTheme {
            SavedMeasurementsContent(
                state = SavedUiState(
                    measurements = listOf(
                        SavedMeasurement(1, "Kitchen wall", MeasurementKind.Distance, 3.42, 0L),
                        SavedMeasurement(2, "Rug", MeasurementKind.Area, 4.18, 0L),
                    ),
                ),
                actions = SavedActions.Noop,
            )
        }
    }
}
