package com.vayunmathur.cast.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vayunmathur.cast.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full e2e test: launches the app, grants every requested permission, and
 * asserts it gets past the permission screen onto the device list.
 *
 * Cast is a single-screen app rooted on the TV picker; the launcher entry is an
 * activity-alias (LauncherAlias -> MainActivity) which getLaunchIntentForPackage
 * resolves, so the standard launch path applies. The device-list heading is always
 * composed, so the content wait keys on it.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on
 * hidden InputManager APIs that no longer exist on current releases, so every
 * compose-rule test dies before its first line. Text polling works for Compose
 * and non-Compose screens alike.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {

    @Before
    fun setUp() {
        CastE2eHarness.resetCastState(InstrumentationRegistry.getInstrumentation().targetContext)
    }

    @After
    fun tearDown() {
        CastE2eHarness.resetCastState(InstrumentationRegistry.getInstrumentation().targetContext)
    }

    @Test
    fun launch_grantsPermissions_showsDeviceList() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val device = CastE2eHarness.launchMain(instrumentation)

        CastE2eHarness.waitText(device, ctx.getString(R.string.app_name))
        CastE2eHarness.waitText(device, ctx.getString(R.string.cast_devices_heading))
        // Still alive in front: the process did not crash after painting content.
        assertEquals(ctx.packageName, device.currentPackageName)
    }
}
