package com.vayunmathur.things.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.things.data.ThingsPrefs
import com.vayunmathur.things.platform.DeviceController
import com.vayunmathur.things.platform.stopBottleScan
import com.vayunmathur.things.ui.ThingsE2eHarness.ADD_DEVICE
import com.vayunmathur.things.ui.ThingsE2eHarness.BACK_DESC
import com.vayunmathur.things.ui.ThingsE2eHarness.BOTTLE_STATUS
import com.vayunmathur.things.ui.ThingsE2eHarness.CANCEL
import com.vayunmathur.things.ui.ThingsE2eHarness.CONNECT_BOTTLE
import com.vayunmathur.things.ui.ThingsE2eHarness.CONNECT_SCALE
import com.vayunmathur.things.ui.ThingsE2eHarness.KEY_BOTTLE_ADDRESS
import com.vayunmathur.things.ui.ThingsE2eHarness.NO_DEVICES
import com.vayunmathur.things.ui.ThingsE2eHarness.NO_DEVICES_FOUND
import com.vayunmathur.things.ui.ThingsE2eHarness.PICKER_TITLE
import com.vayunmathur.things.ui.ThingsE2eHarness.SEARCHING
import com.vayunmathur.things.ui.ThingsE2eHarness.TEST_BOTTLE_ADDRESS
import com.vayunmathur.things.ui.ThingsE2eHarness.TEST_BOTTLE_NAME
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Add-bottle journeys: Devices screen navigation, bottle picker scan states
 * ("Searching…" and "No devices found"), Cancel & Back dismissal, and picking a
 * deterministic discovered bottle to pair it onto Home.
 */
@RunWith(AndroidJUnit4::class)
class ThingsAddTest {
    @Before
    fun setUp() {
        ThingsE2eHarness.resetState()
    }

    @After
    fun tearDown() {
        ThingsE2eHarness.resetState()
    }

    @Test
    fun openDevices_startBottleScan_showsDevicePicker() {
        ThingsE2eHarness.launchMainActivity(expectedHomeText = NO_DEVICES)
        ThingsE2eHarness.clickText(ADD_DEVICE)

        ThingsE2eHarness.waitText(CONNECT_BOTTLE)
        ThingsE2eHarness.waitText(CONNECT_SCALE)
        ThingsE2eHarness.clickText(CONNECT_BOTTLE)

        ThingsE2eHarness.waitText(PICKER_TITLE)
        val scanState = ThingsE2eHarness.waitAny(SEARCHING, NO_DEVICES_FOUND)
        assertTrue(
            "unexpected bottle picker scan state: $scanState",
            scanState == SEARCHING || scanState == NO_DEVICES_FOUND,
        )

        ThingsE2eHarness.device.pressBack()
        ThingsE2eHarness.waitText(CONNECT_BOTTLE)
        assertFalse(DeviceController.scanning.value)
        assertEquals(ThingsE2eHarness.packageName, ThingsE2eHarness.device.currentPackageName)
    }

    @Test
    fun bottlePicker_noDevicesFoundAndCancelButtonDismisses() {
        ThingsE2eHarness.launchMainActivity(expectedHomeText = NO_DEVICES)
        ThingsE2eHarness.clickText(ADD_DEVICE)
        ThingsE2eHarness.clickText(CONNECT_BOTTLE)

        ThingsE2eHarness.waitText(PICKER_TITLE)
        ThingsE2eHarness.instrumentation.runOnMainSync { DeviceController.stopBottleScan() }
        ThingsE2eHarness.waitText(NO_DEVICES_FOUND)

        ThingsE2eHarness.clickText(CANCEL)
        ThingsE2eHarness.waitTextGone(PICKER_TITLE)
        ThingsE2eHarness.waitText(CONNECT_BOTTLE)
        assertFalse(DeviceController.bottlePaired.value)
        assertEquals(ThingsE2eHarness.packageName, ThingsE2eHarness.device.currentPackageName)
    }

    @Test
    fun bottlePicker_seededDevice_cancelLeavesUnpaired_pickPairsAndShowsHomeCard() {
        ThingsE2eHarness.launchMainActivity(expectedHomeText = NO_DEVICES)
        ThingsE2eHarness.clickText(ADD_DEVICE)
        ThingsE2eHarness.clickText(CONNECT_BOTTLE)
        ThingsE2eHarness.waitText(PICKER_TITLE)

        // Seed a deterministic discovered bottle and cancel: nothing must be paired.
        ThingsE2eHarness.seedDiscoveredBottle(searching = true)
        ThingsE2eHarness.waitText(TEST_BOTTLE_NAME)
        ThingsE2eHarness.waitText(TEST_BOTTLE_ADDRESS)
        ThingsE2eHarness.waitText(SEARCHING)
        ThingsE2eHarness.clickText(CANCEL)
        ThingsE2eHarness.waitTextGone(PICKER_TITLE)
        assertFalse(DeviceController.bottlePaired.value)
        assertNull(ThingsPrefs.getString(ThingsPrefs.open(ThingsE2eHarness.targetContext), KEY_BOTTLE_ADDRESS))

        // Re-open picker, seed again, and pick the bottle to pair it.
        ThingsE2eHarness.clickText(CONNECT_BOTTLE)
        ThingsE2eHarness.waitText(PICKER_TITLE)
        ThingsE2eHarness.seedDiscoveredBottle(searching = false)
        ThingsE2eHarness.waitText(TEST_BOTTLE_NAME)
        ThingsE2eHarness.clickText(TEST_BOTTLE_NAME)

        ThingsE2eHarness.waitTextGone(PICKER_TITLE)
        assertTrue(DeviceController.bottlePaired.value)
        assertEquals(
            TEST_BOTTLE_ADDRESS,
            ThingsPrefs.getString(ThingsPrefs.open(ThingsE2eHarness.targetContext), KEY_BOTTLE_ADDRESS),
        )

        // Return to Home via the top-bar back button and assert the paired Bottle card renders.
        ThingsE2eHarness.clickDesc(BACK_DESC)
        ThingsE2eHarness.waitText(BOTTLE_STATUS)
        assertEquals(ThingsE2eHarness.packageName, ThingsE2eHarness.device.currentPackageName)
    }
}
