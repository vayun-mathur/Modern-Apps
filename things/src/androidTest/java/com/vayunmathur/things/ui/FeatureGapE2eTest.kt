package com.vayunmathur.things.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.things.data.ThingsPrefs
import com.vayunmathur.things.platform.DeviceController
import com.vayunmathur.things.platform.stopScaleScan
import com.vayunmathur.things.ui.ThingsE2eHarness.ADD_DEVICE
import com.vayunmathur.things.ui.ThingsE2eHarness.BACK_DESC
import com.vayunmathur.things.ui.ThingsE2eHarness.CANCEL
import com.vayunmathur.things.ui.ThingsE2eHarness.CONNECT_BOTTLE
import com.vayunmathur.things.ui.ThingsE2eHarness.CONNECT_SCALE
import com.vayunmathur.things.ui.ThingsE2eHarness.KEY_SCALE_ADDRESS
import com.vayunmathur.things.ui.ThingsE2eHarness.NO_DEVICES
import com.vayunmathur.things.ui.ThingsE2eHarness.NO_DEVICES_FOUND
import com.vayunmathur.things.ui.ThingsE2eHarness.PICKER_TITLE
import com.vayunmathur.things.ui.ThingsE2eHarness.SCALE_TITLE
import com.vayunmathur.things.ui.ThingsE2eHarness.SEARCHING
import com.vayunmathur.things.ui.ThingsE2eHarness.TEST_SCALE_ADDRESS
import com.vayunmathur.things.ui.ThingsE2eHarness.TEST_SCALE_NAME
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * ScalePicker (`Route.ScalePickerDialog`) journeys: honest scan state ("Searching…" or
 * "No devices found"), Cancel & Back dismissal, Devices screen entries, and picking a
 * deterministic discovered scale to pair it onto Home.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Before
    fun setUp() {
        ThingsE2eHarness.resetState()
    }

    @After
    fun tearDown() {
        ThingsE2eHarness.resetState()
    }

    @Test
    fun scalePicker_opensFromDevices_showsHonestScanState_andDismisses() {
        ThingsE2eHarness.launchMainActivity(expectedHomeText = NO_DEVICES)
        ThingsE2eHarness.clickText(ADD_DEVICE)
        ThingsE2eHarness.waitText(CONNECT_BOTTLE)
        ThingsE2eHarness.waitText(CONNECT_SCALE)
        ThingsE2eHarness.clickText(CONNECT_SCALE)

        ThingsE2eHarness.waitText(PICKER_TITLE)
        val scanState = ThingsE2eHarness.waitAny(SEARCHING, NO_DEVICES_FOUND)
        assertTrue(
            "scale picker settled into an unexpected state: $scanState",
            scanState == SEARCHING || scanState == NO_DEVICES_FOUND,
        )

        ThingsE2eHarness.device.pressBack()
        ThingsE2eHarness.waitText(CONNECT_SCALE)
        assertFalse(DeviceController.scaleScanning.value)
        assertEquals(ThingsE2eHarness.packageName, ThingsE2eHarness.device.currentPackageName)
    }

    @Test
    fun devicesScreen_scaleEntryPresentAlongsideBottle() {
        ThingsE2eHarness.launchMainActivity(expectedHomeText = NO_DEVICES)
        ThingsE2eHarness.clickText(ADD_DEVICE)
        ThingsE2eHarness.waitText(CONNECT_SCALE)
        ThingsE2eHarness.waitText(CONNECT_BOTTLE)
        ThingsE2eHarness.clickDesc(BACK_DESC)
        ThingsE2eHarness.waitText(NO_DEVICES)
        assertEquals(ThingsE2eHarness.packageName, ThingsE2eHarness.device.currentPackageName)
    }

    @Test
    fun scalePicker_noDevicesFoundAndCancelButtonDismisses() {
        ThingsE2eHarness.launchMainActivity(expectedHomeText = NO_DEVICES)
        ThingsE2eHarness.clickText(ADD_DEVICE)
        ThingsE2eHarness.clickText(CONNECT_SCALE)

        ThingsE2eHarness.waitText(PICKER_TITLE)
        ThingsE2eHarness.instrumentation.runOnMainSync { DeviceController.stopScaleScan() }
        ThingsE2eHarness.waitText(NO_DEVICES_FOUND)

        ThingsE2eHarness.clickText(CANCEL)
        ThingsE2eHarness.waitTextGone(PICKER_TITLE)
        ThingsE2eHarness.waitText(CONNECT_SCALE)
        assertFalse(DeviceController.scalePaired.value)
        assertEquals(ThingsE2eHarness.packageName, ThingsE2eHarness.device.currentPackageName)
    }

    @Test
    fun scalePicker_seededDevice_cancelLeavesUnpaired_pickPairsAndShowsHomeCard() {
        ThingsE2eHarness.launchMainActivity(expectedHomeText = NO_DEVICES)
        ThingsE2eHarness.clickText(ADD_DEVICE)
        ThingsE2eHarness.clickText(CONNECT_SCALE)
        ThingsE2eHarness.waitText(PICKER_TITLE)

        // Seed a deterministic discovered scale and cancel: nothing must be paired.
        ThingsE2eHarness.seedDiscoveredScale(searching = true)
        ThingsE2eHarness.waitText(TEST_SCALE_NAME)
        ThingsE2eHarness.waitText(TEST_SCALE_ADDRESS)
        ThingsE2eHarness.waitText(SEARCHING)
        ThingsE2eHarness.clickText(CANCEL)
        ThingsE2eHarness.waitTextGone(PICKER_TITLE)
        assertFalse(DeviceController.scalePaired.value)
        assertNull(ThingsPrefs.getString(ThingsPrefs.open(ThingsE2eHarness.targetContext), KEY_SCALE_ADDRESS))

        // Re-open picker, seed again, and pick the scale to pair it.
        ThingsE2eHarness.clickText(CONNECT_SCALE)
        ThingsE2eHarness.waitText(PICKER_TITLE)
        ThingsE2eHarness.seedDiscoveredScale(searching = false)
        ThingsE2eHarness.waitText(TEST_SCALE_NAME)
        ThingsE2eHarness.clickText(TEST_SCALE_NAME)

        ThingsE2eHarness.waitTextGone(PICKER_TITLE)
        assertTrue(DeviceController.scalePaired.value)
        assertEquals(
            TEST_SCALE_ADDRESS,
            ThingsPrefs.getString(ThingsPrefs.open(ThingsE2eHarness.targetContext), KEY_SCALE_ADDRESS),
        )

        // Return to Home via the top-bar back button and assert the paired Scale card renders.
        ThingsE2eHarness.clickDesc(BACK_DESC)
        ThingsE2eHarness.waitText(SCALE_TITLE)
        assertEquals(ThingsE2eHarness.packageName, ThingsE2eHarness.device.currentPackageName)
    }
}
