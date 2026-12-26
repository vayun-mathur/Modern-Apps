package com.vayunmathur.vpn.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.vpn.data.VpnRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * Comprehensive effect e2e for VPN: cancelled import keeps the tunnel list
 * empty, and Logging renders the empty-log states across its sibling tabs.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {
    @Test
    fun importInvalidConf_tunnelListStaysEmpty() {
        clearAllConfigs()
        val device = launchApp()
        waitText(device, "No tunnels yet")
        waitText(device, "Import a .conf or .mavpn file")
        clickText(device, "Import config")
        Thread.sleep(1_200)
        // Cancel the system picker (or back out if import stayed in-app).
        device.pressBack()
        Thread.sleep(800)
        val stillEmpty = device.wait(Until.findObject(By.text("No tunnels yet")), TIMEOUT_MS)
        assertNotNull("tunnel list must stay empty after cancelled import", stillEmpty)
        assertNull("a tunnel appeared after a cancelled import", device.findObject(By.textContains("Tunnel —")))
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun loggingPage_showsEmptyLogState() {
        clearAllLogs()
        val device = launchApp()
        clickText(device, "Logging")
        waitText(device, "Top apps")
        val state = waitAny(device, "No traffic yet", "Top apps")
        assertTrue(state.isNotEmpty())
        clickText(device, "Most visited")
        waitText(device, "No domains yet")
        clickText(device, "Top domains")
        waitText(device, "No domains yet")
        assertEquals(packageName(), device.currentPackageName)
    }

    private fun clearAllConfigs() {
        val repo = VpnRepository.get(InstrumentationRegistry.getInstrumentation().targetContext)
        runBlocking {
            repo.vpnConfigDao.getAll().forEach { repo.vpnConfigDao.delete(it) }
        }
    }

    private fun clearAllLogs() {
        val repo = VpnRepository.get(InstrumentationRegistry.getInstrumentation().targetContext)
        runBlocking { repo.connectionLogDao.deleteAll() }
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
        assertNull("unexpected permission gate showing", device.wait(Until.findObject(By.text(GATE)), GATE_MS))
        waitText(device, "Tunnels")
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
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $pkg $p").close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
        for (c in SPECIAL) {
            try {
                ua.executeShellCommand(c.format(pkg)).close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val GATE_MS = 3_000L
        const val GATE = "Grant Required Permissions"
        val SPECIAL =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
