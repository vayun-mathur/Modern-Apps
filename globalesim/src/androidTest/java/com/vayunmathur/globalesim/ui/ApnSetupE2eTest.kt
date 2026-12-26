package com.vayunmathur.globalesim.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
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
import java.io.IOException

/**
 * End-to-end verification of the Connection & APN setup helper on Purchase:
 * - Expands the Connection & APN setup card
 * - Verifies all 6 exact APN field labels and values
 * - Verifies copy actions for typed fields (`Globaldata`, `globaldata`, `default, supl, ia, xcap`)
 * - Verifies the Data Roaming and 1 GB credit connection tips
 * - Verifies the Open APN settings button is displayed and enabled
 */
@RunWith(AndroidJUnit4::class)
class ApnSetupE2eTest {
    @Test
    fun apnSetupHelper_expandsShowsAllSixFieldsCopyActionsTipsAndSettingsButton() {
        val device = launchApp()
        waitText(device, TOPUP_LABEL)

        // Locate and expand the Connection & APN setup helper card.
        val header = scrollToText(device, APN_SETUP_TITLE)
        val headerBounds = header.visibleBounds
        device.click(headerBounds.centerX(), headerBounds.centerY())
        Thread.sleep(SETTLE_MS)

        // Verify all 6 exact APN field labels and values.
        assertNotNull("Name label missing", scrollToText(device, "Name"))
        assertNotNull("Globaldata value missing", scrollToText(device, "Globaldata"))
        assertNotNull("APN label missing", scrollToText(device, "APN"))
        assertNotNull("globaldata value missing", scrollToText(device, "globaldata"))
        assertNotNull("APN type label missing", scrollToText(device, "APN type"))
        assertNotNull("APN type value missing", scrollToText(device, "default, supl, ia, xcap"))
        assertNotNull("APN protocol label missing", scrollToText(device, "APN protocol"))
        assertNotNull("APN roaming protocol label missing", scrollToText(device, "APN roaming protocol"))
        assertNotNull("IPv4/IPv6 value missing", scrollToText(device, "IPv4/IPv6"))
        assertNotNull("Network type label missing", scrollToText(device, "Network type"))
        assertNotNull("unspecified value missing", scrollToText(device, "unspecified"))

        // Verify 1-tap copy actions exist and tapping Copy APN works without leaving the app.
        assertNotNull("Copy Name action missing", scrollToDesc(device, "Copy Name"))
        val copyApn = scrollToDesc(device, "Copy APN")
        assertTrue("Copy APN should be enabled", copyApn.isEnabled)
        assertNotNull("Copy APN type action missing", scrollToDesc(device, "Copy APN type"))
        copyApn.click()
        assertNotNull(
            "APN copied snackbar missing",
            device.wait(Until.findObject(By.text(APN_COPIED_MESSAGE)), SHORT_MS),
        )
        assertEquals(packageName(), device.currentPackageName)
        // Wait for the transient snackbar to clear so it does not occlude Connection tips at the bottom.
        device.wait(Until.gone(By.text(APN_COPIED_MESSAGE)), SNACKBAR_DISMISS_MS)
        InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()

        // Verify Open APN settings button and connection tips (including 1 GB credit advice).
        val openSettings = scrollToText(device, OPEN_APN_SETTINGS)
        assertTrue("Open APN settings button should be enabled", openSettings.isEnabled)
        assertNotNull("Connection tips heading missing", scrollToText(device, CONNECTION_TIPS_TITLE))
        assertNotNull("Data Roaming tip missing", scrollToText(device, ROAMING_TIP))
        assertNotNull("1 GB credit advice missing", scrollToText(device, CREDIT_1GB_TIP))
        assertEquals(packageName(), device.currentPackageName)
    }

    private fun packageName(): String = InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launchApp(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val ctx = instrumentation.targetContext
        val pkg = ctx.packageName
        grantAll(instrumentation.uiAutomation, ctx.packageManager, pkg)
        val intent =
            checkNotNull(ctx.packageManager.getLaunchIntentForPackage(pkg)) {
                "no launcher intent for $pkg"
            }
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        assertNull("permission gate showing", device.wait(Until.findObject(By.text(GATE)), GATE_MS))
        return device
    }

    private fun waitText(
        device: UiDevice,
        text: String,
    ): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        return checkNotNull(obj) { "never appeared: $text" }
    }

    private fun scrollToText(
        device: UiDevice,
        text: String,
    ): UiObject2 {
        device.findObject(By.text(text))?.let { return it }
        repeat(MAX_SCROLLS) {
            swipeUp(device)
            device.findObject(By.text(text))?.let { return it }
        }
        repeat(MAX_SCROLLS) {
            swipeDown(device)
            device.findObject(By.text(text))?.let { return it }
        }
        return checkNotNull(device.wait(Until.findObject(By.text(text)), SHORT_MS)) {
            "never appeared after scrolling: $text"
        }
    }

    private fun scrollToDesc(
        device: UiDevice,
        desc: String,
    ): UiObject2 {
        device.findObject(By.desc(desc))?.let { return it }
        repeat(MAX_SCROLLS) {
            swipeUp(device)
            device.findObject(By.desc(desc))?.let { return it }
        }
        repeat(MAX_SCROLLS) {
            swipeDown(device)
            device.findObject(By.desc(desc))?.let { return it }
        }
        return checkNotNull(device.wait(Until.findObject(By.desc(desc)), SHORT_MS)) {
            "never appeared after scrolling (desc): $desc"
        }
    }

    private fun swipeUp(device: UiDevice) {
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * 60) / 100
        val endY = (device.displayHeight * 20) / 100
        device.swipe(x, startY, x, endY, SWIPE_STEPS)
        Thread.sleep(SCROLL_SETTLE_MS)
        InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
    }

    private fun swipeDown(device: UiDevice) {
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * 20) / 100
        val endY = (device.displayHeight * 60) / 100
        device.swipe(x, startY, x, endY, SWIPE_STEPS)
        Thread.sleep(SCROLL_SETTLE_MS)
        InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
    }

    private fun grantAll(
        ua: UiAutomation,
        pm: PackageManager,
        pkg: String,
    ) {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $pkg $p").close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val SHORT_MS = 3_000L
        const val SNACKBAR_DISMISS_MS = 8_000L
        const val GATE_MS = 4_000L
        const val SETTLE_MS = 600L
        const val SCROLL_SETTLE_MS = 350L
        const val SWIPE_STEPS = 30
        const val MAX_SCROLLS = 5
        const val GATE = "Grant Required Permissions"

        const val TOPUP_LABEL = "Top up amount (USD)"
        const val APN_SETUP_TITLE = "Connection & APN setup"
        const val APN_COPIED_MESSAGE = "APN copied"
        const val OPEN_APN_SETTINGS = "Open APN settings"
        const val CONNECTION_TIPS_TITLE = "Connection tips"
        const val ROAMING_TIP =
            "Turn on Data Roaming for the eSIM and set it as your mobile data SIM. Restart or toggle Airplane mode if needed."
        const val CREDIT_1GB_TIP =
            "Keep at least enough credit for 1 GB for the country you're in so data stays active smoothly."
    }
}
