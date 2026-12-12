package com.vayunmathur.share.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Share pick-files + empty-state e2e, complementing FullE2eTest /
 * ShareHomeTest (launch past the permission gate onto the send screen).
 *
 * Covered here, all through the real UI:
 * - Empty-state validation: with nothing picked and nobody nearby, the
 *   send screen says "No files selected" and "No devices found", the
 *   Pick files entry is present, and Scan toggles to Stop and back —
 *   the send path cannot be entered from this state (there is no
 *   tappable device row at all).
 * - Pick-files screen: tapping Pick files opens the system document
 *   picker (a foreign package surface); backing out returns to Share
 *   with the selection still empty (nothing was picked, nothing is
 *   staged for sending).
 * - Two-device transfer is PEER_REQUIRED (explicit): it needs a second
 *   device advertising the Nearby Share endpoint. That test only
 *   asserts the precondition honestly — in a single-device run it
 *   confirms no peer is present and skips the transfer itself by
 *   assumption rather than faking a send.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync
 * reflects on hidden InputManager APIs that no longer exist on current
 * releases. Text polling works for Compose screens alike.
 */
@RunWith(AndroidJUnit4::class)
class SharePickFilesE2eTest {

    @Test
    fun emptyState_noFilesNoDevices_scanToggles() {
        val device = launchShare()
        assertNotNull(
            "no-files empty state never appeared on the send screen",
            device.wait(Until.findObject(By.text(NO_FILES)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "pick-files entry missing from the send screen",
            device.wait(Until.findObject(By.text(PICK_FILES)), CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "send screen showed neither the no-devices state nor an active scan",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.text(NO_DEVICES)) != null ||
                    device.findObject(By.text(SCANNING)) != null ||
                    device.findObject(By.text(STOP)) != null
            },
        )
        // Scan is a real toggle: Scan -> Stop -> Scan, still with no device.
        val scan = device.findObject(By.text(SCAN))
        if (scan != null) {
            scan.click()
            assertTrue(
                "Scan did not toggle to its scanning/stop state",
                pollUntil(CONTENT_TIMEOUT_MS) {
                    device.findObject(By.text(STOP)) != null ||
                        device.findObject(By.text(SCANNING)) != null
                },
            )
            device.findObject(By.text(STOP))?.click()
            assertTrue(
                "Stop did not return the scan control to Scan",
                pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.text(SCAN)) != null },
            )
        }
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun pickFiles_opensSystemPicker_backReturnsWithEmptySelection() {
        val device = launchShare()
        assertNotNull(device.wait(Until.findObject(By.text(PICK_FILES)), CONTENT_TIMEOUT_MS))
        device.findObject(By.text(PICK_FILES))!!.click()
        // The document picker is a system surface: either it takes the
        // foreground (foreign package) or, on a build with no picker,
        // the app stays and reports that honestly in-app.
        assertTrue(
            "pick-files neither opened a picker nor reported it unavailable",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.currentPackageName != packageName() ||
                    device.findObject(By.text(NO_FILE_PICKER)) != null
            },
        )
        if (device.currentPackageName != packageName()) {
            device.pressBack()
            assertTrue(
                "send screen did not return after leaving the picker",
                pollUntil(CONTENT_TIMEOUT_MS) {
                    device.currentPackageName == packageName() &&
                        device.findObject(By.text(PICK_FILES)) != null
                },
            )
            // Nothing was picked in the picker, so nothing is staged.
            assertTrue(
                "selection was not empty after backing out of the picker",
                pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.text(NO_FILES)) != null },
            )
        }
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun twoDeviceTransfer_peerRequired_noPeerOnSingleDevice() {
        val device = launchShare()
        // PEER_REQUIRED (explicit): a real transfer needs a second device
        // receiving. Give discovery a window; a peer appearing here would
        // be a second device on this network, which a single-device run
        // must not pretend to have.
        val scan = device.findObject(By.text(SCAN))
        scan?.click()
        val peerAppeared = pollUntil(PEER_WINDOW_MS) {
            device.findObject(By.text(NO_DEVICES)) == null &&
                device.findObject(By.text(SCANNING)) == null &&
                device.findObject(By.text(NO_FILES)) != null
        }
        assumeTrue(
            "PEER_REQUIRED: a second nearby device is present; the single-device " +
                "empty-state precondition does not hold in this environment",
            !peerAppeared,
        )
        assertTrue(
            "with no peer nearby the send screen must keep its no-devices/scan state",
            device.findObject(By.text(NO_DEVICES)) != null ||
                device.findObject(By.text(SCANNING)) != null ||
                device.findObject(By.text(STOP)) != null,
        )
    }

    private fun packageName(): String =
        InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launchShare(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        grantAllRequestedPermissions(
            instrumentation.uiAutomation,
            targetContext.packageManager,
            targetContext.packageName,
        )
        val intent = targetContext.packageManager.getLaunchIntentForPackage(targetContext.packageName)
        assertNotNull("no launcher intent for ${targetContext.packageName}", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNotNull(
            "send screen never appeared; the app may have crashed or the permission gate blocked it",
            device.wait(Until.findObject(By.text(NEARBY_DEVICES)), CONTENT_TIMEOUT_MS),
        )
        return device
    }

    private fun pollUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + timeoutMs * NANOS_PER_MS
        while (System.nanoTime() < deadline) {
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        return condition()
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        packageName: String,
    ) {
        val info = try {
            packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $packageName not installed", e)
        }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (ignored: SecurityException) {
                // Not headlessly grantable; the content assertions report it.
            } catch (ignored: IOException) {
                // Shell pipe failed; the content assertions report it.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
                // Appop missing on this release; the gate assertion reports it.
            } catch (ignored: IOException) {
                // Shell pipe failed; the gate assertion reports it.
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 20_000L
        private const val PEER_WINDOW_MS = 8_000L
        private const val POLL_MS = 250L
        private const val NANOS_PER_MS = 1_000_000L

        private const val NEARBY_DEVICES = "Nearby devices"
        private const val NO_FILES = "No files selected"
        private const val PICK_FILES = "Pick files"
        private const val NO_DEVICES = "No devices found"
        private const val SCANNING = "Scanning…"
        private const val SCAN = "Scan"
        private const val STOP = "Stop"
        private const val NO_FILE_PICKER = "No file picker available"

        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
