package com.vayunmathur.maps.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Settings E2E: section/row inventory, Map theme dropdown selection and
 * persistence, Voice guidance / Globe view / Google services / Auto-update
 * switches persistence, offline Check for map updates action, and Reset
 * defaults confirmation dialog (Cancel + Confirm, preserving consent-asked).
 */
@RunWith(AndroidJUnit4::class)
class MapsSettingsTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @After
    fun tearDown() {
        MapsE2eHarness.tearDown(targetContext)
    }

    @Test
    fun settings_openFromMap_settingsRowsVisible() {
        MapsE2eHarness.launchOntoMap(device, instrumentation, targetContext)
        MapsE2eHarness.openSettings(device)

        assertNotNull(
            "Display section missing",
            device.wait(Until.findObject(By.text("Display")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNotNull(
            "Map theme row missing",
            device.wait(Until.findObject(By.text("Map theme")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNotNull(
            "Globe view row missing",
            device.wait(Until.findObject(By.text("Globe view")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNotNull(
            "Navigation section missing",
            device.wait(Until.findObject(By.text("Navigation")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNotNull(
            "Voice guidance row missing",
            device.wait(Until.findObject(By.text("Voice guidance")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNotNull("Places & maps section missing", MapsE2eHarness.scrollToText(device, "Places & maps"))
        assertNotNull("Google services row missing", MapsE2eHarness.scrollToText(device, "Google services"))
        assertNotNull("Saved places row missing", MapsE2eHarness.scrollToText(device, "Saved places"))
        assertNotNull("Offline map data section missing", MapsE2eHarness.scrollToText(device, "Offline map data"))
        assertNotNull("Check for map updates row missing", MapsE2eHarness.scrollToText(device, "Check for map updates"))
        assertNotNull("Auto-update maps row missing", MapsE2eHarness.scrollToText(device, "Auto-update maps"))
        assertNotNull("Reset row missing", MapsE2eHarness.scrollToText(device, "Reset"))
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun settings_mapThemeSelect_persistsAcrossReopen() {
        MapsE2eHarness.launchOntoMap(device, instrumentation, targetContext)
        MapsE2eHarness.openSettings(device)

        assertNotNull(
            "default System default theme missing",
            device.wait(Until.findObject(By.text("System default")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )

        // System default -> Dark
        device.wait(Until.findObject(By.text("Map theme")), MapsE2eHarness.NAV_TIMEOUT_MS)!!.click()
        val darkOption = device.wait(Until.findObject(By.text("Dark")), MapsE2eHarness.NAV_TIMEOUT_MS)
        assertNotNull("Dark theme option missing", darkOption)
        darkOption!!.click()
        assertNotNull(
            "Dark theme selection did not show on row",
            device.wait(Until.findObject(By.text("Dark")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )

        // Leave and reopen Settings: Dark must persist.
        device.pressBack()
        SystemClock.sleep(MapsE2eHarness.SETTLE_MS)
        MapsE2eHarness.openSettings(device)
        assertNotNull(
            "Dark theme did not persist across leaving and returning",
            device.wait(Until.findObject(By.text("Dark")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )

        // Dark -> Light
        device.wait(Until.findObject(By.text("Map theme")), MapsE2eHarness.NAV_TIMEOUT_MS)!!.click()
        val lightOption = device.wait(Until.findObject(By.text("Light")), MapsE2eHarness.NAV_TIMEOUT_MS)
        assertNotNull("Light theme option missing", lightOption)
        lightOption!!.click()
        device.pressBack()
        SystemClock.sleep(MapsE2eHarness.SETTLE_MS)
        MapsE2eHarness.openSettings(device)
        assertNotNull(
            "Light theme did not persist across leaving and returning",
            device.wait(Until.findObject(By.text("Light")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun settings_switchesAndManualUpdateCheck_persistAcrossReopen() {
        MapsE2eHarness.launchOntoMap(device, instrumentation, targetContext)
        MapsE2eHarness.openSettings(device)

        val voiceBefore = MapsE2eHarness.switchNear(device, "Voice guidance")!!
        val globeBefore = MapsE2eHarness.switchNear(device, "Globe view")!!
        assertTrue("Voice guidance should default to on", voiceBefore.isChecked)
        assertFalse("Globe view should default to off", globeBefore.isChecked)

        MapsE2eHarness.clickSwitch(device, voiceBefore)
        assertTrue(
            "Voice guidance switch did not flip off",
            MapsE2eHarness.awaitSwitchStateNear(device, "Voice guidance", expected = false),
        )
        MapsE2eHarness.clickSwitch(device, MapsE2eHarness.switchNear(device, "Globe view")!!)
        assertTrue(
            "Globe view switch did not flip on",
            MapsE2eHarness.awaitSwitchStateNear(device, "Globe view", expected = true),
        )

        val googleBefore = MapsE2eHarness.switchNear(device, "Google services")!!
        assertFalse("Google services should default to off", googleBefore.isChecked)
        MapsE2eHarness.clickSwitch(device, googleBefore)
        assertTrue(
            "Google services switch did not flip on",
            MapsE2eHarness.awaitSwitchStateNear(device, "Google services", expected = true),
        )

        val autoUpdateBefore = MapsE2eHarness.switchNear(device, "Auto-update maps")!!
        assertTrue("Auto-update maps should default to on", autoUpdateBefore.isChecked)
        MapsE2eHarness.clickSwitch(device, autoUpdateBefore)
        assertTrue(
            "Auto-update maps switch did not flip off",
            MapsE2eHarness.awaitSwitchStateNear(device, "Auto-update maps", expected = false),
        )

        // Manual check row must remain safe offline.
        val checkUpdates = MapsE2eHarness.scrollToText(device, "Check for map updates")
        assertNotNull("Check for map updates row missing", checkUpdates)
        checkUpdates!!.click()
        SystemClock.sleep(MapsE2eHarness.SETTLE_MS)
        assertEquals(packageName, device.currentPackageName)

        // Leave Settings and return: every switch must retain its flipped value.
        device.pressBack()
        SystemClock.sleep(MapsE2eHarness.SETTLE_MS)
        MapsE2eHarness.openSettings(device)

        assertFalse(
            "Voice guidance toggle did not persist",
            MapsE2eHarness.switchNear(device, "Voice guidance")!!.isChecked,
        )
        assertTrue(
            "Globe view toggle did not persist",
            MapsE2eHarness.switchNear(device, "Globe view")!!.isChecked,
        )
        assertTrue(
            "Google services toggle did not persist",
            MapsE2eHarness.switchNear(device, "Google services")!!.isChecked,
        )
        assertFalse(
            "Auto-update maps toggle did not persist",
            MapsE2eHarness.switchNear(device, "Auto-update maps")!!.isChecked,
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun settings_resetDefaults_cancelKeepsEdits_confirmRestoresAndKeepsConsentAsked() {
        MapsE2eHarness.launchOntoMap(device, instrumentation, targetContext)
        MapsE2eHarness.openSettings(device)

        // Change multiple settings away from defaults.
        device.wait(Until.findObject(By.text("Map theme")), MapsE2eHarness.NAV_TIMEOUT_MS)!!.click()
        device.wait(Until.findObject(By.text("Dark")), MapsE2eHarness.NAV_TIMEOUT_MS)!!.click()
        MapsE2eHarness.clickSwitch(device, MapsE2eHarness.switchNear(device, "Voice guidance")!!)
        assertTrue(MapsE2eHarness.awaitSwitchStateNear(device, "Voice guidance", expected = false))
        MapsE2eHarness.clickSwitch(device, MapsE2eHarness.switchNear(device, "Google services")!!)
        assertTrue(MapsE2eHarness.awaitSwitchStateNear(device, "Google services", expected = true))

        // Tap Reset -> Cancel keeps modified settings intact.
        val resetRow = MapsE2eHarness.scrollToText(device, "Reset")
        assertNotNull("Reset row missing", resetRow)
        resetRow!!.click()
        assertNotNull(
            "Reset confirmation message missing",
            device.wait(Until.findObject(By.text(RESET_CONFIRM_MSG)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        device.wait(Until.findObject(By.text("Cancel")), MapsE2eHarness.NAV_TIMEOUT_MS)!!.click()
        assertTrue(
            "Reset confirmation dialog did not dismiss on Cancel",
            device.wait(Until.gone(By.text(RESET_CONFIRM_MSG)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertTrue(
            "Google services should remain on after cancelling reset",
            MapsE2eHarness.switchNear(device, "Google services")!!.isChecked,
        )

        // Tap Reset -> confirm Reset button below the dialog message restores defaults.
        MapsE2eHarness.scrollToText(device, "Reset")!!.click()
        val msg = device.wait(Until.findObject(By.text(RESET_CONFIRM_MSG)), MapsE2eHarness.NAV_TIMEOUT_MS)
        assertNotNull("Reset confirmation dialog did not reopen", msg)
        val confirmReset =
            device
                .findObjects(By.text("Reset"))
                .orEmpty()
                .firstOrNull { it.visibleBounds.top > msg!!.visibleBounds.bottom }
        assertNotNull("Reset confirm button missing below dialog message", confirmReset)
        confirmReset!!.click()
        assertTrue(
            "Reset dialog did not close after confirming",
            device.wait(Until.gone(By.text(RESET_CONFIRM_MSG)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )

        MapsE2eHarness.scrollUpToText(device, "Display")
        assertNotNull(
            "Map theme did not reset to System default",
            device.wait(Until.findObject(By.text("System default")), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertTrue(
            "Voice guidance did not reset to on",
            MapsE2eHarness.awaitSwitchStateNear(device, "Voice guidance", expected = true),
        )
        assertTrue(
            "Google services did not reset to off",
            MapsE2eHarness.awaitSwitchStateNear(device, "Google services", expected = false),
        )

        // Returning to map after Reset must NOT re-trigger the first-launch consent dialog.
        device.pressBack()
        assertNotNull(
            "map search pill missing after Reset",
            device.wait(Until.findObject(By.text(MapsE2eHarness.SEARCH_PILL)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertNull(
            "Google consent dialog unexpectedly re-triggered after Reset defaults",
            device.wait(Until.findObject(By.text(MapsE2eHarness.CONSENT_TITLE)), MapsE2eHarness.SHORT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        private const val RESET_CONFIRM_MSG = "Restore all default settings?"
    }
}
