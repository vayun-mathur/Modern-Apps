package com.vayunmathur.measure.ui

import android.Manifest
import android.app.Application
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityOptionsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.measure.Navigation
import com.vayunmathur.measure.data.model.UnitSystem
import com.vayunmathur.measure.platform.MeasureViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end feature-gap coverage for `:measure` against the live app:
 * - Every Settings toggle (`Imperial units`, `Fractional inches` enablement & toggle,
 *   `Use true north`, `Haptic feedback`, `Keep screen on`, `Tracking diagnostics`)
 *   persisted in `MeasurePrefs` and verified across full activity relaunch
 * - Ruler display reacting live to Metric -> Imperial decimal -> Imperial fractional
 * - Level calibration persistence across relaunch + Settings `DestructiveAction`
 *   confirmation dialog (Cancel preserves calibration, Clear removes it)
 * - Diagnostics screen enabled/disabled gating, all sections/rows, and Reset tracking
 * - AR Measure with `CAMERA` permission revoked showing unavailable + Open ruler exit
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    private val harness = MeasureE2eHarness()

    @Before
    fun setUp() {
        harness.resetPreferences()
        harness.grantAllRequestedPermissions()
    }

    @After
    fun tearDown() {
        harness.resetPreferences()
        harness.grantAllRequestedPermissions()
    }

    @Test
    fun settings_allTogglesPersistAcrossRelaunchAndReflectInRuler() {
        harness.launch()
        harness.openSettingsFromTopBar()

        // Verify clean default toggle states; Fractional inches is disabled while Metric.
        harness.assertSwitchState("Imperial units", expectedChecked = false, expectedEnabled = true)
        harness.assertSwitchState("Fractional inches", expectedChecked = true, expectedEnabled = false)
        harness.assertSwitchState("Use true north", expectedChecked = true, expectedEnabled = true)
        harness.assertSwitchState("Haptic feedback", expectedChecked = true, expectedEnabled = true)
        harness.assertSwitchState("Keep screen on", expectedChecked = true, expectedEnabled = true)
        harness.assertSwitchState("Tracking diagnostics", expectedChecked = false, expectedEnabled = true)
        harness.assertNoText("Open diagnostics")

        // Flip every toggle to its non-default state (enabling Imperial unlocks Fractional inches).
        harness.scrollToTop()
        assertTrue(harness.toggleSwitchAndVerify("Imperial units"))
        harness.assertSwitchState("Fractional inches", expectedChecked = true, expectedEnabled = true)
        assertFalse(harness.toggleSwitchAndVerify("Fractional inches"))
        assertFalse(harness.toggleSwitchAndVerify("Use true north"))
        assertFalse(harness.toggleSwitchAndVerify("Haptic feedback"))
        assertFalse(harness.toggleSwitchAndVerify("Keep screen on"))
        assertTrue(harness.toggleSwitchAndVerify("Tracking diagnostics"))
        harness.scrollToText("Open diagnostics")

        // Verify DataStore persistence via MeasurePrefs directly.
        val persisted = harness.readPreferences()
        assertEquals(UnitSystem.Imperial, persisted.system)
        assertFalse(persisted.fractional)
        assertFalse(persisted.trueNorth)
        assertFalse(persisted.haptics)
        assertFalse(persisted.keepOn)
        assertTrue(persisted.diagnostics)

        // Verify Ruler reflects Imperial decimal units (in / ft).
        harness.pressTopBarBack()
        harness.clickBottomTab("Ruler")
        assertNotNull(
            "expected decimal imperial ruler reading (in or ft)",
            harness.anyOfTexts(listOf(" in", " ft")),
        )

        // Full relaunch: every toggle must retain its persisted value.
        harness.relaunch()
        harness.openSettingsFromTopBar()
        harness.assertSwitchState("Imperial units", expectedChecked = true, expectedEnabled = true)
        harness.assertSwitchState("Fractional inches", expectedChecked = false, expectedEnabled = true)
        harness.assertSwitchState("Use true north", expectedChecked = false, expectedEnabled = true)
        harness.assertSwitchState("Haptic feedback", expectedChecked = false, expectedEnabled = true)
        harness.assertSwitchState("Keep screen on", expectedChecked = false, expectedEnabled = true)
        harness.assertSwitchState("Tracking diagnostics", expectedChecked = true, expectedEnabled = true)
        harness.scrollToText("Open diagnostics")

        // Re-enable Fractional inches and verify Ruler switches to tape-measure quote format.
        harness.scrollToTop()
        assertTrue(harness.toggleSwitchAndVerify("Fractional inches"))
        harness.pressTopBarBack()
        harness.clickBottomTab("Ruler")
        harness.assertTextContains("\"")
        harness.assertInForeground()
    }

    @Test
    fun levelCalibration_persistsAcrossRelaunchAndClearsFromSettingsDialog() {
        harness.launch()

        // Uncalibrated by default in Settings.
        harness.openSettingsFromTopBar()
        harness.scrollToText("Not calibrated")
        harness.pressTopBarBack()

        // Calibrate from Level tool and verify persistence in MeasurePrefs + across relaunch.
        harness.clickBottomTab("Level")
        harness.clickText("Set zero here")
        harness.assertText("Clear calibration")
        harness.assertText("Zeroed to reference surface")

        val calibratedPrefs = harness.readPreferences()
        assertNotNull("levelPitch should be persisted", calibratedPrefs.levelPitch)
        assertNotNull("levelRoll should be persisted", calibratedPrefs.levelRoll)

        harness.relaunch()
        harness.clickBottomTab("Level")
        harness.assertText("Clear calibration")
        harness.assertText("Zeroed to reference surface")

        // Settings Calibration section shows DestructiveAction -> ConfirmDialog Cancel keeps it.
        harness.openSettingsFromTopBar()
        harness.scrollToText("Clear calibration").click()
        harness.device.waitForIdle(MeasureE2eHarness.IDLE_TIMEOUT_MS)
        harness.assertText("Cancel")
        harness.assertText("Clear")
        harness.clickText("Cancel")
        harness.assertText("Zeroed to reference surface")

        // Confirm Clear removes calibration in UI, DataStore, and Level screen.
        harness.scrollToText("Clear calibration").click()
        harness.device.waitForIdle(MeasureE2eHarness.IDLE_TIMEOUT_MS)
        harness.clickText("Clear")
        harness.scrollToText("Not calibrated")

        val clearedPrefs = harness.readPreferences()
        assertNull("levelPitch should be cleared", clearedPrefs.levelPitch)
        assertNull("levelRoll should be cleared", clearedPrefs.levelRoll)

        harness.pressTopBarBack()
        harness.assertText("Set zero here")
        harness.assertNoText("Zeroed to reference surface")
        harness.assertInForeground()
    }

    @Test
    fun diagnostics_enabledFromSettings_showsAllSectionsAndResetTracking() {
        harness.launch()
        harness.openSettingsFromTopBar()

        assertTrue(harness.toggleSwitchAndVerify("Tracking diagnostics"))
        harness.scrollToText("Open diagnostics").click()
        harness.device.waitForIdle(MeasureE2eHarness.IDLE_TIMEOUT_MS)

        harness.assertText("Diagnostics")
        harness.scrollToText("Engine")
        harness.assertText("Native engine")
        assertNotNull(
            "expected native engine status ('loaded' or 'unavailable')",
            harness.anyOfTexts(listOf("loaded", "unavailable")),
        )
        harness.assertText("Landmarks")
        harness.assertText("Scale confidence")

        harness.scrollToText("Tracking")
        harness.assertText("Features detected")
        harness.assertText("Features tracked")
        harness.assertText("Frame rate")

        harness.scrollToText("Sensors")
        harness.assertText("IMU rate")
        harness.assertText("Camera/IMU clock skew")

        harness.scrollToText("Intrinsics")
        harness.assertText("Focal length")
        harness.assertText("Principal point")

        harness.scrollToText("Reset tracking").click()
        harness.device.waitForIdle(MeasureE2eHarness.IDLE_TIMEOUT_MS)
        harness.assertText("Diagnostics")

        // Turning off Tracking diagnostics hides Open diagnostics again.
        harness.pressTopBarBack()
        harness.assertText("Settings")
        assertFalse(harness.toggleSwitchAndVerify("Tracking diagnostics"))
        harness.assertNoText("Open diagnostics")
        harness.assertInForeground()
    }

    @Test
    fun arTab_cameraPermissionRevoked_showsUnavailableAndOpenRulerFallback() {
        // Never call `pm revoke CAMERA` on our own package inside `am instrument` (Android's
        // killUid immediately kills the shared instrumentation process). Exercise the real
        // Navigation + ArMeasurePage permission-denied path via a denied-CAMERA ContextWrapper
        // and an ActivityResultRegistry that denies CAMERA requests inside ComponentActivity.
        val viewModel = MeasureViewModel(harness.targetContext.applicationContext as Application)
        val deniedRegistryOwner =
            object : ActivityResultRegistryOwner {
                override val activityResultRegistry: ActivityResultRegistry =
                    object : ActivityResultRegistry() {
                        override fun <I, O> onLaunch(
                            requestCode: Int,
                            contract: ActivityResultContract<I, O>,
                            input: I,
                            options: ActivityOptionsCompat?,
                        ) {
                            dispatchResult(requestCode, false)
                        }
                    }
            }

        harness
            .composeInActivity {
                val base = LocalContext.current
                val deniedContext =
                    remember(base) {
                        object : ContextWrapper(base) {
                            override fun checkPermission(
                                permission: String,
                                pid: Int,
                                uid: Int,
                            ): Int =
                                if (permission == Manifest.permission.CAMERA) {
                                    PackageManager.PERMISSION_DENIED
                                } else {
                                    super.checkPermission(permission, pid, uid)
                                }

                            override fun checkSelfPermission(permission: String): Int =
                                if (permission == Manifest.permission.CAMERA) {
                                    PackageManager.PERMISSION_DENIED
                                } else {
                                    super.checkSelfPermission(permission)
                                }

                            override fun startActivity(intent: Intent) {
                                if (intent.action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS) return
                                super.startActivity(intent)
                            }

                            override fun startActivity(
                                intent: Intent,
                                options: Bundle?,
                            ) {
                                if (intent.action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS) return
                                super.startActivity(intent, options)
                            }
                        }
                    }
                CompositionLocalProvider(
                    LocalContext provides deniedContext,
                    LocalActivityResultRegistryOwner provides deniedRegistryOwner,
                ) {
                    Navigation(viewModel)
                }
            }.use {
                harness.clickBottomTab("Measure")

                harness.assertText("AR measure unavailable")
                assertNotNull(
                    "expected camera-permission or native-engine unavailable reason",
                    harness.anyOfTexts(
                        listOf(
                            "Camera access required for AR.",
                            "AR tracking isn't available on this device.",
                        ),
                    ),
                )
                harness.clickText("Open ruler")
                harness.assertText("Drag the line; read against either edge")
                harness.assertInForeground()
            }
    }
}
