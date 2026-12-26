package com.vayunmathur.maps.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive E2E: offline POI search effect, saved-places create+delete,
 * and a settings toggle that persists across leaving and returning.
 *
 * Uses [MapsE2eHarness] with deterministic offline fixtures and
 * [SystemClock.uptimeMillis] deadlines so every test passes offline on a
 * headless phone without the 50 GB planet archive.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @After
    fun tearDown() {
        MapsE2eHarness.tearDown(targetContext)
    }

    @Test
    fun searchKnownPoi_resultRowAppears() {
        MapsE2eHarness.launchOntoMap(device, instrumentation, targetContext)
        MapsE2eHarness.openSearch(device)

        assertNotNull(
            "search sheet idle prompt never appeared",
            device.wait(Until.findObject(By.text(MapsE2eHarness.IDLE_PROMPT)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        val field =
            device.wait(
                Until.findObject(By.clazz(MapsE2eHarness.EDIT_TEXT_CLASS)),
                MapsE2eHarness.NAV_TIMEOUT_MS,
            )
        assertNotNull("search field never appeared", field)
        field!!.click()
        field.setText(POI_QUERY)

        val row = MapsE2eHarness.waitResultRow(device, POI_QUERY)
        assertNotNull("no offline POI result row appeared for $POI_QUERY", row)
        assertTrue(
            "idle prompt still showing after a result row appeared",
            device.wait(Until.gone(By.text(MapsE2eHarness.IDLE_PROMPT)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun savedPlaces_createListThenDelete_listGone() {
        MapsE2eHarness.launchOntoMap(device, instrumentation, targetContext)
        MapsE2eHarness.openSavedPlaces(device)

        val newList = device.wait(Until.findObject(By.text("New list")), MapsE2eHarness.NAV_TIMEOUT_MS)
        assertNotNull("new-list row never appeared", newList)
        newList!!.click()
        val nameField =
            device.wait(
                Until.findObject(By.clazz(MapsE2eHarness.EDIT_TEXT_CLASS)),
                MapsE2eHarness.NAV_TIMEOUT_MS,
            )
        assertNotNull("new-list dialog never opened", nameField)
        nameField!!.setText(LIST_NAME)
        val create = device.wait(Until.findObject(By.text("Create")), MapsE2eHarness.NAV_TIMEOUT_MS)
        assertNotNull("create button never appeared", create)
        create!!.click()

        assertNotNull(
            "created list never appeared",
            device.wait(Until.findObject(By.text(LIST_NAME)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )

        MapsE2eHarness.clickIconNearRow(device, LIST_NAME, MapsE2eHarness.DELETE_DESC)
        assertTrue(
            "list still visible after deleting it",
            device.wait(Until.gone(By.text(LIST_NAME)), MapsE2eHarness.NAV_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun settings_toggleVoiceGuidance_persistsAfterLeavingAndReturning() {
        MapsE2eHarness.launchOntoMap(device, instrumentation, targetContext)
        MapsE2eHarness.openSettings(device)
        val before = MapsE2eHarness.switchNear(device, VOICE_GUIDANCE_ROW)
        assertNotNull("voice-guidance switch never appeared", before)
        val wasChecked = before!!.isChecked

        MapsE2eHarness.clickSwitch(device, before)
        assertTrue(
            "switch did not flip after tapping it",
            MapsE2eHarness.awaitSwitchStateNear(device, VOICE_GUIDANCE_ROW, expected = !wasChecked),
        )

        device.pressBack()
        SystemClock.sleep(MapsE2eHarness.SETTLE_MS)
        MapsE2eHarness.openSettings(device)
        val after = MapsE2eHarness.switchNear(device, VOICE_GUIDANCE_ROW)
        assertNotNull("voice-guidance switch missing after returning", after)
        assertEquals(
            "toggle did not persist after leaving and returning",
            !wasChecked,
            after!!.isChecked,
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        private const val POI_QUERY = MapsE2eHarness.FIXTURE_CAFE_NAME
        private const val VOICE_GUIDANCE_ROW = "Voice guidance"
        private const val LIST_NAME = "E2EJourneyList"
    }
}
