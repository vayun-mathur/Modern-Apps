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
 * Journey: launch onto the television picker, the list body renders, scroll the list.
 *
 * Cast is a single-screen app rooted on the TV picker; the launcher entry is an
 * activity-alias (LauncherAlias -> MainActivity) which getLaunchIntentForPackage
 * resolves, so the standard launch path applies. An empty install shows the
 * scanning row, the no-devices empty state, or the local-network-blocked prompt,
 * then a swipe proves the list holds the screen without crashing.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on
 * hidden InputManager APIs that no longer exist on current releases, so every
 * compose-rule test dies before its first line. Text polling works for Compose
 * and non-Compose screens alike.
 */
@RunWith(AndroidJUnit4::class)
class CastHomeTest {
    @Before
    fun setUp() {
        CastE2eHarness.resetCastState(InstrumentationRegistry.getInstrumentation().targetContext)
    }

    @After
    fun tearDown() {
        CastE2eHarness.resetCastState(InstrumentationRegistry.getInstrumentation().targetContext)
    }

    @Test
    fun deviceList_rendersBody_scrollKeepsHeading() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val device = CastE2eHarness.launchMain(instrumentation)

        val devicesHeading = ctx.getString(R.string.cast_devices_heading)
        CastE2eHarness.waitText(device, ctx.getString(R.string.app_name))
        CastE2eHarness.waitDesc(device, CastE2eHarness.REFRESH_DESC)
        CastE2eHarness.waitText(device, devicesHeading)

        // The list body rendered: scanning, empty, or local-network blocked.
        val bodyState =
            CastE2eHarness.waitAny(
                device,
                ctx.getString(R.string.cast_no_devices),
                ctx.getString(R.string.cast_searching),
                ctx.getString(R.string.cast_local_network_blocked),
            )
        if (bodyState == ctx.getString(R.string.cast_no_devices)) {
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_no_devices_hint))
        }

        // Core interaction: scroll the list; the heading survives the gesture.
        val width = device.displayWidth
        val height = device.displayHeight
        device.swipe(width / 2, (height * 0.7).toInt(), width / 2, (height * 0.3).toInt(), 20)
        CastE2eHarness.waitText(device, devicesHeading)
        // Still alive in front: the process did not crash after painting content.
        assertEquals(ctx.packageName, device.currentPackageName)
    }
}
