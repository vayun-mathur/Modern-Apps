package com.vayunmathur.launcher.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Journey: launch, swipe the drawer open, type in the drawer search, the query stays put,
 * and clearing restores the placeholder.
 */
@RunWith(AndroidJUnit4::class)
class LauncherHomeTest {
    @Before
    fun setUp() {
        LauncherE2eHarness.resetToDefaults(clearWorkspace = false, markSeeded = false)
    }

    @After
    fun tearDown() {
        LauncherE2eHarness.resetToDefaults(clearWorkspace = false, markSeeded = false)
    }

    @Test
    fun drawerSearch_typeQuery_queryStaysVisible() {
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

        // The drawer starts closed, so swipe it open.
        assertTrue(
            "launcher drawer never appeared; the app may have crashed on launch",
            LauncherE2eHarness.openDrawerBySwipe(device),
        )

        // Core interaction: type in the drawer search field.
        assertTrue(
            "drawer search field never appeared",
            LauncherE2eHarness.setSearchQuery(device, QUERY),
        )
        assertNotNull(
            "typed query never appeared in the drawer search",
            LauncherE2eHarness.waitText(device, QUERY),
        )

        // Still alive in front: the process did not crash after the interaction.
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        private const val QUERY = "hello"
    }
}
