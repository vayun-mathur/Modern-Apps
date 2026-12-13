package com.vayunmathur.home.ui

import android.app.UiAutomation
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for Home: the TV route (Route.TvHubs opens).
 *
 * One APK serves both form factors: MainActivity picks the TV host when
 * FormFactor.isTv is true (TV UI mode, or leanback without a touchscreen)
 * and the phone host otherwise. This test mirrors that exact detection in
 * the test process:
 * - On a TV device it asserts the real TvHubs picker opens ("Matter hubs"
 *   with its honest empty/blocked state, or a real hub card) and that the
 *   D-pad retry action is present.
 * - On a non-TV device TvHubs is form-factor gated and cannot open; the
 *   test asserts that honestly by name — the phone hub picker is shown and
 *   the TV title is absent — instead of faking a TV route.
 *
 * Opening a hub (TvHub/TvDevice) needs a real hardware Matter hub on the
 * LAN, so no hub is tapped here; see HomeComprehensiveE2eTest for the same
 * HARDWARE_REQUIRED contract on the phone side.
 *
 * UiDevice polling, not compose-test (see HomeComprehensiveE2eTest).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Test
    fun tvHubs_opensOnTv_honestPhoneGateOnNonTv() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        launch(device, targetContext, packageName)
        if (isTv(targetContext)) {
            waitText(device, TV_HUBS_TITLE)
            val state = waitAny(device, TV_NO_HUBS, BLOCKED, SEARCH_AGAIN)
            assertTrue(
                "TvHubs showed an unexpected state: $state",
                state == TV_NO_HUBS || state == BLOCKED || state == SEARCH_AGAIN,
            )
            // D-pad focus target: the retry action is always rendered.
            waitText(device, SEARCH_AGAIN)
        } else {
            // Honest non-TV gate: the phone picker, never the TV picker.
            waitAny(device, PHONE_NO_HUB, BLOCKED, PHONE_CONNECT)
            assertNull(
                "TV hub picker opened on a non-TV device",
                device.findObject(By.text(TV_HUBS_TITLE)),
            )
        }
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun tvHubsRetry_keepsTvPickerOnTv_honestPhoneGateOnNonTv() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        launch(device, targetContext, packageName)
        if (isTv(targetContext)) {
            waitText(device, TV_HUBS_TITLE)
            clickText(device, SEARCH_AGAIN)
            // Retry re-runs discovery in place: the TV picker stays up with
            // its empty/blocked state (no hub exists on the test LAN).
            waitText(device, TV_HUBS_TITLE)
            waitAny(device, TV_NO_HUBS, BLOCKED, SEARCH_AGAIN)
        } else {
            waitAny(device, PHONE_NO_HUB, BLOCKED, PHONE_CONNECT)
            assertNull(
                "TV hub picker opened on a non-TV device",
                device.findObject(By.text(TV_HUBS_TITLE)),
            )
        }
        assertEquals(packageName, device.currentPackageName)
    }

    private fun isTv(ctx: Context): Boolean {
        val uiMode = (ctx.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)
            ?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
        if (uiMode) return true
        val pm = ctx.packageManager
        return pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) &&
            !pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
    }

    fun launch(device: UiDevice, ctx: Context, pkg: String) {
        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)
        assertNotNull("no launcher intent for $pkg", intent)
        requireNotNull(intent).addFlags(
            Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK,
        )
        ctx.startActivity(intent)
        assertGateAbsent(device)
    }

    fun assertGateAbsent(device: UiDevice) {
        assertNull("permission gate showing", device.wait(Until.findObject(By.text(GATE)), GATE_MS))
    }

    fun waitText(device: UiDevice, text: String): UiObject2 {
        val o = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("never appeared: $text", o)
        return requireNotNull(o)
    }

    fun clickText(device: UiDevice, text: String) {
        val o = waitText(device, text)
        val b = o.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(CLICK_SETTLE_MS)
    }

    fun waitAny(device: UiDevice, vararg texts: String): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) {
                device.findObject(By.text(t))?.let { return t }
            }
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    fun grantAll(ua: UiAutomation, pm: PackageManager, pkg: String) {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $pkg $p").close()
            } catch (_: Exception) {
            }
        }
        for (c in SPECIAL) {
            try {
                ua.executeShellCommand(c.format(pkg)).close()
            } catch (_: Exception) {
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val GATE_MS = 5_000L
        const val POLL_MS = 250L
        const val CLICK_SETTLE_MS = 600L
        const val GATE = "Grant Required Permissions"
        const val TV_HUBS_TITLE = "Matter hubs"
        const val TV_NO_HUBS = "No hubs found. Set up a hub on your phone."
        const val BLOCKED = "Allow local network access to find hubs on your Wi-Fi."
        const val SEARCH_AGAIN = "Search again"
        const val PHONE_NO_HUB = "No Matter hub found"
        const val PHONE_CONNECT = "Connect"
        val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
