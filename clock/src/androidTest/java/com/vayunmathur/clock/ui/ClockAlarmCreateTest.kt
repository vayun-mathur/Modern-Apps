package com.vayunmathur.clock.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Journey: create an alarm from the Alarm tab (and cancel creation without saving) and verify
 * persistence across relaunch.
 */
@RunWith(AndroidJUnit4::class)
class ClockAlarmCreateTest {
    @Before
    fun setUp() {
        ClockE2eHarness.resetAppState()
    }

    @After
    fun tearDown() {
        ClockE2eHarness.resetAppState()
    }

    @Test
    fun createAlarm_appearsInList() {
        val device = ClockE2eHarness.launch()

        // Clean initial state shows the empty-state CTA.
        ClockE2eHarness.assertText(device, "Set an alarm")
        ClockE2eHarness.createAlarmViaUi(device, ALARM_NAME)

        // Empty-state CTA disappears and FAB takes over once an alarm exists.
        ClockE2eHarness.assertNoText(device, "Set an alarm")
        assertNotNull(
            "Add alarm FAB missing after first alarm created",
            ClockE2eHarness.findClickableByDesc(device, "Add"),
        )

        // Survives relaunch.
        ClockE2eHarness.relaunch(device)
        ClockE2eHarness.assertText(device, ALARM_NAME)
        assertEquals(ClockE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun createAlarm_cancelDoesNotSave() {
        val device = ClockE2eHarness.launch()

        ClockE2eHarness.clickText(device, "Set an alarm")
        ClockE2eHarness.assertText(device, "Save")
        ClockE2eHarness.setEditText(device, 0, "Discarded Alarm")
        val cancel = ClockE2eHarness.ensureVisibleAfterEdit(device, "Cancel")
        cancel.click()

        ClockE2eHarness.waitUntilGone(device, By.text("Save"))
        ClockE2eHarness.assertNoText(device, "Discarded Alarm")
        ClockE2eHarness.assertText(device, "Set an alarm")
        assertEquals(0, ClockE2eHarness.block { ClockE2eHarness.repository().getAllAlarms().size })
    }

    private companion object {
        const val ALARM_NAME = "Journey Alarm"
    }
}
