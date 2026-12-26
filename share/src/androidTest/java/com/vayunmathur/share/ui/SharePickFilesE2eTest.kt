package com.vayunmathur.share.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Share pick-files and empty-state e2e, complementing [FullE2eTest] and
 * [ShareHomeTest] on the real launched `MainActivity`.
 *
 * Covered here:
 * - Empty-state and real Scan <-> Stop toggle in both directions (handles
 *   launch starting in active scanning mode via `Navigation`'s `startScan()`).
 * - Tapping `Pick files` opens the system document picker (or reports
 *   `No file picker available` on builds without DocumentsUI) and backing out
 *   returns with an unchanged empty selection.
 * - Honest single-device check that no external peer appears offline.
 */
@RunWith(AndroidJUnit4::class)
class SharePickFilesE2eTest {
    @Test
    fun emptyState_noFilesNoDevices_scanTogglesBothDirections() {
        val device = ShareE2eHarness.launchMainActivity()
        ShareE2eHarness.waitForText(device, ShareE2eHarness.NO_FILES_SELECTED)
        ShareE2eHarness.waitForText(device, ShareE2eHarness.PICK_FILES_LABEL)

        assertTrue(
            "send screen showed neither scanning/stop nor idle/scan state",
            ShareE2eHarness.pollUntil {
                device.findObject(By.text(ShareE2eHarness.STOP_LABEL)) != null ||
                    device.findObject(By.text(ShareE2eHarness.SCAN_LABEL)) != null
            },
        )

        // Navigation starts scanning immediately, so launch normally shows Stop.
        // Drive a full cycle regardless of starting state: -> idle (Scan + No devices found)
        // -> scanning (Stop + Scanning…) -> idle (Scan + No devices found).
        if (device.findObject(By.text(ShareE2eHarness.STOP_LABEL)) != null) {
            ShareE2eHarness.clickText(device, ShareE2eHarness.STOP_LABEL)
            ShareE2eHarness.waitForText(device, ShareE2eHarness.SCAN_LABEL)
            ShareE2eHarness.waitForText(device, ShareE2eHarness.NO_DEVICES_FOUND)
        }

        ShareE2eHarness.clickText(device, ShareE2eHarness.SCAN_LABEL)
        assertTrue(
            "Scan did not toggle to Stop/Scanning state",
            ShareE2eHarness.pollUntil {
                device.findObject(By.text(ShareE2eHarness.STOP_LABEL)) != null &&
                    (
                        device.findObject(By.text(ShareE2eHarness.SCANNING_LABEL)) != null ||
                            device.findObject(By.text(ShareE2eHarness.NO_DEVICES_FOUND)) == null
                    )
            },
        )

        ShareE2eHarness.clickText(device, ShareE2eHarness.STOP_LABEL)
        ShareE2eHarness.waitForText(device, ShareE2eHarness.SCAN_LABEL)
        ShareE2eHarness.waitForText(device, ShareE2eHarness.NO_DEVICES_FOUND)
        assertEquals(ShareE2eHarness.targetPackage(), device.currentPackageName)
    }

    @Test
    fun pickFiles_opensSystemPicker_backReturnsWithEmptySelection() {
        val device = ShareE2eHarness.launchMainActivity()
        val packageName = ShareE2eHarness.targetPackage()
        ShareE2eHarness.clickText(device, ShareE2eHarness.PICK_FILES_LABEL)

        // The document picker is a system surface: either it takes the
        // foreground (foreign package) or, on a build with no picker,
        // the app stays and reports that honestly in-app.
        assertTrue(
            "pick-files neither opened a picker nor reported it unavailable",
            ShareE2eHarness.pollUntil {
                device.currentPackageName != packageName ||
                    device.findObject(By.text(ShareE2eHarness.NO_FILE_PICKER)) != null
            },
        )
        if (device.currentPackageName != packageName) {
            device.pressBack()
            assertTrue(
                "send screen did not return after leaving the picker",
                ShareE2eHarness.pollUntil {
                    device.currentPackageName == packageName &&
                        device.findObject(By.text(ShareE2eHarness.PICK_FILES_LABEL)) != null
                },
            )
            ShareE2eHarness.waitForText(device, ShareE2eHarness.NO_FILES_SELECTED)
        }
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun twoDeviceTransfer_peerRequired_noPeerOnSingleDevice() {
        val device = ShareE2eHarness.launchMainActivity()
        if (device.findObject(By.text(ShareE2eHarness.SCAN_LABEL)) != null) {
            ShareE2eHarness.clickText(device, ShareE2eHarness.SCAN_LABEL)
        }
        val peerAppeared =
            ShareE2eHarness.pollUntil(PEER_WINDOW_MS) {
                device.findObject(By.text(ShareE2eHarness.NO_DEVICES_FOUND)) == null &&
                    device.findObject(By.text(ShareE2eHarness.SCANNING_LABEL)) == null &&
                    device.findObject(By.text(ShareE2eHarness.NO_FILES_SELECTED)) != null
            }
        assumeTrue(
            "PEER_REQUIRED: a second nearby device is present; the single-device " +
                "empty-state precondition does not hold in this environment",
            !peerAppeared,
        )
        assertTrue(
            "with no peer nearby the send screen must keep its no-devices/scan state",
            device.findObject(By.text(ShareE2eHarness.NO_DEVICES_FOUND)) != null ||
                device.findObject(By.text(ShareE2eHarness.SCANNING_LABEL)) != null ||
                device.findObject(By.text(ShareE2eHarness.STOP_LABEL)) != null,
        )
    }

    private companion object {
        const val PEER_WINDOW_MS = 3_000L
    }
}
