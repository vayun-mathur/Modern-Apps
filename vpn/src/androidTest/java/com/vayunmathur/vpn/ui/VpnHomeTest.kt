package com.vayunmathur.vpn.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * Home journey: launches VPN directly onto the Tunnels tab, switches to Logging,
 * returns to Tunnels, and asserts the app stays in front with no crash.
 */
@RunWith(AndroidJUnit4::class)
class VpnHomeTest {
    @Test
    fun launch_showsTunnelsAndSwitchesToLogging() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName

        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)

        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)

        assertNull(
            "unexpected permission gate showing on VPN launch",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "VPN top bar title never appeared",
            device.wait(Until.findObject(By.text(VPN_TITLE)), CONTENT_TIMEOUT_MS),
        )
        val loggingTab = device.wait(Until.findObject(By.text(LOGGING_TAB)), CONTENT_TIMEOUT_MS)
        assertNotNull("Logging tab never appeared", loggingTab)
        loggingTab!!.click()
        assertNotNull(
            "Top apps leaderboard never appeared on Logging tab",
            device.wait(Until.findObject(By.text(TOP_APPS)), CONTENT_TIMEOUT_MS),
        )
        val tunnelsTab = device.wait(Until.findObject(By.text(TUNNELS_TAB)), CONTENT_TIMEOUT_MS)
        assertNotNull("Tunnels tab never appeared", tunnelsTab)
        tunnelsTab!!.click()
        assertNotNull(
            "VPN top bar never returned on Tunnels tab",
            device.wait(Until.findObject(By.text(VPN_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        packageName: String,
    ) {
        val info =
            try {
                packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val GATE_TIMEOUT_MS = 3_000L
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private const val VPN_TITLE = "VPN"
        private const val TUNNELS_TAB = "Tunnels"
        private const val LOGGING_TAB = "Logging"
        private const val TOP_APPS = "Top apps"
        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
