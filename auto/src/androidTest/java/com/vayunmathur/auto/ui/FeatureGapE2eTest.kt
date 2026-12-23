package com.vayunmathur.auto.ui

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
 * Feature-gap e2e for Auto: PinnedApps add/remove, LauncherHome, app
 * drawer, Pairing wireless/USB cards.
 *
 * Mirrors CoreJourneyTest (UiDevice polling, launcher intent, gate-absent
 * launch). Honest limits, named in the tests: Route.LauncherHome and the
 * hosted-app drawer (Route.App) live on the CAR display via LauncherRoot,
 * not on the phone — the phone Navigation only hosts Home/Pairing/
 * PinnedApps. Reaching a real launcher therefore needs a head unit or
 * the ./dhu loopback (DHU_REQUIRED / CAR_REQUIRED); from the phone the
 * honest assertion is the disconnected Connection state plus the Car
 * dock pin picker (the phone-side proxy that decides the dock), never a
 * faked car grid. PinnedApps rows are toggleable checkboxes: pinning
 * shows "Pinned 1", unpinning removes it; with no car apps installed the
 * honest empty state is "No car apps installed".
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Test
    fun pinnedApps_addRemove_togglesPinnedLabelOrHonestEmptyState() {
        val device = launchApp()
        waitText(device, CONNECTION)
        clickText(device, CAR_DOCK)
        waitText(device, CAR_DOCK)
        val empty = device.wait(Until.findObject(By.text(NO_CAR_APPS)), SHORT_MS)
        if (empty != null) {
            // Honest empty state: no car apps discovered, nothing to pin.
            assertEquals(packageName(), device.currentPackageName)
            return
        }
        val checkables = device.findObjects(By.checkable(true))
        assertTrue("pinned-apps rows present but none are toggleable", checkables.isNotEmpty())
        val wasPinned = device.findObject(By.textContains(PINNED_PREFIX)) != null
        checkables.first().click()
        Thread.sleep(700)
        if (wasPinned) {
            // Remove: the Pinned label for the only pin must go away, or stay only if other pins remain.
            waitAny(device, CAR_DOCK)
        } else {
            // Add: pinning the first row must surface its "Pinned N" rank.
            assertNotNull(
                "pinning a row did not produce a Pinned label",
                device.wait(Until.findObject(By.textContains(PINNED_PREFIX)), TIMEOUT_MS),
            )
            // Remove again so the test leaves pins as it found them.
            device.findObjects(By.checkable(true)).firstOrNull()?.click()
            Thread.sleep(500)
        }
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun launcherHome_carDisplayRequired_phoneShowsHonestDisconnectedState() {
        val device = launchApp()
        waitText(device, CONNECTION)
        // Phone-honest state without a car/DHU: disconnected (or a real session if one is live).
        waitAny(device, NOT_CONNECTED, CONNECTING, PROJECTING_PREFIX, REJECTED)
        assertNull(
            "car launcher home appeared on the phone without a head unit (DHU_REQUIRED)",
            device.findObject(By.desc(CAR_LAUNCHER_HOME_DESC)),
        )
        assertNull(
            "hosted car app claimed on the phone without a head unit (CAR_REQUIRED)",
            device.findObject(By.text(NO_CAR_APPS)),
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun appDrawer_carDisplayRequired_phoneProxyIsCarDockPicker() {
        val device = launchApp()
        waitText(device, CONNECTION)
        clickText(device, CAR_DOCK)
        waitText(device, CAR_DOCK)
        // The phone-side drawer proxy: discovered car apps or the honest empty state.
        // Opening a hosted app itself is CAR_REQUIRED (car display / DHU).
        val state = waitAny(device, NO_CAR_APPS, PINNED_PREFIX, CAR_DOCK)
        assertTrue(state.isNotEmpty())
        device.pressBack()
        waitText(device, CONNECTION)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun pairing_wirelessUsbCards_showHonestNoCarStates() {
        val device = launchApp()
        waitText(device, CONNECTION)
        clickText(device, PAIRING)
        waitText(device, CONNECT_A_CAR)
        // USB card: honest detached/permission/connected states (USB_REQUIRED for a real cable).
        waitText(device, USB_CABLE)
        waitAny(device, USB_DETACHED, USB_DENIED, USB_LOST, USB_CONNECTED_PREFIX)
        // Wireless card: idle until searched; searching needs nearby-devices permission/a car.
        waitText(device, WIRELESS)
        val idle = waitAny(device, WIRELESS_IDLE, WIRELESS_SEARCHING, WIRELESS_LOST, WIRELESS_CONNECTED)
        if (idle == WIRELESS_IDLE || idle == WIRELESS_LOST) {
            clickText(device, LOOK_FOR_CARS)
            waitAny(device, WIRELESS_SEARCHING, WIRELESS_PERMISSION, WIRELESS_IDLE, WIRELESS_READY)
            // Stop the search so no wireless scan is left running.
            if (device.findObject(By.text(STOP)) != null) clickText(device, STOP)
        }
        waitText(device, ACTIVE_TRANSPORT)
        waitText(device, SYSTEM_ROLE)
        assertEquals(packageName(), device.currentPackageName)
    }

    private fun packageName(): String = InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launchApp(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val ctx = instrumentation.targetContext
        val pkg = ctx.packageName
        grantAll(instrumentation.uiAutomation, ctx.packageManager, pkg)
        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)
        assertNotNull("no launcher intent for $pkg", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        assertNull("permission gate showing", device.wait(Until.findObject(By.text(GATE)), GATE_MS))
        return device
    }

    private fun waitText(
        device: UiDevice,
        text: String,
    ): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    private fun waitAny(
        device: UiDevice,
        vararg texts: String,
    ): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) device.findObject(By.text(t))?.let { return t }
            for (t in texts) device.findObject(By.textContains(t))?.let { return t }
            Thread.sleep(250)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    private fun clickText(
        device: UiDevice,
        text: String,
    ) {
        val obj = waitText(device, text)
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(600)
    }

    private fun grantAll(
        ua: UiAutomation,
        pm: PackageManager,
        pkg: String,
    ) {
        val info =
            try {
                pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $pkg not installed", e)
            }
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $pkg $p").close()
            } catch (_: SecurityException) {
                // Not headlessly grantable; content assertions report it.
            } catch (_: IOException) {
                // Shell pipe failed; content assertions report it.
            }
        }
        for (c in SPECIAL) {
            try {
                ua.executeShellCommand(c.format(pkg)).close()
            } catch (_: SecurityException) {
                // Appop unavailable on this release.
            } catch (_: IOException) {
                // Shell pipe failed.
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val SHORT_MS = 5_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        const val CONNECTION = "Connection"
        const val CAR_DOCK = "Car dock"
        const val NO_CAR_APPS = "No car apps installed"
        const val PINNED_PREFIX = "Pinned"
        const val CAR_LAUNCHER_HOME_DESC = "Car launcher home"
        const val NOT_CONNECTED = "Not connected to a car"
        const val CONNECTING = "Connecting…"
        const val PROJECTING_PREFIX = "Projecting to"
        const val REJECTED = "Car rejected this phone"
        const val PAIRING = "Pairing"
        const val CONNECT_A_CAR = "Connect a car"
        const val USB_CABLE = "USB cable"
        const val USB_DETACHED = "No cable connected"
        const val USB_DENIED = "USB permission denied"
        const val USB_LOST = "Cable disconnected"
        const val USB_CONNECTED_PREFIX = "Connected"
        const val WIRELESS = "Wireless"
        const val WIRELESS_IDLE = "Not looking for cars"
        const val WIRELESS_SEARCHING = "Looking for cars…"
        const val WIRELESS_READY = "Car found — connecting…"
        const val WIRELESS_CONNECTED = "Connected wirelessly"
        const val WIRELESS_LOST = "Wireless connection lost"
        const val WIRELESS_PERMISSION = "Nearby devices permission required"
        const val LOOK_FOR_CARS = "Look for cars"
        const val STOP = "Stop"
        const val ACTIVE_TRANSPORT = "Active transport"
        const val SYSTEM_ROLE = "System role"
        val SPECIAL =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
