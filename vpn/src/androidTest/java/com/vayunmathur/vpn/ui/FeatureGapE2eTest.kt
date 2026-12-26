package com.vayunmathur.vpn.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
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
 * Feature-gap e2e for VPN: import cancel, bypass list toggle, empty geo state,
 * logging leaderboards, tunnels overflow menu, and delete-all-logs dialog.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Test
    fun detailTunnelAdd_invalidFileViaPickerCancel_listStaysEmpty() {
        clearAllConfigs()
        val device = launchApp()
        waitText(device, NO_TUNNELS)
        waitText(device, IMPORT_HINT)
        clickText(device, IMPORT_CONFIG)
        Thread.sleep(1_200)
        device.pressBack()
        Thread.sleep(800)
        assertNotNull(
            "tunnel list must stay empty after a cancelled picker",
            device.wait(Until.findObject(By.text(NO_TUNNELS)), TIMEOUT_MS),
        )
        assertNull(
            "a tunnel detail appeared after a cancelled import",
            device.findObject(By.textContains(TUNNEL_PREFIX)),
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun bypassList_addApp_togglesBypassOrHonestEmptyState() {
        val device = launchApp()
        openBypassList(device)
        waitText(device, BYPASS_TITLE)
        val state = waitAny(device, BYPASS_FILTER_ALL, BYPASS_NO_APPS)
        if (state == BYPASS_NO_APPS) {
            return
        }
        val switches = findAppBypassSwitches(device)
        if (switches.isEmpty()) {
            waitAny(device, BYPASS_NO_APPS, BYPASS_NO_BYPASSED)
            return
        }
        val first = switches.first()
        val wasChecked = first.isChecked
        first.click()
        val toggled =
            waitUntil {
                findAppBypassSwitches(device).firstOrNull()?.isChecked == !wasChecked
            }
        assertTrue("bypass toggle did not change state", toggled)
        findAppBypassSwitches(device).first().click()
        val restored =
            waitUntil {
                findAppBypassSwitches(device).firstOrNull()?.isChecked == wasChecked
            }
        assertTrue("bypass toggle did not restore state", restored)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun geoPicker_emptyTunnels_hidesBrowseByLocation() {
        clearAllConfigs()
        val device = launchApp()
        waitText(device, NO_TUNNELS)
        assertNull(
            "geo entry appeared with no tunnels imported",
            device.findObject(By.text(BROWSE_LOCATION)),
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun loggingPages_topAppsMostVisitedTopDomains_showHonestEmptyStates() {
        clearAllLogs()
        val device = launchApp()
        clickText(device, LOGGING_TAB)
        waitText(device, TOP_APPS)
        waitText(device, NO_TRAFFIC)
        clickText(device, MOST_VISITED)
        waitText(device, NO_DOMAINS)
        clickText(device, TOP_DOMAINS)
        waitText(device, NO_DOMAINS)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun tunnelsOverflowMenu_showsBypassAndAlwaysOnActions() {
        val device = launchApp()
        val overflow = device.wait(Until.findObject(By.desc(OVERFLOW_DESC)), TIMEOUT_MS)
        assertNotNull("overflow menu button never appeared", overflow)
        overflow!!.click()
        waitText(device, ALWAYS_ON)
        waitText(device, BYPASS_LIST)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun deleteAllLogsDialog_showsConfirmAndCancelReturnsToLogging() {
        val device = launchApp()
        clickText(device, LOGGING_TAB)
        waitText(device, TOP_APPS)
        val deleteAction = device.wait(Until.findObject(By.desc(DELETE_ALL_DESC)), TIMEOUT_MS)
        assertNotNull("Delete all logs action never appeared on Logging top bar", deleteAction)
        deleteAction!!.click()
        Thread.sleep(600)
        waitText(device, DELETE_ALL_TITLE)
        waitText(device, DELETE_ALL_BODY)
        clickText(device, CANCEL)
        waitAny(device, NO_TRAFFIC, TOP_APPS, NO_DOMAINS)
        assertEquals(packageName(), device.currentPackageName)
    }

    private fun openBypassList(device: UiDevice) {
        val overflow = device.wait(Until.findObject(By.desc(OVERFLOW_DESC)), TIMEOUT_MS)
        assertNotNull("overflow menu button never appeared", overflow)
        overflow!!.click()
        waitText(device, BYPASS_LIST)
        clickText(device, BYPASS_LIST)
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

    private fun findAppBypassSwitches(device: UiDevice): List<UiObject2> {
        clearAccessibilityCache()
        val bySwitch = device.findObjects(By.clazz(SWITCH_CLASS).checkable(true)).orEmpty()
        if (bySwitch.isNotEmpty()) return bySwitch.sortedBy { it.visibleBounds.top }
        val filterBottom =
            listOfNotNull(
                device.findObject(By.text(BYPASS_FILTER_ALL)),
                device.findObject(By.text(BYPASS_FILTER_BYPASSED)),
            ).maxOfOrNull { it.visibleBounds.bottom } ?: 0
        return device
            .findObjects(By.checkable(true))
            .orEmpty()
            .filter { it.visibleBounds.top >= filterBottom }
            .sortedBy { it.visibleBounds.top }
    }

    private fun waitUntil(
        timeoutMs: Long = TIMEOUT_MS,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            clearAccessibilityCache()
            if (condition()) return true
            Thread.sleep(200)
        }
        clearAccessibilityCache()
        return condition()
    }

    private fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
        }
    }

    private fun waitText(
        device: UiDevice,
        text: String,
    ): UiObject2 {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(By.text(text))?.let { return it }
            Thread.sleep(200)
        }
        val obj = device.wait(Until.findObject(By.text(text)), 500)
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    private fun waitAny(
        device: UiDevice,
        vararg texts: String,
    ): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            clearAccessibilityCache()
            for (t in texts) device.findObject(By.text(t))?.let { return t }
            Thread.sleep(250)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    private fun clickText(
        device: UiDevice,
        text: String,
    ) {
        val obj = waitText(device, text)
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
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
        const val NO_TUNNELS = "No tunnels yet"
        const val IMPORT_HINT = "Import a .conf or .mavpn file"
        const val IMPORT_CONFIG = "Import config"
        const val TUNNEL_PREFIX = "Tunnel —"
        const val BROWSE_LOCATION = "Browse by location"
        const val BYPASS_TITLE = "Apps that bypass the VPN"
        const val BYPASS_LIST = "Bypass list"
        const val BYPASS_NO_APPS = "No apps found"
        const val BYPASS_NO_BYPASSED = "No apps bypassing VPN"
        const val BYPASS_FILTER_ALL = "All"
        const val BYPASS_FILTER_BYPASSED = "Bypassed"
        const val SWITCH_CLASS = "android.widget.Switch"
        const val LOGGING_TAB = "Logging"
        const val TOP_APPS = "Top apps"
        const val MOST_VISITED = "Most visited"
        const val TOP_DOMAINS = "Top domains"
        const val NO_TRAFFIC = "No traffic yet"
        const val NO_DOMAINS = "No domains yet"
        const val OVERFLOW_DESC = "More"
        const val ALWAYS_ON = "Always-On VPN"
        const val DELETE_ALL_DESC = "Delete all logs"
        const val DELETE_ALL_TITLE = "Delete all logs?"
        const val DELETE_ALL_BODY = "Permanently delete all connection logs."
        const val CANCEL = "Cancel"
        val SPECIAL =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
