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
 * Comprehensive effect e2e for Auto (phone-side only; car display needs DHU).
 *
 * PairingScreen has NO pairing-code field in src/main (verified: PairingScreen.kt
 * shows USB/wireless/transport/role cards only) — so the code-validation
 * journey from the brief maps to: assert no code field exists, and assert the
 * pairing-instructions effect (wireless search state change) instead.
 * Pinned apps: PinnedAppsScreen either shows the "No car apps installed"
 * empty state or toggleable rows whose "Pinned N" label is the effect.
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {
    @Test
    fun pairing_noCodeField_searchChangesWirelessState() {
        val device = launchApp()
        waitText(device, "Connection")
        clickText(device, "Pairing")
        waitText(device, "Connect a car")
        waitText(device, "USB cable")
        // Effect branch: there is no code field to type an invalid code into.
        val fields = device.findObjects(By.clazz("android.widget.EditText"))
        assertTrue(
            "pairing screen unexpectedly exposes a code/text field: ${fields.size}",
            fields.isEmpty(),
        )
        // Pairing-instructions effect: tapping Look for cars must change state
        // (searching + Stop, connected, or the permission-denied message).
        clickText(device, "Look for cars")
        val changed =
            waitAny(
                device,
                "Looking for cars…",
                "Stop",
                "Nearby devices permission required",
                "Car found — connecting…",
                "Connected wirelessly",
            )
        assertTrue(changed.isNotEmpty())
        assertEquals(packageName(device), device.currentPackageName)
    }

    @Test
    fun pinnedApps_pinToggleChangesPinnedLabelOrEmptyStateIsEffect() {
        val device = launchApp()
        waitText(device, "Connection")
        clickText(device, "Car dock")
        waitText(device, "Car dock")
        val empty = device.wait(Until.findObject(By.text("No car apps installed")), SHORT_MS)
        if (empty != null) {
            // Empty-state is the honest effect: no car apps, nothing pinned.
            assertNull(
                "empty pin picker must not claim a pinned app",
                device.findObject(By.textContains("Pinned 1")),
            )
            assertEquals(packageName(device), device.currentPackageName)
            return
        }
        // Rows present: pinning the first checkable row must surface "Pinned 1".
        val checkables = device.findObjects(By.checkable(true))
        assertTrue("pin picker rendered without empty state or checkable rows", checkables.isNotEmpty())
        val before = device.findObject(By.textContains("Pinned 1"))
        checkables.first().click()
        Thread.sleep(800)
        val after = device.wait(Until.findObject(By.textContains("Pinned 1")), TIMEOUT_MS)
        if (before == null) {
            assertNotNull("pinning a row did not produce the Pinned 1 effect", after)
            // Restore: unpin so later tests start from the same state.
            device.findObjects(By.checkable(true)).firstOrNull()?.click()
            Thread.sleep(500)
        } else {
            assertNotNull(after)
        }
        assertEquals(packageName(device), device.currentPackageName)
    }

    // --- helpers copied from CoreJourneyTest/FullE2eTest pattern ---

    private fun packageName(device: UiDevice): String =
        InstrumentationRegistry.getInstrumentation().targetContext.packageName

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
        assertNull(
            "permission gate showing",
            device.wait(Until.findObject(By.text(GATE)), GATE_MS),
        )
        return device
    }

    private fun waitText(
        device: UiDevice,
        text: String,
    ): UiObject2 {
        val o = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("never appeared: $text", o)
        return o!!
    }

    private fun waitAny(
        device: UiDevice,
        vararg texts: String,
    ): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) device.findObject(By.text(t))?.let { return t }
            Thread.sleep(250)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    private fun clickText(
        device: UiDevice,
        text: String,
    ) {
        val o = waitText(device, text)
        val b = o.visibleBounds
        device.click(b.centerX(), b.centerY())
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
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
        for (c in SPECIAL) {
            try {
                ua.executeShellCommand(c.format(pkg)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val SHORT_MS = 5_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        val SPECIAL =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
