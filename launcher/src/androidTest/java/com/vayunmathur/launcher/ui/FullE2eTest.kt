package com.vayunmathur.launcher.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full E2E test: launches the app, grants every requested permission, and
 * asserts it lands on real content rather than sitting on a permission screen.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    @Test
    fun launch_grantsPermissions_showsDrawerSearch() {
        val device = LauncherE2eHarness.device()
        val packageName = LauncherE2eHarness.pkg()

        LauncherE2eHarness.launchHome(device)

        // Past the permission screen: the gate wall never appears (launcher has none).
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(
                Until.findObject(By.text(LauncherE2eHarness.PERMISSION_GATE_TITLE)),
                LauncherE2eHarness.QUICK_TIMEOUT_MS,
            ),
        )

        // Swipe the drawer open and assert its search field is visible.
        assertTrue(
            "launcher drawer never appeared; the app may have crashed on launch",
            LauncherE2eHarness.openDrawerBySwipe(device),
        )
        assertNotNull(
            "launcher drawer search placeholder never appeared",
            LauncherE2eHarness.waitText(device, LauncherE2eHarness.SEARCH_PLACEHOLDER),
        )

        // Still alive in front: the process did not crash after painting content.
        assertEquals(packageName, device.currentPackageName)
    }
}
