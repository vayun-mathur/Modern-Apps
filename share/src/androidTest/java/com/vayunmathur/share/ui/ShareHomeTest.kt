package com.vayunmathur.share.ui

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.share.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Share home journey: grants the nearby-share permission batch, launches past
 * `AppPermissionsGate` and `Route.Loading`, and asserts the `Route.Share` send
 * screen chrome, active initial scan state, and recreation stability.
 */
@RunWith(AndroidJUnit4::class)
class ShareHomeTest {
    @Test
    fun launch_grantsPermissions_showsSendScreen() {
        val device = ShareE2eHarness.launchMainActivity()

        ShareE2eHarness.waitForText(device, ShareE2eHarness.APP_TITLE)
        ShareE2eHarness.waitForText(device, ShareE2eHarness.NEARBY_DEVICES_TITLE)
        ShareE2eHarness.waitForText(device, ShareE2eHarness.NO_FILES_SELECTED)
        ShareE2eHarness.waitForText(device, ShareE2eHarness.PICK_FILES_LABEL)

        // DisposableEffect in Navigation calls startScan() on entry, so the send screen
        // enters scanning mode (or settles to no devices if discovery stops immediately).
        assertTrue(
            "expected scanning/stop or no-devices state on send screen",
            ShareE2eHarness.pollUntil {
                device.findObject(
                    androidx.test.uiautomator.By
                        .text(ShareE2eHarness.STOP_LABEL),
                ) != null ||
                    device.findObject(
                        androidx.test.uiautomator.By
                            .text(ShareE2eHarness.SCANNING_LABEL),
                    ) != null ||
                    device.findObject(
                        androidx.test.uiautomator.By
                            .text(ShareE2eHarness.NO_DEVICES_FOUND),
                    ) != null
            },
        )
        assertNull(
            "Clear button must not appear when no files are selected",
            device.findObject(
                androidx.test.uiautomator.By
                    .text(ShareE2eHarness.CLEAR_LABEL),
            ),
        )
        assertEquals(ShareE2eHarness.targetPackage(), device.currentPackageName)
    }

    @Test
    fun mainActivity_recreateKeepsSendScreenResponsive() {
        ShareE2eHarness.grantAllRequestedPermissions()
        val context = ShareE2eHarness.instrumentation().targetContext
        val device = ShareE2eHarness.device()
        val intent =
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            ShareE2eHarness.waitForText(device, ShareE2eHarness.NEARBY_DEVICES_TITLE)
            ShareE2eHarness.waitForText(device, ShareE2eHarness.PICK_FILES_LABEL)

            scenario.recreate()

            ShareE2eHarness.waitForText(device, ShareE2eHarness.NEARBY_DEVICES_TITLE)
            ShareE2eHarness.waitForText(device, ShareE2eHarness.NO_FILES_SELECTED)
            ShareE2eHarness.waitForText(device, ShareE2eHarness.PICK_FILES_LABEL)
            assertEquals(context.packageName, device.currentPackageName)
        }
    }
}
