package com.vayunmathur.camera.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.camera.platform.CameraMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith

/**
 * Panorama/Photosphere zoom lock, UI side: zoom is not a config-row
 * setting anywhere, and the settings column renders no zoom bar in the
 * locked modes (a zoom change would change the native field of view,
 * which is the change the lock forbids for stitch input).
 */
@RunWith(AndroidJUnit4::class)
class PanoramaZoomLockComposeTest {

    @get:Rule val rule = createComposeRule()

    private fun column(mode: CameraMode, setting: CameraSetting? = null) {
        rule.setContent {
            CameraSettingsColumn(
                activeSetting = setting, zoomRatio = 3f,
                availableZoomLevels = listOf("1x" to 1f, "2x" to 2f, "5x" to 5f),
                onZoomSelected = {}, exposureComp = 0f, onExposureComp = {},
                shadows = 0f, onShadows = {}, warmth = 0f, onWarmth = {},
                exposureTimeIndex = 0, onExposureTimeIndex = {},
                blurStrength = 0.5f, onBlurStrength = {},
                manualIsoIndex = 0, isoStops = listOf(100, 200), onManualIsoIndex = {},
                cameraMode = mode, onSelectSetting = {},
            )
        }
        rule.waitForIdle()
    }

    @Test
    fun zoomIsNotAConfigRowSettingInAnyMode() {
        // The magnifier is gone from the config row: zoom lives only in
        // the default ZoomBar pane, so no mode offers a ZOOM setting.
        assertTrue(CameraSetting.entries.none { it.name == "ZOOM" })
        for (mode in listOf(CameraMode.PANORAMA, CameraMode.PHOTOSPHERE)) {
            assertEquals(emptyList(), settingsForMode(mode), "settings offered in $mode")
        }
        // A stale photo-only pane left open resolves to no pane (the
        // default ZoomBar, hidden in the locked modes) there.
        assertNull(effectiveSettingForMode(CameraSetting.SHADOWS, CameraMode.PANORAMA))
        assertEquals(
            CameraSetting.BRIGHTNESS,
            effectiveSettingForMode(CameraSetting.BRIGHTNESS, CameraMode.PHOTO),
        )
    }

    @Test
    fun panoramaShowsNoZoomBar() {
        column(CameraMode.PANORAMA)
        assertTrue(rule.onAllNodesWithText("2x").fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodesWithText("5x").fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodesWithText("1x").fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodesWithText(".5").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun photosphereShowsNoZoomBar() {
        column(CameraMode.PHOTOSPHERE, null)
        assertTrue(rule.onAllNodesWithText("2x").fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodesWithText("1x").fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodesWithText(".5").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun lockedModeSettingsRowIsEmpty() {
        rule.setContent {
            SettingsButtonRow(
                activeSetting = null, cameraMode = CameraMode.PANORAMA, onSelect = {},
            )
        }
        rule.waitForIdle()
        assertTrue(rule.onAllNodes(hasClickAction()).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun photoStillShowsZoomBar() {
        column(CameraMode.PHOTO)
        rule.onNodeWithText("2x").assertIsDisplayed()
    }
}
