package com.vayunmathur.web.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * Feature-gap e2e for Web. [LoopbackE2eTest] already covers rendering,
 * back/forward/reload and bookmarking a loopback page; this class adds
 * the surrounding effects it does not assert: History after a visit,
 * the honest Downloads / Site data / Installed apps empty states,
 * bookmark-folder creation, the Shields switch, and picking a search
 * engine in Settings. Loopback pages only; no real internet.
 *
 * The asserted labels are the app's own strings (see
 * `res/values/strings.xml` and `library/ui` strings): "History",
 * "Downloads" / "No downloads", "Bookmarks" / "New folder" /
 * "Folder name" / "Create", "Site data" / "No site data",
 * "Installed apps" / "No installed apps", "Settings",
 * "Search engine", "Shields" / "Block ads and trackers".
 *
 * Method order matters once: the search-engine test runs last because
 * it changes the persisted engine the omnibox hint names.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class FeatureGapE2eTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    private var server: LoopbackServer? = null

    @After
    fun tearDown() {
        server?.stop()
        server = null
    }

    @Test
    fun a_loopbackVisit_historyShowsVisitedPage() {
        val pageOne = startServerAndLaunch()
        navigateTo(pageOne)
        assertNotNull(
            "loopback page one text never rendered",
            device.wait(Until.findObject(By.textContains(PAGE_ONE_TEXT)), CONTENT_TIMEOUT_MS),
        )

        // History is the last icon of the menu icon row (index 4).
        openMenuAndTapIcon(MENU_ICON_HISTORY)
        assertNotNull(
            "History screen never opened",
            device.wait(Until.findObject(By.text(HISTORY_TEXT)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "visited loopback title never appeared in History",
            device.wait(Until.findObject(By.text(PAGE_ONE_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "visited loopback URL never appeared in History",
            device.wait(Until.findObject(By.textContains(LOOPBACK_HOST)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun b_downloads_showsHonestEmptyState() {
        grantAll()
        launchBrowser()

        openMenuAndTapText(DOWNLOADS_TEXT)
        assertNotNull(
            "Downloads screen never opened",
            device.wait(Until.findObject(By.text(DOWNLOADS_TEXT)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "honest no-downloads state never appeared",
            device.wait(Until.findObject(By.text(NO_DOWNLOADS_TEXT)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun c_bookmarks_createFolder_folderAppears() {
        grantAll()
        launchBrowser()

        openMenuAndTapText(BOOKMARKS_TEXT)
        assertNotNull(
            "Bookmarks screen never opened",
            device.wait(Until.findObject(By.text(BOOKMARKS_TEXT)), CONTENT_TIMEOUT_MS),
        )

        // The New folder action is the top bar's folder icon button.
        clickTopBarAction()
        assertNotNull(
            "new-folder dialog never opened",
            device.wait(Until.findObject(By.text(NEW_FOLDER_TEXT)), CONTENT_TIMEOUT_MS),
        )
        val field = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("folder-name field never appeared", field)
        field!!.click()
        field.setText(FOLDER_NAME)
        clickText(CREATE_TEXT)

        assertNotNull(
            "created folder never appeared in Bookmarks",
            device.wait(Until.findObject(By.text(FOLDER_NAME)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun d_siteDataAndInstalledSites_showHonestEmptyStates() {
        grantAll()
        launchBrowser()

        openMenuAndTapText(SITE_DATA_TEXT)
        assertNotNull(
            "honest no-site-data state never appeared",
            device.wait(Until.findObject(By.text(NO_SITE_DATA_TEXT)), CONTENT_TIMEOUT_MS),
        )
        device.pressBack()

        openMenuAndTapText(INSTALLED_APPS_TEXT)
        assertNotNull(
            "honest no-installed-apps state never appeared",
            device.wait(Until.findObject(By.text(NO_INSTALLED_APPS_TEXT)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "installed-apps empty hint never appeared",
            device.wait(Until.findObject(By.text(NO_INSTALLED_APPS_HINT)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun e_shieldsFromSettings_blockAdsToggleFlips() {
        grantAll()
        launchBrowser()

        openMenuAndTapText(SETTINGS_TEXT)
        assertNotNull(
            "Settings never opened from the menu",
            device.wait(Until.findObject(By.text(SEARCH_ENGINE_TEXT)), CONTENT_TIMEOUT_MS),
        )
        clickText(SHIELDS_TEXT)
        assertNotNull(
            "Shields screen never opened from Settings",
            device.wait(Until.findObject(By.text(BLOCK_TRACKERS_TEXT)), CONTENT_TIMEOUT_MS),
        )

        val before = switchChecked(BLOCK_TRACKERS_TEXT)
        assertNotNull("no switch row found for: $BLOCK_TRACKERS_TEXT", before)
        clickText(BLOCK_TRACKERS_TEXT)
        assertTrue(
            "Block ads and trackers switch did not flip",
            waitForSwitchState(BLOCK_TRACKERS_TEXT, expected = !before!!),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun f_settingsSearchEngine_pickBing_engineLabelAndHintUpdate() {
        grantAll()
        launchBrowser()

        openMenuAndTapText(SETTINGS_TEXT)
        clickText(SEARCH_ENGINE_TEXT)
        assertNotNull(
            "search-engine picker never opened",
            device.wait(Until.findObject(By.text(BING_TEXT)), CONTENT_TIMEOUT_MS),
        )
        clickText(BING_TEXT)

        // Back on Settings, the row now names the picked engine.
        assertNotNull(
            "Settings never showed the picked search engine",
            device.wait(Until.findObject(By.text(BING_TEXT)), CONTENT_TIMEOUT_MS),
        )

        // The effect reaches the browser: the omnibox names the engine.
        device.pressBack()
        assertNotNull(
            "omnibox hint never named the picked engine",
            device.wait(Until.findObject(By.text(BING_HINT)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Browser helpers (copied grant/launch style from LoopbackE2eTest)
    // ------------------------------------------------------------------

    private fun startServerAndLaunch(): String {
        val srv = LoopbackServer()
        server = srv
        srv.start()
        grantAll()
        launchBrowser()
        return "http://127.0.0.1:${srv.port}/one"
    }

    private fun launchBrowser() {
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        // The hint names the persisted engine, which the last test changes.
        assertNotNull(
            "browser never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.textContains(ADDRESS_HINT_SUFFIX)), CONTENT_TIMEOUT_MS),
        )
    }

    /** Opens the omnibox, types [url], and submits it. */
    private fun navigateTo(url: String) {
        val pill = device.wait(Until.findObject(By.textContains(ADDRESS_HINT_SUFFIX)), CONTENT_TIMEOUT_MS)
            ?: device.findObjects(By.clickable(true)).orEmpty()
                .firstOrNull { it.visibleBounds.top < TOP_BAR_MAX_TOP_PX }
        assertNotNull("address bar never appeared", pill)
        clickCenter(pill!!)
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        val omnibox = fields?.firstOrNull()
        assertNotNull("omnibox editor never opened", omnibox)
        omnibox!!.click()
        omnibox.setText(url)
        device.pressEnter()
        Thread.sleep(SETTLE_MS)
    }

    /** Opens the overflow menu and taps its [text] row. */
    private fun openMenuAndTapText(text: String) {
        openMenu()
        val item = device.wait(Until.findObject(By.text(text)), CONTENT_TIMEOUT_MS)
        assertNotNull("menu item never appeared: $text", item)
        clickCenter(item!!)
        Thread.sleep(SETTLE_MS)
    }

    /**
     * Opens the overflow menu and taps icon [index] of its icon row
     * (0=Back, 1=Forward, 2=Reload, 3=Share, 4=History).
     */
    private fun openMenuAndTapIcon(index: Int) {
        openMenu()
        Thread.sleep(SETTLE_MS)
        val icons = device.findObjects(By.clickable(true)).orEmpty()
            .filter { it.text.isNullOrBlank() && it.visibleBounds.width() in 1..ICON_MAX_WIDTH_PX }
            .sortedBy { it.visibleBounds.left }
        assertTrue("menu icon row not found (found ${icons.size} icons)", icons.size > index)
        clickCenter(icons[index])
        Thread.sleep(SETTLE_MS)
    }

    private fun openMenu() {
        // The overflow button is the rightmost clickable in the top bar.
        val candidates = device.findObjects(By.clickable(true)).orEmpty()
            .filter { it.visibleBounds.top < TOP_BAR_MAX_TOP_PX }
            .sortedByDescending { it.visibleBounds.right }
        assertTrue("no top-bar controls found", candidates.isNotEmpty())
        clickCenter(candidates.first())
        Thread.sleep(SETTLE_MS)
    }

    /** Taps the rightmost small clickable in the top app bar. */
    private fun clickTopBarAction() {
        val candidates = device.findObjects(By.clickable(true)).orEmpty()
            .filter {
                it.visibleBounds.top < TOP_BAR_ACTION_MAX_TOP_PX &&
                    it.visibleBounds.width() in 1..ICON_MAX_WIDTH_PX
            }
            .sortedByDescending { it.visibleBounds.right }
        assertTrue("no top-bar action found", candidates.isNotEmpty())
        clickCenter(candidates.first())
        Thread.sleep(SETTLE_MS)
    }

    private fun clickText(text: String) {
        val obj = device.wait(Until.findObject(By.text(text)), CONTENT_TIMEOUT_MS)
        assertNotNull("never appeared: $text", obj)
        clickCenter(obj!!)
    }

    /** Checked state of the switch row labelled [title], or null when absent. */
    private fun switchChecked(title: String): Boolean? {
        val label = device.findObject(By.text(title)) ?: return null
        val rowCenterY = label.visibleBounds.centerY()
        val switches = device.findObjects(By.checkable(true)).orEmpty()
            .filter { kotlin.math.abs(it.visibleBounds.centerY() - rowCenterY) < ROW_ALIGN_PX }
        return (switches.firstOrNull() ?: label.takeIf { it.isCheckable })?.isChecked
    }

    private fun waitForSwitchState(title: String, expected: Boolean): Boolean {
        val deadline = System.currentTimeMillis() + CONTENT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (switchChecked(title) == expected) return true
            Thread.sleep(POLL_MS)
        }
        return false
    }

    private fun clickCenter(obj: UiObject2) {
        val b = obj.visibleBounds
        device.click(b.centerX(), b.centerY())
    }

    private fun grantAll() {
        val uiAutomation: UiAutomation = instrumentation.uiAutomation
        val pm = targetContext.packageManager
        val info = try {
            pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $packageName not installed", e)
        }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    // ------------------------------------------------------------------
    // Raw loopback HTTP server (fixed pages, no external traffic)
    // ------------------------------------------------------------------

    private class LoopbackServer {
        private val socket = ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
        val port: Int get() = socket.localPort
        private val running = AtomicBoolean(false)

        fun start() {
            running.set(true)
            thread(isDaemon = true, name = "feature-gap-loopback-server") {
                while (running.get()) {
                    val client = try {
                        socket.accept()
                    } catch (e: IOException) {
                        break
                    }
                    handle(client)
                }
            }
        }

        fun stop() {
            running.set(false)
            runCatching { socket.close() }
        }

        private fun handle(client: Socket) {
            try {
                client.soTimeout = SOCKET_TIMEOUT_MS
                client.getInputStream().bufferedReader().readLine().orEmpty()
                val html = "<html><head><title>$PAGE_ONE_TITLE</title></head>" +
                    "<body><h1>$PAGE_ONE_TEXT</h1></body></html>"
                val bytes = html.toByteArray(Charsets.UTF_8)
                val head = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n" +
                    "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                client.getOutputStream().write(head.toByteArray(Charsets.US_ASCII))
                client.getOutputStream().write(bytes)
                client.getOutputStream().flush()
            } catch (ignored: IOException) {
            } finally {
                runCatching { client.close() }
            }
        }

        private companion object {
            private const val SOCKET_TIMEOUT_MS = 10_000
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 30_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val SETTLE_MS = 800L
        private const val POLL_MS = 250L
        private const val TOP_BAR_MAX_TOP_PX = 500
        private const val TOP_BAR_ACTION_MAX_TOP_PX = 300
        private const val ICON_MAX_WIDTH_PX = 200
        private const val ROW_ALIGN_PX = 80

        private const val MENU_ICON_HISTORY = 4

        private const val ADDRESS_HINT_SUFFIX = "or enter address"
        private const val BING_HINT = "Search with Bing or enter address"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private const val EDIT_TEXT_CLASS = "android.widget.EditText"
        private const val LOOPBACK_HOST = "127.0.0.1"

        private const val HISTORY_TEXT = "History"
        private const val DOWNLOADS_TEXT = "Downloads"
        private const val NO_DOWNLOADS_TEXT = "No downloads"
        private const val BOOKMARKS_TEXT = "Bookmarks"
        private const val NEW_FOLDER_TEXT = "New folder"
        private const val CREATE_TEXT = "Create"
        private const val FOLDER_NAME = "E2E Gap Folder"
        private const val SITE_DATA_TEXT = "Site data"
        private const val NO_SITE_DATA_TEXT = "No site data"
        private const val INSTALLED_APPS_TEXT = "Installed apps"
        private const val NO_INSTALLED_APPS_TEXT = "No installed apps"
        private const val NO_INSTALLED_APPS_HINT = "Install a site from the browser menu."
        private const val SETTINGS_TEXT = "Settings"
        private const val SEARCH_ENGINE_TEXT = "Search engine"
        private const val BING_TEXT = "Bing"
        private const val SHIELDS_TEXT = "Shields"
        private const val BLOCK_TRACKERS_TEXT = "Block ads and trackers"

        private const val PAGE_ONE_TITLE = "Loopback One"
        private const val PAGE_ONE_TEXT = "Loopback Alpha Content"

        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
