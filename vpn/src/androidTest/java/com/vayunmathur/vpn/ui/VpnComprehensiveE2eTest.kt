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
import com.vayunmathur.vpn.data.ConnectionLogEntity
import com.vayunmathur.vpn.data.VpnConfigEntity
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
 * Comprehensive E2E coverage for VPN across every user action and app state:
 * - Tab switching & top-bar alignment (`VpnTabs` Tunnels + Logging top bar &
 *   sibling leaderboard tabs with no excessive top spacing)
 * - Seeded WireGuard profiles: tunnel list cards, detail screen, Export/Hide
 *   `.conf` toggle, delete tunnel from list & Room verification
 * - `.mavpn` bundle GeoPicker drill-down: country -> city -> server + search
 *   no-match empty state
 * - Seeded connection logs across Top apps / Most visited / Top domains +
 *   `DeleteAllLogsDialog` Cancel (preserves logs) and Delete (wipes UI & Room)
 * - Overflow menu settings (`Bypass list`, `Always-On VPN`) + `BypassListPage`
 *   All/Bypassed filter chips, empty bypassed state, and toggle persistence
 */
@RunWith(AndroidJUnit4::class)
class VpnComprehensiveE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @Test
    fun vpnTabs_topBarAlignmentAndNoExcessiveSpacing() {
        val device = launchApp()

        // Tunnels tab: VPN title and More overflow sit cleanly aligned near the top.
        val vpnTitle = waitText(device, "VPN")
        val overflow = waitDesc(device, "More")
        assertTrue(
            "VPN top bar has excessive top spacing: top=${vpnTitle.visibleBounds.top}, h=${device.displayHeight}",
            vpnTitle.visibleBounds.top < (device.displayHeight * 0.22).toInt(),
        )
        assertTrue(
            "VPN title and More action are misaligned vertically",
            kotlin.math.abs(vpnTitle.visibleBounds.centerY() - overflow.visibleBounds.centerY()) < 90,
        )

        // Logging tab: Logging title and Delete all logs sit on the same top bar,
        // and the three sibling leaderboard tabs sit directly beneath it.
        clickText(device, "Logging")
        val loggingTitle = findTopBarTitle(device, "Logging")
        val deleteBtn = waitDesc(device, "Delete all logs")
        val topAppsTab = waitText(device, "Top apps")
        waitText(device, "Most visited")
        waitText(device, "Top domains")
        assertTrue(
            "Logging top bar has excessive top spacing: top=${loggingTitle.visibleBounds.top}",
            loggingTitle.visibleBounds.top < (device.displayHeight * 0.22).toInt(),
        )
        assertTrue(
            "Logging title and Delete all logs icon are misaligned vertically",
            kotlin.math.abs(loggingTitle.visibleBounds.centerY() - deleteBtn.visibleBounds.centerY()) < 90,
        )
        assertTrue(
            "Logging sibling tabs have excessive gap below top bar: tabsTop=${topAppsTab.visibleBounds.top}",
            topAppsTab.visibleBounds.top >= loggingTitle.visibleBounds.bottom - 10 &&
                topAppsTab.visibleBounds.top < (device.displayHeight * 0.35).toInt(),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun seededConfigs_detailExportConfDeleteAndGeoPickerDrillDown() {
        val repo = VpnRepository.get(targetContext)
        val homeId: Long
        val geoId: Long
        runBlocking {
            repo.vpnConfigDao.getAll().forEach { repo.vpnConfigDao.delete(it) }
            homeId =
                repo.vpnConfigDao.upsert(
                    VpnConfigEntity(
                        name = HOME_TUNNEL_NAME,
                        privateKey = "E2EPrivateKeyAAAAAAAAAAAAAAAAAAAAAAAAAAAAB=",
                        publicKey = "E2EPublicKeyAAAAAAAAAAAAAAAAAAAAAAAAAAAAAB=",
                        address = "10.0.0.2/32",
                        dns = "1.1.1.1",
                        mtu = 1420,
                        peerPublicKey = "E2EPeerPubKeyAAAAAAAAAAAAAAAAAAAAAAAAAAAAB=",
                        peerAllowedIPs = "0.0.0.0/0, ::/0",
                        peerEndpoint = "home.e2e.invalid:51820",
                        peerKeepalive = 25,
                        lastUsed = FIXED_TS + 1_000L,
                    ),
                )
            geoId =
                repo.vpnConfigDao.upsert(
                    VpnConfigEntity(
                        name = GEO_TUNNEL_NAME,
                        privateKey = "E2EGeoPrivKeyAAAAAAAAAAAAAAAAAAAAAAAAAAAAB=",
                        publicKey = "E2EGeoPubKeyAAAAAAAAAAAAAAAAAAAAAAAAAAAAAB=",
                        address = "10.1.0.2/32",
                        dns = "9.9.9.9",
                        mtu = 1420,
                        peerPublicKey = "E2EGeoPeerKeyAAAAAAAAAAAAAAAAAAAAAAAAAAAAB=",
                        peerAllowedIPs = "0.0.0.0/0, ::/0",
                        peerEndpoint = "ch.e2e.invalid:51820",
                        peerKeepalive = 25,
                        lastUsed = FIXED_TS,
                        provider = "E2E VPN",
                        countryCode = "CH",
                        city = "Zurich",
                        bundleId = "e2e-bundle-1",
                        bundleServerId = "ch-zrh-1",
                    ),
                )
        }
        try {
            val device = launchApp()

            // Both seeded configs and Browse by location render on Tunnels.
            waitText(device, "Browse by location")
            waitText(device, HOME_TUNNEL_NAME)
            waitText(device, "home.e2e.invalid:51820")
            waitText(device, "Address: 10.0.0.2/32")
            waitText(device, "Connect")

            // Open ConfigDetailPage -> verify sections & Export / Hide .conf toggle.
            clickText(device, HOME_TUNNEL_NAME)
            waitText(device, "Tunnel — $HOME_TUNNEL_NAME")
            waitText(device, "Interface")
            waitText(device, "Peer")
            waitText(device, "Keys")
            waitText(device, "DNS: 1.1.1.1")
            clickText(device, "Export as .conf")
            waitText(device, "Hide exported .conf")
            waitTextContains(device, "[Interface]")
            clickText(device, "Hide exported .conf")
            waitText(device, "Export as .conf")

            // Back to Tunnels -> delete E2E Home Tunnel and verify removal in UI + Room.
            device.pressBack()
            waitText(device, HOME_TUNNEL_NAME)
            val deleteHome = waitDesc(device, "Delete $HOME_TUNNEL_NAME")
            deleteHome.click()
            Thread.sleep(SETTLE_MS)
            assertTrue(
                "deleted tunnel still visible on Tunnels",
                device.wait(Until.gone(By.text(HOME_TUNNEL_NAME)), TIMEOUT_MS),
            )
            assertNull("deleted tunnel still in Room", runBlocking { repo.vpnConfigDao.getById(homeId) })

            // Open GeoPicker -> verify search no-match, country -> city -> server drill-down.
            clickText(device, "Browse by location")
            waitTextContains(device, "Switzerland")
            val searchField = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT_MS)
            assertNotNull("GeoPicker search field missing", searchField)
            searchField!!.click()
            searchField.setText("ZzzNoGeoMatch")
            waitText(device, "No matching servers")
            searchField.setText("")
            Thread.sleep(SETTLE_MS)
            clickTextContains(device, "Switzerland")
            waitText(device, "Zurich")
            clickText(device, "Zurich")
            waitText(device, GEO_TUNNEL_NAME)
            waitText(device, "Connect")
            assertEquals(packageName, device.currentPackageName)
        } finally {
            runBlocking {
                repo.vpnConfigDao.getById(homeId)?.let { repo.vpnConfigDao.delete(it) }
                repo.vpnConfigDao.getById(geoId)?.let { repo.vpnConfigDao.delete(it) }
            }
        }
    }

    @Test
    fun seededLogs_leaderboardsAndDeleteAllLogsCancelThenConfirm() {
        val repo = VpnRepository.get(targetContext)
        runBlocking {
            repo.connectionLogDao.deleteAll()
            repo.connectionLogDao.upsertAll(
                listOf(
                    ConnectionLogEntity(
                        timestampStart = FIXED_TS,
                        timestampLast = FIXED_TS + 5_000L,
                        uid = 10999,
                        packageName = "com.example.e2ebrowser",
                        appLabel = LOG_APP_LABEL,
                        protocol = "TCP",
                        localIp = "10.0.0.2",
                        localPort = 44123,
                        remoteIp = "198.51.100.10",
                        remotePort = 443,
                        domain = LOG_DOMAIN,
                        txBytes = 4096L,
                        rxBytes = 8192L,
                        requestCount = 7L,
                    ),
                ),
            )
        }
        try {
            val device = launchApp()
            clickText(device, "Logging")

            // Seeded traffic renders across all 3 sibling leaderboards.
            waitText(device, "Top apps")
            waitText(device, LOG_APP_LABEL)
            clickText(device, "Most visited")
            waitText(device, LOG_DOMAIN)
            clickText(device, "Top domains")
            waitText(device, LOG_DOMAIN)

            // DeleteAllLogsDialog: Cancel keeps the seeded logs intact.
            waitDesc(device, "Delete all logs").click()
            waitText(device, "Delete all logs?")
            waitText(device, "Permanently delete all connection logs.")
            clickText(device, "Cancel")
            waitText(device, LOG_DOMAIN)

            // DeleteAllLogsDialog: Confirm deletes all rows in UI and Room.
            waitDesc(device, "Delete all logs").click()
            waitText(device, "Delete all logs?")
            clickText(device, "Delete")
            waitText(device, "No domains yet")
            clickText(device, "Top apps")
            waitText(device, "No traffic yet")
            assertEquals(packageName, device.currentPackageName)
        } finally {
            runBlocking { repo.connectionLogDao.deleteAll() }
        }
    }

    @Test
    fun bypassList_filterChipsAndTogglePersistence() {
        val device = launchApp()
        waitDesc(device, "More").click()
        waitText(device, "Always-On VPN")
        clickText(device, "Bypass list")
        waitText(device, "Apps that bypass the VPN")
        waitText(device, "All")
        waitText(device, "Bypassed")

        val switches = findAppBypassSwitches(device)
        if (switches.isNotEmpty()) {
            val first = switches.first()
            val initiallyChecked = first.isChecked
            if (!initiallyChecked) {
                // Toggle on, switch to Bypassed filter to verify the app appears, then restore.
                first.click()
                assertTrue(
                    "Bypass switch should toggle on",
                    waitUntil { findAppBypassSwitches(device).firstOrNull()?.isChecked == true },
                )
                clickText(device, "Bypassed")
                assertTrue(
                    "Bypassed filter should list the toggled app",
                    waitUntil { findAppBypassSwitches(device).any { it.isChecked } },
                )
                findAppBypassSwitches(device).first().click()
                waitText(device, "No apps bypassing VPN")
                clickText(device, "All")
            } else {
                clickText(device, "Bypassed")
                assertTrue(
                    "Bypassed filter should list already-bypassed app",
                    waitUntil { findAppBypassSwitches(device).isNotEmpty() },
                )
                clickText(device, "All")
            }
        }
        assertEquals(packageName, device.currentPackageName)
    }

    // -- Helpers -------------------------------------------------------------

    private fun launchApp(): UiDevice {
        val ctx = targetContext
        grantAll(instrumentation.uiAutomation, ctx.packageManager, packageName)
        val intent = ctx.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        assertNull("unexpected permission gate", device.wait(Until.findObject(By.text(GATE)), GATE_MS))
        waitText(device, "Tunnels")
        return device
    }

    private fun findTopBarTitle(
        device: UiDevice,
        text: String,
    ): UiObject2 {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val match =
                device
                    .findObjects(By.text(text))
                    .orEmpty()
                    .minByOrNull { it.visibleBounds.top }
            if (match != null && match.visibleBounds.top < device.displayHeight / 3) return match
            Thread.sleep(250L)
        }
        return waitText(device, text)
    }

    private fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.clearCache()
        }
    }

    private fun waitUntil(
        timeoutMs: Long = TIMEOUT_MS,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            clearAccessibilityCache()
            if (condition()) return true
            Thread.sleep(200L)
        }
        clearAccessibilityCache()
        return condition()
    }

    private fun findAppBypassSwitches(device: UiDevice): List<UiObject2> {
        clearAccessibilityCache()
        val bySwitch = device.findObjects(By.clazz(SWITCH_CLASS).checkable(true)).orEmpty()
        if (bySwitch.isNotEmpty()) return bySwitch.sortedBy { it.visibleBounds.top }
        val filterBottom =
            listOfNotNull(
                device.findObject(By.text("All")),
                device.findObject(By.text("Bypassed")),
            ).maxOfOrNull { it.visibleBounds.bottom } ?: 0
        return device
            .findObjects(By.checkable(true))
            .orEmpty()
            .filter { it.visibleBounds.top >= filterBottom }
            .sortedBy { it.visibleBounds.top }
    }

    private fun waitText(
        device: UiDevice,
        text: String,
    ): UiObject2 {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(By.text(text))?.let { return it }
            Thread.sleep(200L)
        }
        val o = device.wait(Until.findObject(By.text(text)), 500L)
        assertNotNull("never appeared: $text", o)
        return o!!
    }

    private fun waitTextContains(
        device: UiDevice,
        snippet: String,
    ): UiObject2 {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(By.textContains(snippet))?.let { return it }
            Thread.sleep(200L)
        }
        val o = device.wait(Until.findObject(By.textContains(snippet)), 500L)
        assertNotNull("never appeared (contains): $snippet", o)
        return o!!
    }

    private fun waitDesc(
        device: UiDevice,
        desc: String,
    ): UiObject2 {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(By.desc(desc))?.let { return it }
            Thread.sleep(200L)
        }
        val o = device.wait(Until.findObject(By.desc(desc)), 500L)
        assertNotNull("never appeared desc: $desc", o)
        return o!!
    }

    private fun clickText(
        device: UiDevice,
        text: String,
    ) {
        val o = waitText(device, text)
        val b = o.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(SETTLE_MS)
    }

    private fun clickTextContains(
        device: UiDevice,
        snippet: String,
    ) {
        val o = waitTextContains(device, snippet)
        val b = o.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(SETTLE_MS)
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
        const val SETTLE_MS = 600L
        const val GATE = "Grant Required Permissions"
        const val EDIT_TEXT_CLASS = "android.widget.EditText"
        const val SWITCH_CLASS = "android.widget.Switch"

        const val HOME_TUNNEL_NAME = "E2E Home Tunnel"
        const val GEO_TUNNEL_NAME = "E2E Zurich Node"
        const val LOG_APP_LABEL = "E2E Browser"
        const val LOG_DOMAIN = "e2e.example.org"
        const val FIXED_TS = 1_781_000_000_000L

        val SPECIAL =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
