package com.vayunmathur.findfamily.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full e2e test: launches FindFamily, grants every requested permission, and
 * verifies startup `Route.Loading` resolves onto the live `MainPage` map host
 * and `FamilyListSheet` with the add-menu FAB interactive.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    private val harness = FindFamilyE2eHarness()

    @Test
    fun launch_grantsPermissions_resolvesLoadingToFamilyMap() {
        harness.launch()
        harness.waitHome()
        harness.waitDesc(FindFamilyE2eHarness.FAB_OPEN_DESC)
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }
}
