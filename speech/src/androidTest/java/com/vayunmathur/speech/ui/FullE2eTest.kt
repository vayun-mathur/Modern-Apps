package com.vayunmathur.speech.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Cold-launch and permission-gate E2E tests for `:speech`.
 *
 * Speech gates first launch on `RECORD_AUDIO` through [com.vayunmathur.library.ui.AppPermissionsGate]
 * and ships both Whisper and Supertonic models in-APK (no download gate). When `RECORD_AUDIO` is
 * ungranted at test entry (fresh install without `-g`), the gate test verifies the blocking wall
 * and live transition upon `pm grant`; it never issues `pm revoke` against the instrumented
 * package because Android kills the target UID on runtime permission revocation.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {

    @Test
    fun launch_grantsPermissions_showsSetup() {
        val device = SpeechE2eHarness.device()
        SpeechE2eHarness.launchFresh(device, grantPermissions = true)

        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(
                Until.findObject(By.text(SpeechE2eHarness.PERMISSION_GATE_TITLE)),
                SpeechE2eHarness.GATE_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "speech setup never appeared; the app may have crashed on launch",
            SpeechE2eHarness.findOrScrollText(device, SpeechE2eHarness.OPEN_VOICE_INPUT_SETTINGS),
        )
        SpeechE2eHarness.assertNoText(
            device,
            SpeechE2eHarness.BROKEN_INSTALL_TITLE,
            message = "bundled models are present; broken-install warning must not appear",
        )
        assertEquals(SpeechE2eHarness.pkg(), device.currentPackageName)
    }

    @Test
    fun micPermissionGate_blocksWhenDenied_andClearsWhenGranted() {
        val device = SpeechE2eHarness.device()

        if (!SpeechE2eHarness.hasRecordAudioPermission()) {
            // Fresh install without `-g`: assert the blocking AppPermissionsGate wall first.
            SpeechE2eHarness.launchFresh(device, grantPermissions = false)
            SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.PERMISSION_GATE_TITLE)
            SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.PERMISSION_MICROPHONE_NAME)
            SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.PERMISSION_MICROPHONE_PURPOSE)
            SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.PERMISSION_GRANT_BUTTON)
            SpeechE2eHarness.assertNoText(
                device,
                SpeechE2eHarness.OPEN_VOICE_INPUT_SETTINGS,
                message = "setup screen must stay gated while RECORD_AUDIO is denied",
            )

            // Grant runtime permission headlessly and resume; gate must clear automatically.
            SpeechE2eHarness.grantAllRequestedPermissions()
            SpeechE2eHarness.backgroundAndResume(device)
        } else {
            SpeechE2eHarness.launchFresh(device, grantPermissions = true)
        }

        // Granted state: gate is gone, Step 1 is marked done with no Grant button, mic test enabled.
        SpeechE2eHarness.assertNoText(
            device,
            SpeechE2eHarness.PERMISSION_GATE_TITLE,
            timeoutMs = SpeechE2eHarness.GATE_TIMEOUT_MS,
            message = "permission gate must clear once RECORD_AUDIO is granted",
        )
        SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.STEP_MIC_DONE)
        SpeechE2eHarness.assertNoText(
            device,
            SpeechE2eHarness.GRANT_MICROPHONE_BUTTON,
            message = "Step 1 Grant microphone button must hide once microphone is granted",
        )
        val testMicButton = SpeechE2eHarness.assertTextVisible(device, SpeechE2eHarness.TEST_MICROPHONE_BUTTON)
        assertTrue("Test microphone button must be enabled when mic is granted", testMicButton.isEnabled)
        assertEquals(SpeechE2eHarness.pkg(), device.currentPackageName)
    }
}
