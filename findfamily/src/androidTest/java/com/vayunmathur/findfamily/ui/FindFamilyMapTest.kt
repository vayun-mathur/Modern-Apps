package com.vayunmathur.findfamily.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.findfamily.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Map chrome journey: launches FindFamily, resolves past startup loading, and
 * verifies the floating add menu (`Open add menu`) expands all expected action
 * items (`Person`, `Location`, `Link`, plus dev-only `Tracker`) and closes
 * cleanly via `Close add menu`.
 */
@RunWith(AndroidJUnit4::class)
class FindFamilyMapTest {
    private val harness = FindFamilyE2eHarness()

    @Test
    fun launch_showsMapAndAddMenuActions() {
        harness.launch()
        harness.waitHome()

        // Expand the floating add menu over the live map.
        harness.openAddMenu()
        harness.waitDesc(FindFamilyE2eHarness.FAB_CLOSE_DESC)
        harness.waitText("Person")
        harness.waitText("Location")
        harness.waitText("Link")
        if (BuildConfig.DEV_BUILD) {
            harness.waitText("Tracker")
        } else {
            assertNull(
                "Tracker menu item must not appear outside DEV_BUILD",
                harness.device.wait(Until.findObject(By.text("Tracker")), 2_000L),
            )
        }

        // Collapse the menu back to its closed state.
        harness.clickDesc(FindFamilyE2eHarness.FAB_CLOSE_DESC)
        harness.waitDesc(FindFamilyE2eHarness.FAB_OPEN_DESC)
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }
}
