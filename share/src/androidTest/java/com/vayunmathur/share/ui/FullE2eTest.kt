package com.vayunmathur.share.ui

import androidx.core.content.pm.ShortcutManagerCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.share.platform.ShareShortcuts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full e2e launch smoke test: grants every requested permission, launches
 * `MainActivity` past `AppPermissionsGate` and `Route.Loading`, and asserts
 * the `Route.Share` send screen and Direct Share shortcut are live.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    @Test
    fun launch_grantsPermissions_showsSendScreen() {
        val device = ShareE2eHarness.launchMainActivity()
        val targetContext = ShareE2eHarness.instrumentation().targetContext

        ShareE2eHarness.waitForText(device, ShareE2eHarness.APP_TITLE)
        ShareE2eHarness.waitForText(device, ShareE2eHarness.NEARBY_DEVICES_TITLE)
        ShareE2eHarness.waitForText(device, ShareE2eHarness.NO_FILES_SELECTED)
        ShareE2eHarness.waitForText(device, ShareE2eHarness.PICK_FILES_LABEL)

        val shortcuts = ShortcutManagerCompat.getDynamicShortcuts(targetContext)
        assertTrue(
            "Direct Share shortcut ${ShareShortcuts.SHORTCUT_ID} was not published on launch",
            shortcuts.any { it.id == ShareShortcuts.SHORTCUT_ID },
        )
        assertEquals(targetContext.packageName, device.currentPackageName)
    }
}
