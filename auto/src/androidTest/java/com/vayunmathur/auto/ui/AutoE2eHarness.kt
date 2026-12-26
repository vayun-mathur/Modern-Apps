package com.vayunmathur.auto.ui

import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.edit
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.auto.data.AutoPrefs
import com.vayunmathur.auto.data.PinnedAppsPrefs
import com.vayunmathur.auto.network.WifiDirectConnector
import com.vayunmathur.auto.platform.AutoSessionState
import com.vayunmathur.auto.platform.MaosRoleStatus
import com.vayunmathur.auto.platform.MessagingPrefs
import com.vayunmathur.auto.platform.MusicCapturePrefs
import com.vayunmathur.auto.platform.TransportState
import com.vayunmathur.auto.protocol.UsbSession
import com.vayunmathur.auto.protocol.WirelessSession
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException

/**
 * Shared UiAutomator harness for `:auto` instrumented E2E tests.
 *
 * Uses UiDevice polling rather than Compose Espresso rules (which fail on
 * current releases due to hidden InputManager reflection), isolates process-wide
 * state ([AutoSessionState], [TransportState], [WifiDirectConnector],
 * [MusicCaptureGrant], and [AutoPrefs]) before/after every test, and handles
 * vertical scrolling for compact `Medium_Phone` viewports.
 */
object AutoE2eHarness {
    const val TIMEOUT_MS = 20_000L
    const val SHORT_MS = 5_000L
    const val GATE_MS = 3_000L
    const val GATE_TITLE = "Grant Required Permissions"

    private val SPECIAL_APPOPS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    fun device(): UiDevice = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    fun targetContext(): Context = InstrumentationRegistry.getInstrumentation().targetContext

    fun packageName(): String = targetContext().packageName

