package com.vayunmathur.things.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.things.data.ThingsPrefs
import com.vayunmathur.things.platform.DeviceController
import com.vayunmathur.things.ui.ThingsE2eHarness.ADD_DEVICE
import com.vayunmathur.things.ui.ThingsE2eHarness.APP_NAME
import com.vayunmathur.things.ui.ThingsE2eHarness.BACK_DESC
import com.vayunmathur.things.ui.ThingsE2eHarness.BOTTLE_STATUS
import com.vayunmathur.things.ui.ThingsE2eHarness.CONNECT_BOTTLE
import com.vayunmathur.things.ui.ThingsE2eHarness.CONNECT_SCALE
import com.vayunmathur.things.ui.ThingsE2eHarness.FORGET_DEVICE
import com.vayunmathur.things.ui.ThingsE2eHarness.KEY_BOTTLE_ADDRESS
import com.vayunmathur.things.ui.ThingsE2eHarness.KEY_BOTTLE_TEMP
import com.vayunmathur.things.ui.ThingsE2eHarness.LABEL_BATTERY
import com.vayunmathur.things.ui.ThingsE2eHarness.LABEL_PURITY
import com.vayunmathur.things.ui.ThingsE2eHarness.LABEL_TEMPERATURE
import com.vayunmathur.things.ui.ThingsE2eHarness.LABEL_WATER_LEVEL
import com.vayunmathur.things.ui.ThingsE2eHarness.LAST_UPDATED_PREFIX
import com.vayunmathur.things.ui.ThingsE2eHarness.NO_DEVICES
import com.vayunmathur.things.ui.ThingsE2eHarness.WAITING_FOR_DATA
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Home journeys: empty state, top-bar Devices entry + back navigation, and seeded
 * bottle telemetry states (waiting for data, full metrics with timestamp, charging,
 * and forgetting the paired bottle).
 */
@RunWith(AndroidJUnit4::class)
class ThingsHomeTest {
    @Before
    fun setUp() {
        ThingsE2eHarness.resetState()
    }

    @After
    fun tearDown() {
        ThingsE2eHarness.resetState()
    }

    @Test
    fun launch_pastGates_showsHomeEmptyState() {
        ThingsE2eHarness.launchMainActivity(expectedHomeText = NO_DEVICES)
        ThingsE2eHarness.waitText(APP_NAME)
        ThingsE2eHarness.waitText(NO_DEVICES)
        ThingsE2eHarness.waitText(ADD_DEVICE)
        ThingsE2eHarness.waitDesc(ADD_DEVICE)
        assertEquals(ThingsE2eHarness.packageName, ThingsE2eHarness.device.currentPackageName)
    }

    @Test
    fun home_topBarAction_opensDevicesAndBackReturnsHome() {
        ThingsE2eHarness.launchMainActivity(expectedHomeText = NO_DEVICES)
        ThingsE2eHarness.clickDesc(ADD_DEVICE)
        ThingsE2eHarness.waitText(CONNECT_BOTTLE)
        ThingsE2eHarness.waitText(CONNECT_SCALE)

        ThingsE2eHarness.clickDesc(BACK_DESC)
        ThingsE2eHarness.waitText(NO_DEVICES)
        assertEquals(ThingsE2eHarness.packageName, ThingsE2eHarness.device.currentPackageName)
    }

    @Test
    fun home_seededBottleWaitingForData_showsPlaceholderAndForgetReturnsEmpty() {
        ThingsE2eHarness.seedPairedBottle(
            tempC = null,
            tds = null,
            batteryPct = null,
            charging = false,
            volumePct = null,
            lastUpdatedMillis = null,
        )
        ThingsE2eHarness.launchMainActivity(expectedHomeText = BOTTLE_STATUS)

        ThingsE2eHarness.waitText(WAITING_FOR_DATA)
        ThingsE2eHarness.waitText(FORGET_DEVICE)
        ThingsE2eHarness.clickText(FORGET_DEVICE)

        ThingsE2eHarness.waitText(NO_DEVICES)
        assertFalse(DeviceController.bottlePaired.value)
        val prefs = ThingsPrefs.open(ThingsE2eHarness.targetContext)
        assertNull(ThingsPrefs.getString(prefs, KEY_BOTTLE_ADDRESS))
        assertNull(ThingsPrefs.getIntOrNull(prefs, KEY_BOTTLE_TEMP))
        assertEquals(ThingsE2eHarness.packageName, ThingsE2eHarness.device.currentPackageName)
    }

    @Test
    fun home_seededBottleFullTelemetry_rendersAllRowsAndTimestamp() {
        ThingsE2eHarness.seedPairedBottle(
            tempC = 22,
            tds = 45,
            batteryPct = 80,
            charging = false,
            volumePct = 65,
        )
        ThingsE2eHarness.launchMainActivity(expectedHomeText = BOTTLE_STATUS)

        ThingsE2eHarness.waitTextContains(LABEL_BATTERY)
        ThingsE2eHarness.waitTextContains("80%")
        ThingsE2eHarness.waitTextContains(LABEL_WATER_LEVEL)
        ThingsE2eHarness.waitTextContains("65%")
        ThingsE2eHarness.waitTextContains(LABEL_TEMPERATURE)
        ThingsE2eHarness.waitTextContains("22°C")
        ThingsE2eHarness.waitTextContains(LABEL_PURITY)
        ThingsE2eHarness.waitTextContains("45 ppm")
        ThingsE2eHarness.waitTextContains(LAST_UPDATED_PREFIX)
        ThingsE2eHarness.waitText(FORGET_DEVICE)
        assertEquals(ThingsE2eHarness.packageName, ThingsE2eHarness.device.currentPackageName)
    }

    @Test
    fun home_seededBottleCharging_rendersChargingBatteryState() {
        ThingsE2eHarness.seedPairedBottle(
            tempC = 21,
            tds = 60,
            batteryPct = 75,
            charging = true,
            volumePct = 90,
        )
        ThingsE2eHarness.launchMainActivity(expectedHomeText = BOTTLE_STATUS)

        ThingsE2eHarness.waitTextContains("75% (charging)")
        ThingsE2eHarness.waitTextContains("90%")
        assertEquals(ThingsE2eHarness.packageName, ThingsE2eHarness.device.currentPackageName)
    }
}
