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
import com.vayunmathur.web.data.WebRepository
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Loopback e2e: no real internet. A raw [ServerSocket] HTTP server in
 * the test serves two fixed pages on 127.0.0.1; the browser must
 * render the first page's text, navigate to the second, go back and
 * forward, reload, and bookmark the page so it appears in Bookmarks.
 *
 * Back uses the system back key (BrowserPage's BackHandler goes back
 * in WebView history); forward/reload use the overflow menu's icon
 * row (Back / Forward / Reload / Share / History, in that order).
 * The bookmark created through the UI is deleted again in [tearDown]
 * through the repository, and the server socket is closed there too.
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class LoopbackE2eTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    private var server: LoopbackServer? = null

    @After
    fun tearDown() {
        server?.stop()
        server = null
        runCatching {
            val repo = WebRepository.get(targetContext)
            runBlocking {
                val bookmark = repo.bookmarks.byUrl(bookmarkUrl())
                if (bookmark != null) repo.bookmarks.delete(bookmark)
            }
        }
    }

    @Test
    fun loopbackPage_renderNavigateBackForwardReload_bookmarkAppears() {
        val srv = LoopbackServer()
        server = srv
        srv.start()
        val pageOne = "http://127.0.0.1:${srv.port}/one"

        grantAll()
        launchBrowser()

        // Load loopback page one and assert its text actually rendered.
        navigateTo(pageOne)
        assertNotNull(
            "loopback page one text never rendered",
            device.wait(Until.findObject(By.textContains(PAGE_ONE_TEXT)), CONTENT_TIMEOUT_MS),
        )

        // Navigate to page two (second history entry).
        val pageTwo = "http://127.0.0.1:${srv.port}/two"
        navigateTo(pageTwo)
        assertNotNull(
            "loopback page two text never rendered",
            device.wait(Until.findObject(By.textContains(PAGE_TWO_TEXT)), CONTENT_TIMEOUT_MS),
        )

        // Back: page one renders again.
        device.pressBack()
        assertNotNull(
            "back did not return to loopback page one",
            device.wait(Until.findObject(By.textContains(PAGE_ONE_TEXT)), CONTENT_TIMEOUT_MS),
        )

        // Forward via the menu icon row (index 1): page two again.
        openMenuAndTapIcon(MENU_ICON_FORWARD)
        assertNotNull(
            "forward did not return to loopback page two",
            device.wait(Until.findObject(By.textContains(PAGE_TWO_TEXT)), CONTENT_TIMEOUT_MS),
        )

        // Reload via the menu icon row (index 2): page two still renders.
        openMenuAndTapIcon(MENU_ICON_RELOAD)
        assertNotNull(
            "loopback page two missing after reload",
            device.wait(Until.findObject(By.textContains(PAGE_TWO_TEXT)), CONTENT_TIMEOUT_MS),
        )

        // Bookmark the current page, then verify it in Bookmarks.
        openMenuAndTapText(ADD_BOOKMARK_TEXT)
        Thread.sleep(SETTLE_MS)
        openMenuAndTapText(BOOKMARKS_TEXT)
        assertNotNull(
            "bookmarked loopback page never appeared in Bookmarks",
            device.wait(Until.findObject(By.textContains(PAGE_TWO_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Browser helpers
    // ------------------------------------------------------------------

    private fun bookmarkUrl(): String {
        val port = server?.port ?: return ""
        return "http://127.0.0.1:$port/two"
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
        assertNotNull(
            "browser never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(ADDRESS_BAR_HINT)), CONTENT_TIMEOUT_MS),
        )
    }

    /** Opens the omnibox, types [url], and submits it. */
    private fun navigateTo(url: String) {
        val pill = device.wait(Until.findObject(By.text(ADDRESS_BAR_HINT)), CONTENT_TIMEOUT_MS)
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
     * (0=Back, 1=Forward, 2=Reload, 3=Share, 4=History). The icons
     * carry no text, so they are the text-less clickable nodes in the
     * menu's top band, ordered by x.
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
            thread(isDaemon = true, name = "loopback-e2e-server") {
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
                val request = client.getInputStream().bufferedReader().readLine().orEmpty()
                val path = request.split(" ").getOrNull(1).orEmpty()
                val (title, body) = when {
                    path.startsWith("/two") -> PAGE_TWO_TITLE to PAGE_TWO_TEXT
                    else -> PAGE_ONE_TITLE to PAGE_ONE_TEXT
                }
                val html = "<html><head><title>$title</title></head><body><h1>$body</h1></body></html>"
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
        private const val TOP_BAR_MAX_TOP_PX = 500
        private const val ICON_MAX_WIDTH_PX = 200

        private const val MENU_ICON_FORWARD = 1
        private const val MENU_ICON_RELOAD = 2

        private const val ADDRESS_BAR_HINT = "Search or enter address"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private const val ADD_BOOKMARK_TEXT = "Add bookmark"
        private const val BOOKMARKS_TEXT = "Bookmarks"
        private const val EDIT_TEXT_CLASS = "android.widget.EditText"

        private const val PAGE_ONE_TITLE = "Loopback One"
        private const val PAGE_ONE_TEXT = "Loopback Alpha Content"
        private const val PAGE_TWO_TITLE = "Loopback Two"
        private const val PAGE_TWO_TEXT = "Loopback Beta Content"

        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