    /**
     * Grants every headlessly grantable runtime permission + special appop so
     * tests start from a deterministic baseline. Never revokes permissions on
     * the target package (revoking kills the instrumented process).
     */
    fun grantAllPermissions() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val pkg = ctx.packageName
        val ua: UiAutomation = instrumentation.uiAutomation
        val info =
            try {
                ctx.packageManager.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $pkg not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $pkg $permission").close()
            } catch (_: SecurityException) {
                // Not headlessly grantable; feature assertions handle it honestly.
            } catch (_: IOException) {
                // Shell pipe failed.
            }
        }
        for (command in SPECIAL_APPOPS) {
            try {
                ua.executeShellCommand(command.format(pkg)).close()
            } catch (_: SecurityException) {
                // Appop unavailable on this release.
            } catch (_: IOException) {
                // Shell pipe failed.
            }
        }
    }

    /**
     * Restores all in-process singletons and persisted `:auto` preferences to a
     * clean, fail-closed, disconnected baseline so tests never bleed into each other.
     */
    fun resetAppState() {
        val ctx = targetContext()
        WifiDirectConnector.cancel()
        TransportState.publishUsb(UsbSession())
        TransportState.publishWireless(WirelessSession())
        TransportState.publishRole(MaosRoleStatus.isProjectionRoleHeld(ctx))
        AutoSessionState.onSocketAccepted()
        AutoSessionState.onDisconnected()
        MessagingPrefs.setMirroringConsented(ctx, false)
        MusicCapturePrefs.setMusicCaptureConsented(ctx, false)
        MusicCaptureGrant.clear()
        runCatching {
            ctx.applicationContext
                .getSharedPreferences(AutoPrefs.FILE_REFUSED_APPS, Context.MODE_PRIVATE)
                .edit { clear() }
        }
        runBlocking {
            PinnedAppsPrefs.setPinned(ctx, emptyList())
        }
    }

    /** Grants permissions, launches `MainActivity` fresh, and waits past `Route.Loading`. */
    fun launchHome(): UiDevice {
        grantAllPermissions()
        return relaunchHome()
    }

    /**
     * Relaunches `MainActivity` in a fresh task without touching persisted prefs,
     * for verifying preference persistence across cold activity restart.
     */
    fun relaunchHome(): UiDevice {
        val device = device()
        val ctx = targetContext()
        val pkg = ctx.packageName
        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)
        assertNotNull("no launcher intent for $pkg", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        assertGateAbsent(device)
        waitText(device, "Connection")
        assertEquals(pkg, device.currentPackageName)
        return device
    }

    fun assertGateAbsent(device: UiDevice) {
        assertNull(
            "permission gate is showing",
            device.wait(Until.findObject(By.text(GATE_TITLE)), GATE_MS),
        )
    }

    /**
     * Flushes UiAutomation's AccessibilityNodeInfo cache (API 33+) so in-place
     * Compose recompositions are observed immediately rather than waiting on
     * cached accessibility snapshots.
     */
    fun refreshAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
            }
        }
    }

    /**
     * Checks enabled state across both the matched semantics node and its
     * clickable container parent (Material3 IconButton places `enabled=false`
     * on the outer 48dp touch-target node while `contentDescription` lives on
     * an inner semantics child).
     */
    fun isActionEnabled(node: UiObject2): Boolean = node.isEnabled && (node.parent?.isEnabled != false)

    fun waitText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 = waitSelector(device, By.text(text), "never appeared: $text", timeoutMs)

    fun waitTextContains(
        device: UiDevice,
        substring: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 = waitSelector(device, By.textContains(substring), "never appeared (contains): $substring", timeoutMs)

    fun waitDesc(
        device: UiDevice,
        description: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 = waitSelector(device, By.desc(description), "never appeared (desc): $description", timeoutMs)

    private fun waitSelector(
        device: UiDevice,
        selector: BySelector,
        failureMessage: String,
        timeoutMs: Long,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            refreshAccessibilityCache()
            device.findObject(selector)?.let { return it }
            SystemClock.sleep(150)
        }
        refreshAccessibilityCache()
        val last = device.findObject(selector)
        assertNotNull(failureMessage, last)
        return last!!
    }

    fun waitAnyText(
        device: UiDevice,
        vararg texts: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): String {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            refreshAccessibilityCache()
            for (t in texts) {
                if (device.findObject(By.text(t)) != null) return t
            }
            for (t in texts) {
                if (device.findObject(By.textContains(t)) != null) return t
            }
            SystemClock.sleep(150)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    fun waitGoneTextContains(
        device: UiDevice,
        substring: String,
        timeoutMs: Long = SHORT_MS,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            refreshAccessibilityCache()
            if (device.findObject(By.textContains(substring)) == null) return
            SystemClock.sleep(150)
        }
        throw AssertionError("still present: $substring")
    }

    fun scrollToText(
        device: UiDevice,
        text: String,
        maxSwipes: Int = 14,
    ): UiObject2 = scrollToSelector(device, By.text(text), "text=$text", maxSwipes)

    fun scrollToTextContains(
        device: UiDevice,
        substring: String,
        maxSwipes: Int = 14,
    ): UiObject2 = scrollToSelector(device, By.textContains(substring), "textContains=$substring", maxSwipes)

    fun scrollToSelector(
        device: UiDevice,
        selector: BySelector,
        label: String,
        maxSwipes: Int = 14,
    ): UiObject2 {
        findSafeVisible(device, selector)?.let { return it }
        // Swipe down through the scrollable container first.
        repeat(maxSwipes) {
            swipeDown(device)
            findSafeVisible(device, selector)?.let { return it }
        }
        // Not found below: rewind to the top and scan downward once more.
        scrollToTop(device)
        findSafeVisible(device, selector)?.let { return it }
        repeat(maxSwipes) {
            swipeDown(device)
            findSafeVisible(device, selector)?.let { return it }
        }
        val fallback = device.wait(Until.findObject(selector), 2_000L)
        assertNotNull("could not scroll to $label", fallback)
        return fallback!!
    }

    fun scrollToTop(
        device: UiDevice,
        swipes: Int = 8,
    ) {
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * 0.25f).toInt()
        val endY = (device.displayHeight * 0.85f).toInt()
        repeat(swipes) {
            device.swipe(x, startY, x, endY, 12)
            SystemClock.sleep(100)
        }
        SystemClock.sleep(200)
    }

    fun swipeDown(device: UiDevice) {
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * 0.78f).toInt()
        val endY = (device.displayHeight * 0.28f).toInt()
        device.swipe(x, startY, x, endY, 18)
        SystemClock.sleep(250)
    }

    fun clickText(
        device: UiDevice,
        text: String,
    ) {
        val obj = scrollToText(device, text)
        tapObject(device, obj)
    }

    fun clickTextContains(
        device: UiDevice,
        substring: String,
    ) {
        val obj = scrollToTextContains(device, substring)
        tapObject(device, obj)
    }

    fun clickDesc(
        device: UiDevice,
        description: String,
    ) {
        val obj = waitDesc(device, description)
        tapObject(device, obj)
    }

    fun tapObject(
        device: UiDevice,
        obj: UiObject2,
    ) {
        val bounds = obj.visibleBounds
        assertTrue("object has empty bounds: $bounds", bounds.width() > 0 && bounds.height() > 0)
        device.click(bounds.centerX(), bounds.centerY())
        SystemClock.sleep(500)
    }

    fun openPairing(device: UiDevice) {
        scrollToTop(device, swipes = 3)
        clickText(device, "Pairing")
        waitText(device, "Connect a car")
    }

    fun openCarDock(device: UiDevice) {
        scrollToTop(device, swipes = 3)
        clickText(device, "Car dock")
        waitText(device, "Car dock")
        waitAnyText(device, "Pin up to 5 apps to the car dock", "No car apps installed")
    }

    fun navigateUp(device: UiDevice) {
        clickDesc(device, "Back")
    }

    /**
     * Scrolls to [label] and verifies [expectedValue] is displayed for that row,
     * supporting both merged Compose semantics nodes (`"$label, $expectedValue"`)
     * and separate sibling Text nodes inside the same row container.
     */
    fun assertRowContains(
        device: UiDevice,
        label: String,
        expectedValue: String,
        maxSwipes: Int = 14,
    ) {
        scrollToTextContains(device, label, maxSwipes = maxSwipes)
        val deadline = SystemClock.uptimeMillis() + SHORT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            refreshAccessibilityCache()
            val exactNodes = device.findObjects(By.text(label))
            val labelNodes = exactNodes.ifEmpty { device.findObjects(By.textContains(label)) }
            val matched =
                labelNodes.any { node ->
                    if (node.text?.contains(expectedValue) == true) return@any true
                    val container = node.parent ?: return@any false
                    container.findObject(By.text(expectedValue)) != null ||
                        container.findObject(By.textContains(expectedValue)) != null
                }
            if (matched) return
            SystemClock.sleep(150)
        }
        throw AssertionError("row '$label' did not show expected value '$expectedValue'")
    }

    private fun findSafeVisible(
        device: UiDevice,
        selector: BySelector,
    ): UiObject2? {
        refreshAccessibilityCache()
        val marginTop = (device.displayHeight * 0.10f).toInt()
        val marginBottom = (device.displayHeight * 0.88f).toInt()
        val obj = device.findObject(selector) ?: return null
        val b = obj.visibleBounds
        if (b.height() <= 0 || b.width() <= 0) return null
        if (b.centerY() in marginTop..marginBottom) return obj
        // Nudge slightly so bottom-clipped items move cleanly into tap range.
        if (b.centerY() > marginBottom) {
            val x = device.displayWidth / 2
            device.swipe(x, (device.displayHeight * 0.65f).toInt(), x, (device.displayHeight * 0.40f).toInt(), 14)
            SystemClock.sleep(200)
            refreshAccessibilityCache()
            return device.findObject(selector)
        }
        return obj
    }
}
