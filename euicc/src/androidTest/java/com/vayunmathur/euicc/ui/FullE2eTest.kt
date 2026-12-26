package com.vayunmathur.euicc.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.euicc.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full e2e launch smoke test: grants every requested runtime permission,
 * launches the permission-free exported `AddEsimActivity` with no code (which
 * deterministically routes to `Route.AddSim`), and asserts the app paints real
 * Add SIM content without crashing or getting stuck on a permission wall.
 *
 * Euicc has no launcher intent by design: the platform opens it from Settings
 * through `LuiActivity` (guarded by `BIND_EUICC_SERVICE`). On an unprivileged
 * headless emulator without eSIM hardware, `AddEsimActivity` is the canonical
 * direct entry and renders without requiring eUICC access.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    @Before
    fun setUp() {
        EuiccE2eSupport.clearSnapshotCache()
    }

    @After
    fun tearDown() {
        EuiccE2eSupport.clearSnapshotCache()
    }

    @Test
    fun launch_showsAddSimWithoutCrash() {
        val device = EuiccE2eSupport.launchAddEsim()

        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.add_profile_title))
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.add_sim_body))
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.scan_qr_button))
        EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.enter_code_button))
        assertEquals(EuiccE2eSupport.packageName, device.currentPackageName)
    }
}
