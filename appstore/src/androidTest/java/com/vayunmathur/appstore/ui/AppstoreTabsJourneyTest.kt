package com.vayunmathur.appstore.ui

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
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Journey over every bottom tab, asserting tab-specific content (not just
 * the tab label, which is static chrome): Updates shows its check cadence,
 * Library shows its installed-apps surface, Sources lists the real sources.
 * Also toggles a source off and back on and asserts the state survives
 * leaving and returning to the tab.
 */
@RunWith(AndroidJUnit4::class)
class AppstoreTabsJourneyTest {

    @Test
    fun tabs_eachTabShowsItsOwnContent() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNotNull(device.wait(Until.findObject(By.text("Home")), TIMEOUT))

        openTab(device, "Updates")
        assertNotNull(
            "Updates tab never showed its own content",
            device.wait(Until.findObject(By.textContains("Checks every 12 hours")), TIMEOUT),
        )
        openTab(device, "Library")
        assertNotNull(
            "Library tab never showed its installed-apps surface",
            device.wait(Until.findObject(By.textContains("Installed apps")), TIMEOUT),
        )
        openTab(device, "Sources")
        assertNotNull(
            "Sources tab never listed F-Droid",
            device.wait(Until.findObject(By.text("F-Droid")), TIMEOUT),
        )
        assertNotNull(
            "Sources tab never listed Accrescent",
            device.wait(Until.findObject(By.textContains("Accrescent")), TIMEOUT),
        )
        openTab(device, "Search")
        assertNotNull(
            "Search tab never showed its field",
            device.wait(Until.findObjects(By.clazz("android.widget.EditText")), TIMEOUT),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun sources_toggleSource_persistsAcrossTabs() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull(intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNotNull(device.wait(Until.findObject(By.text("Home")), TIMEOUT))
        openTab(device, "Sources")
        val row = device.wait(Until.findObject(By.text("F-Droid")), TIMEOUT)
        assertNotNull("F-Droid source row missing", row)
        // The row's switch is the checkable element in the same row bounds.
        val switchesBefore = device.findObjects(By.checkable(true))
        val rowSwitch = switchesBefore.firstOrNull { kotlin.math.abs(it.visibleBounds.centerY() - row!!.visibleBounds.centerY()) < 80 }
        assertNotNull("no switch found on the F-Droid row", rowSwitch)
        val wasChecked = rowSwitch!!.isChecked
        rowSwitch.click()
        openTab(device, "Home")
        openTab(device, "Sources")
        val rowAfter = device.wait(Until.findObject(By.text("F-Droid")), TIMEOUT)
        assertNotNull(rowAfter)
        val switchesAfter = device.findObjects(By.checkable(true))
        val switchAfter = switchesAfter.firstOrNull { kotlin.math.abs(it.visibleBounds.centerY() - rowAfter!!.visibleBounds.centerY()) < 80 }
        assertNotNull(switchAfter)
        assertEquals("source toggle must persist across tabs", !wasChecked, switchAfter!!.isChecked)
        // Restore the user's original state.
        switchAfter.click()
    }

    private fun openTab(device: UiDevice, label: String) {
        val tab = device.wait(Until.findObject(By.text(label)), TIMEOUT)
        assertNotNull("tab $label never appeared", tab)
        tab!!.click()
    }

    private fun grantAll(uiAutomation: UiAutomation, pm: PackageManager, pkg: String) {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $pkg $permission").close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        const val TIMEOUT = 15_000L
    }
}
