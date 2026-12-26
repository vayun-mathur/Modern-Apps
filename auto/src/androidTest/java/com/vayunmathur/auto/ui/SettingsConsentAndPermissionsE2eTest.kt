package com.vayunmathur.auto.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.content.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.auto.data.AutoPrefs
import com.vayunmathur.auto.platform.MessagingPrefs
import com.vayunmathur.auto.platform.MusicCapturePrefs
import com.vayunmathur.library.ui.SpecialAccess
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
 * E2E coverage for `AutoScreen` consent settings, permission cards, preference
 * persistence across relaunch, fail-closed corruption recovery, and system
 * consent-dialog cancellation (`MusicCaptureCard`, `MessagingConsentCard`,
 * `MicPermissionCard`).
 */
@RunWith(AndroidJUnit4::class)
class SettingsConsentAndPermissionsE2eTest {
    @Before
    fun setUp() {
        AutoE2eHarness.resetAppState()
    }

    @After
    fun tearDown() {
        AutoE2eHarness.resetAppState()
    }

    @Test
    fun musicCapture_toggleOnOff_persistsAcrossRelaunch() {
        val ctx = AutoE2eHarness.targetContext()
        val device = AutoE2eHarness.launchHome()

        // Fail-closed baseline: Plays on phone, Screen-cast permission Not allowed.
        AutoE2eHarness.scrollToTextContains(device, "Music in the car")
        AutoE2eHarness.assertRowContains(device, "Send music to the car", "Plays on phone", maxSwipes = 6)
        AutoE2eHarness.assertRowContains(device, "Screen-cast permission", "Not allowed", maxSwipes = 6)
        assertFalse(MusicCapturePrefs.isMusicCaptureConsented(ctx))

        // Toggle ON -> Plays on car speakers.
        AutoE2eHarness.clickTextContains(device, "Send music to the car")
        AutoE2eHarness.assertRowContains(device, "Send music to the car", "Plays on car speakers", maxSwipes = 4)
        assertTrue("music capture consent pref did not persist ON", MusicCapturePrefs.isMusicCaptureConsented(ctx))

        // Cold activity relaunch must preserve ON state.
        AutoE2eHarness.relaunchHome()
        AutoE2eHarness.scrollToTextContains(device, "Music in the car")
        AutoE2eHarness.assertRowContains(device, "Send music to the car", "Plays on car speakers", maxSwipes = 6)

        // Toggle OFF -> Plays on phone.
        AutoE2eHarness.clickTextContains(device, "Send music to the car")
        AutoE2eHarness.assertRowContains(device, "Send music to the car", "Plays on phone", maxSwipes = 4)
        assertFalse("music capture consent pref did not persist OFF", MusicCapturePrefs.isMusicCaptureConsented(ctx))
        assertEquals(AutoE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun musicCapture_screenCastDialogCancelAndStoredGrantState() {
        val device = AutoE2eHarness.launchHome()
        val pkg = AutoE2eHarness.packageName()

        // Tap Allow on Screen-cast permission -> cancel the system MediaProjection consent dialog.
        AutoE2eHarness.scrollToTextContains(device, "Screen-cast permission")
        AutoE2eHarness.assertRowContains(device, "Screen-cast permission", "Not allowed", maxSwipes = 4)
        AutoE2eHarness.clickText(device, "Allow")
        SystemClock.sleep(800)

        // If the system MediaProjection consent dialog appeared, explicitly cancel it.
        val cancelBtn = device.wait(Until.findObject(By.text("Cancel")), 3_000L)
        if (cancelBtn != null) {
            AutoE2eHarness.tapObject(device, cancelBtn)
        } else if (device.currentPackageName != pkg) {
            device.pressBack()
            SystemClock.sleep(500)
        }
        AutoE2eHarness.waitTextContains(device, "Screen-cast permission")
        assertEquals(pkg, device.currentPackageName)
        AutoE2eHarness.assertRowContains(device, "Screen-cast permission", "Not allowed", maxSwipes = 4)
        assertFalse("cancelling screen-cast dialog must not store a grant", MusicCaptureGrant.hasGrant())

        // Storing a grant (with consent OFF so no mediaProjection FGS launches) surfaces Allowed and hides Allow.
        MusicCaptureGrant.storeResult(Activity.RESULT_OK, Intent())
        AutoE2eHarness.relaunchHome()
        AutoE2eHarness.scrollToTextContains(device, "Screen-cast permission")
        AutoE2eHarness.assertRowContains(device, "Screen-cast permission", "Allowed", maxSwipes = 6)
        assertNull(
            "Allow button must hide once both screen-cast and mic permissions are granted",
            device.findObject(By.text("Allow")),
        )
        assertEquals(pkg, device.currentPackageName)
    }

    @Test
    fun messagingConsent_toggleOnOffPersistsAcrossRelaunch_andOpenSettingsReturnsCleanly() {
        val ctx = AutoE2eHarness.targetContext()
        val device = AutoE2eHarness.launchHome()
        val pkg = AutoE2eHarness.packageName()

        AutoE2eHarness.scrollToTextContains(device, "Messages in the car")
        AutoE2eHarness.assertRowContains(device, "Mirror messages", "Stays on phone", maxSwipes = 6)
        val expectedListener = if (SpecialAccess.hasNotificationListener(ctx)) "Allowed" else "Not allowed"
        AutoE2eHarness.assertRowContains(device, "Notification access", expectedListener, maxSwipes = 6)
        AutoE2eHarness.waitText(device, "Open settings")
        assertFalse(MessagingPrefs.isMirroringConsented(ctx))

        // Toggle ON -> Shown and read aloud in car.
        AutoE2eHarness.clickTextContains(device, "Mirror messages")
        AutoE2eHarness.assertRowContains(device, "Mirror messages", "Shown and read aloud in car", maxSwipes = 4)
        assertTrue("messaging consent pref did not persist ON", MessagingPrefs.isMirroringConsented(ctx))

        // Cold activity relaunch preserves ON state.
        AutoE2eHarness.relaunchHome()
        AutoE2eHarness.scrollToTextContains(device, "Messages in the car")
        AutoE2eHarness.assertRowContains(device, "Mirror messages", "Shown and read aloud in car", maxSwipes = 6)

        // Toggle OFF -> Stays on phone.
        AutoE2eHarness.clickTextContains(device, "Mirror messages")
        AutoE2eHarness.assertRowContains(device, "Mirror messages", "Stays on phone", maxSwipes = 4)
        assertFalse("messaging consent pref did not persist OFF", MessagingPrefs.isMirroringConsented(ctx))

        // Tap Open settings -> verify system notification-listener page opens or snackbar reports safely,
        // then return cleanly to Auto.
        AutoE2eHarness.clickText(device, "Open settings")
        SystemClock.sleep(800)
        if (device.currentPackageName != pkg) {
            device.pressBack()
            SystemClock.sleep(600)
        }
        if (device.currentPackageName != pkg) {
            assertNotNull(AutoE2eHarness.relaunchHome())
        } else {
            assertNotNull(AutoE2eHarness.waitTextContains(device, "Messages in the car"))
        }
        assertEquals(pkg, device.currentPackageName)
    }

    @Test
    fun micPermission_grantedState_showsAllowedAndHidesAllowAction() {
        val device = AutoE2eHarness.launchHome()

        // grantAllPermissions() grants RECORD_AUDIO, so MicPermissionCard must show granted copy
        // with no Allow button next to Microphone access.
        AutoE2eHarness.scrollToTextContains(device, "Car microphone")
        AutoE2eHarness.assertRowContains(device, "Microphone access", "Allowed for voice replies", maxSwipes = 6)
        val micLabel = AutoE2eHarness.waitTextContains(device, "Microphone access")
        val allowButtons = device.findObjects(By.text("Allow"))
        val micRowAllow =
            allowButtons.any { btn ->
                kotlin.math.abs(btn.visibleBounds.centerY() - micLabel.visibleBounds.centerY()) < 160
            }
        assertFalse("MicPermissionCard must not render Allow when RECORD_AUDIO is granted", micRowAllow)
        assertEquals(AutoE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun autoPrefs_corruptedBooleanValues_recoverFailClosedOnLaunch() {
        val ctx = AutoE2eHarness.targetContext().applicationContext
        // Corrupt both consent SharedPreferences files with wrong value types (String instead of Boolean).
        ctx.getSharedPreferences(AutoPrefs.FILE_MESSAGING, Context.MODE_PRIVATE).edit(commit = true) {
            putString(AutoPrefs.KEY_MESSAGING_CONSENT, "corrupted")
        }
        ctx.getSharedPreferences(AutoPrefs.FILE_MUSIC_CAPTURE, Context.MODE_PRIVATE).edit(commit = true) {
            putString(AutoPrefs.KEY_MUSIC_CONSENT, "corrupted")
        }

        val device = AutoE2eHarness.launchHome()
        assertFalse(AutoPrefs.isMusicCaptureConsented(ctx))
        assertFalse(AutoPrefs.isMessagingConsented(ctx))

        AutoE2eHarness.scrollToTextContains(device, "Music in the car")
        AutoE2eHarness.assertRowContains(device, "Send music to the car", "Plays on phone", maxSwipes = 6)
        AutoE2eHarness.scrollToTextContains(device, "Messages in the car")
        AutoE2eHarness.assertRowContains(device, "Mirror messages", "Stays on phone", maxSwipes = 6)
        assertEquals(AutoE2eHarness.packageName(), device.currentPackageName)
    }
}
