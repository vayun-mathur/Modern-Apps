package com.vayunmathur.web.ui

import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.web.data.WebPrefs
import com.vayunmathur.web.data.WebRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException
import kotlin.math.abs

/**
 * Shared instrumentation harness for `:web` E2E tests.
 *
 * Uses UiAutomator (`UiDevice`) rather than Compose Espresso idle-sync (which
 * reflects on hidden `InputManager` APIs absent on current Android releases).
 * All chrome controls are located via their accessibility labels so tests work
 * regardless of whether the toolbar sits at the bottom (default) or the top,
 * and `launchBrowser` waits for `Route.Loading -> Route.Browser` to finish by
 * requiring enabled interactive chrome controls.
 */
internal class WebE2eHarness {
    val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    val device: UiDevice get() = UiDevice.getInstance(instrumentation)
    val targetContext: Context get() = instrumentation.targetContext
    val packageName: String get() = targetContext.packageName

    fun launchBrowser(resetState: Boolean = true) {
        grantAllPermissions()
        if (resetState) resetAppState()
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        waitForBrowserChromeReady()
    }

    /**
     * Finishes any live activities from earlier tests (so `ViewModel.onCleared`
     * runs before prefs are wiped), then clears `web_prefs` and all Room stores.
     */
    fun resetAppState() {
        finishAllActivities()
        Thread.sleep(POST_FINISH_SETTLE_MS)
        targetContext.applicationContext
            .getSharedPreferences(WebPrefs.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        val repo = WebRepository.get(targetContext)
        runBlocking {
            repo.history.clearAll()
            repo.bookmarks
                .allFlow()
                .first()
                .forEach { repo.bookmarks.delete(it) }
            repo.bookmarks
                .foldersFlow()
                .first()
                .forEach { repo.bookmarks.deleteFolder(it) }
            repo.downloads.clearAll()
            repo.installed.clearAll()
            repo.storage.clearAll()
            repo.permissions.clearAll()
            repo.shields.clearAll()
        }
    }

    /**
     * Waits until `Route.Loading` has transitioned to `Route.Browser`:
     * `WebLoadingScreen` renders disabled controls with `tabCount = 0`
     * ("Switch tabs"), whereas `BrowserPage` enables them and reports at least
     * "1 open tab, switch tabs".
     */
    fun waitForBrowserChromeReady() {
        assertNotNull(
            "browser address bar never became interactive",
            device.wait(
                Until.findObject(By.descStartsWith(ADDRESS_BAR_DESC_PREFIX).enabled(true)),
                CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "browser tab switcher control never became interactive",
            device.wait(
                Until.findObject(By.descContains(OPEN_TAB_DESC_PART).enabled(true)),
                CONTENT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "browser overflow menu button never became interactive",
            device.wait(Until.findObject(By.desc(MORE_DESC).enabled(true)), CONTENT_TIMEOUT_MS),
        )
    }

    /** Taps the address bar pill and returns the focused editable `EditText`. */
    fun openOmniboxEditor(): UiObject2 {
        val pill =
            device.wait(
                Until.findObject(By.descStartsWith(ADDRESS_BAR_DESC_PREFIX).enabled(true)),
                CONTENT_TIMEOUT_MS,
            )
        assertNotNull("address bar never appeared", pill)
        clickCenter(pill!!)
        assertNotNull(
            "omnibox close button never appeared",
            device.wait(Until.findObject(By.descContains(CLOSE_ADDRESS_BAR_DESC)), CONTENT_TIMEOUT_MS),
        )
        val field = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("omnibox editor never opened", field)
        return field!!
    }

    /** Opens the omnibox, enters [url], submits it, and waits for the editor to close. */
    fun navigateTo(url: String) {
        val omnibox = openOmniboxEditor()
        omnibox.click()
        omnibox.setText(url)
        device.pressEnter()
        if (!device.wait(Until.gone(By.descContains(CLOSE_ADDRESS_BAR_DESC)), SHORT_TIMEOUT_MS)) {
            val suggestion =
                device
                    .findObjects(By.text(url))
                    .orEmpty()
                    .firstOrNull { it.className != EDIT_TEXT_CLASS }
            if (suggestion != null) {
                clickCenter(suggestion)
            } else {
                device.pressEnter()
            }
            assertTrue(
                "omnibox editor did not close after submitting $url",
                device.wait(Until.gone(By.descContains(CLOSE_ADDRESS_BAR_DESC)), CONTENT_TIMEOUT_MS),
            )
        }
        waitForBrowserChromeReady()
    }

    fun openMenu() {
        val more = device.wait(Until.findObject(By.desc(MORE_DESC).enabled(true)), CONTENT_TIMEOUT_MS)
        assertNotNull("overflow menu button not found", more)
        clickCenter(more!!)
        assertNotNull(
            "overflow menu never opened",
            device.wait(Until.findObject(By.text(SETTINGS_TEXT)), CONTENT_TIMEOUT_MS),
        )
    }

    fun openMenuAndTapText(text: String) {
        openMenu()
        val item =
            device.wait(Until.findObject(By.text(text)), SHORT_TIMEOUT_MS)
                ?: scrollRegionToAndFind(By.text(text), startFraction = 0.65f, endFraction = 0.35f)
        assertNotNull("menu item never appeared: $text", item)
        clickCenter(item!!)
    }

    fun openMenuAndTapIcon(contentDesc: String) {
        openMenu()
        val icon = device.wait(Until.findObject(By.desc(contentDesc).enabled(true)), CONTENT_TIMEOUT_MS)
        assertNotNull("menu icon not found or disabled: $contentDesc", icon)
        clickCenter(icon!!)
    }

    fun openTabSwitcher() {
        val btn =
            device.wait(
                Until.findObject(By.descContains(OPEN_TAB_DESC_PART).enabled(true)),
                CONTENT_TIMEOUT_MS,
            )
        assertNotNull("tab switcher button not found", btn)
        clickCenter(btn!!)
        assertNotNull(
            "tab switcher never opened",
            device.wait(Until.findObject(By.desc(ADD_DESC)), CONTENT_TIMEOUT_MS),
        )
    }

    /** Polls both `text` and `contentDescription` so HTML nodes in WebView always match. */
    fun waitForWebText(
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            device.findObject(By.textContains(text))?.let { return it }
            device.findObject(By.descContains(text))?.let { return it }
            Thread.sleep(POLL_MS)
        }
        return null
    }

    fun clickText(text: String) {
        val obj = device.wait(Until.findObject(By.text(text)), CONTENT_TIMEOUT_MS)
        assertNotNull("never appeared: $text", obj)
        clickCenter(obj!!)
    }

    fun clickTextContains(text: String) {
        val obj = device.wait(Until.findObject(By.textContains(text)), CONTENT_TIMEOUT_MS)
        assertNotNull("never appeared containing: $text", obj)
        clickCenter(obj!!)
    }

    fun clickDesc(desc: String) {
        val obj = device.wait(Until.findObject(By.desc(desc)), CONTENT_TIMEOUT_MS)
        assertNotNull("desc never appeared: $desc", obj)
        clickCenter(obj!!)
    }

    fun clickDescContains(desc: String) {
        val obj = device.wait(Until.findObject(By.descContains(desc)), CONTENT_TIMEOUT_MS)
        assertNotNull("desc never appeared containing: $desc", obj)
        clickCenter(obj!!)
    }

    fun scrollToAndFind(
        selector: BySelector,
        maxSwipes: Int = 5,
    ): UiObject2? = scrollRegionToAndFind(selector, startFraction = 0.78f, endFraction = 0.25f, maxSwipes = maxSwipes)

    /** Scrolls gently inside the middle band so dialogs and modal bottom sheets stay open. */
    fun scrollDialogToAndFind(
        selector: BySelector,
        maxSwipes: Int = 5,
    ): UiObject2? = scrollRegionToAndFind(selector, startFraction = 0.62f, endFraction = 0.38f, maxSwipes = maxSwipes)

    /** Expands and scrolls a modal bottom sheet starting from its lower half. */
    fun scrollSheetToAndFind(
        selector: BySelector,
        maxSwipes: Int = 5,
    ): UiObject2? = scrollRegionToAndFind(selector, startFraction = 0.80f, endFraction = 0.25f, maxSwipes = maxSwipes)

    private fun scrollRegionToAndFind(
        selector: BySelector,
        startFraction: Float,
        endFraction: Float,
        maxSwipes: Int = 5,
    ): UiObject2? {
        device.wait(Until.findObject(selector), SHORT_FIND_MS)?.let { return it }
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * startFraction).toInt()
        val endY = (device.displayHeight * endFraction).toInt()
        repeat(maxSwipes) {
            device.swipe(x, startY, x, endY, SWIPE_STEPS)
            device.wait(Until.findObject(selector), SHORT_FIND_MS)?.let { return it }
        }
        repeat(maxSwipes) {
            device.swipe(x, endY, x, startY, SWIPE_STEPS)
            device.wait(Until.findObject(selector), SHORT_FIND_MS)?.let { return it }
        }
        return null
    }

    /** Checked state of the switch row labelled [title], or null when absent. */
    fun switchChecked(title: String): Boolean? {
        val label =
            device.findObject(By.text(title))
                ?: device.findObject(By.textContains(title))
                ?: return null
        if (label.isCheckable) return label.isChecked
        var ancestor = label.parent
        while (ancestor != null) {
            if (ancestor.isCheckable) return ancestor.isChecked
            ancestor = ancestor.parent
        }
        val rowCenterY = label.visibleBounds.centerY()
        val aligned =
            device
                .findObjects(By.checkable(true))
                .orEmpty()
                .filter { abs(it.visibleBounds.centerY() - rowCenterY) < ROW_ALIGN_PX }
                .minByOrNull { abs(it.visibleBounds.centerY() - rowCenterY) }
        return aligned?.isChecked
    }

    fun waitForSwitchState(
        title: String,
        expected: Boolean,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (switchChecked(title) == expected) return true
            Thread.sleep(POLL_MS)
        }
        return false
    }

    fun toggleSwitchAndVerify(title: String): Boolean {
        val row = scrollToAndFind(By.textContains(title))
        assertNotNull("switch row never appeared: $title", row)
        val before = switchChecked(title)
        assertNotNull("no switch state found for: $title", before)
        clickCenter(row!!)
        val expected = !before!!
        assertTrue(
            "switch '$title' did not flip from $before to $expected",
            waitForSwitchState(title, expected),
        )
        return expected
    }

    fun clickCenter(obj: UiObject2) {
        val b = obj.visibleBounds
        device.click(b.centerX(), b.centerY())
    }

    fun grantAllPermissions() {
        val uiAutomation: UiAutomation = instrumentation.uiAutomation
        val pm = targetContext.packageManager
        val info =
            try {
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

    private fun finishAllActivities() {
        val monitor = ActivityLifecycleMonitorRegistry.getInstance()
        val activeStages =
            listOf(
                Stage.PRE_ON_CREATE,
                Stage.CREATED,
                Stage.STARTED,
                Stage.RESUMED,
                Stage.PAUSED,
                Stage.STOPPED,
            )
        instrumentation.runOnMainSync {
            for (stage in activeStages) {
                for (activity in monitor.getActivitiesInStage(stage).toList()) {
                    if (!activity.isFinishing) activity.finish()
                }
            }
        }
        val deadline = SystemClock.uptimeMillis() + ACTIVITY_FINISH_TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            var remaining = 0
            instrumentation.runOnMainSync {
                for (stage in activeStages) {
                    remaining += monitor.getActivitiesInStage(stage).size
                }
            }
            if (remaining == 0) return
            Thread.sleep(POLL_MS)
        }
    }

    companion object {
        const val CONTENT_TIMEOUT_MS = 30_000L
        const val GATE_TIMEOUT_MS = 5_000L
        const val SHORT_TIMEOUT_MS = 3_000L
        const val SHORT_FIND_MS = 1_200L
        const val POST_FINISH_SETTLE_MS = 200L
        const val ACTIVITY_FINISH_TIMEOUT_MS = 5_000L
        const val POLL_MS = 200L
        const val ROW_ALIGN_PX = 80
        const val SWIPE_STEPS = 20

        const val ADDRESS_BAR_DESC_PREFIX = "Address bar"
        const val OPEN_TAB_DESC_PART = "open tab"
        const val MORE_DESC = "More"
        const val ADD_DESC = "Add"
        const val CLOSE_DESC = "Close"
        const val DELETE_DESC = "Delete"
        const val FOLDER_DESC = "Folder"
        const val BACK_DESC = "Back"
        const val FORWARD_DESC = "Forward"
        const val REFRESH_DESC = "Refresh"
        const val HISTORY_DESC = "History"
        const val CLEAR_ADDRESS_DESC = "Clear address"
        const val CLOSE_ADDRESS_BAR_DESC = "Close address bar"
        const val CLOSE_TAB_PREFIX = "Close tab "

        const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        const val EDIT_TEXT_CLASS = "android.widget.EditText"
        const val LOOPBACK_HOST = "127.0.0.1"
        const val SETTINGS_TEXT = "Settings"

        const val PAGE_ONE_TITLE = "Loopback One"
        const val PAGE_ONE_TEXT = "Loopback Alpha Content"
        const val PAGE_ONE_LINK_TEXT = "Open Page Two"
        const val PAGE_TWO_TITLE = "Loopback Two"
        const val PAGE_TWO_TEXT = "Loopback Beta Content"
        const val PAGE_TWO_LINK_TEXT = "Open Page Three"
        const val PAGE_THREE_TITLE = "Loopback Three"
        const val PAGE_THREE_TEXT = "Loopback Gamma Content"
        const val PRIVATE_PAGE_TITLE = "Private Secret Page"
        const val PRIVATE_PAGE_TEXT = "Private Secret Content"
        const val POLYFILLS_OK_TEXT = "ALL_POLYFILLS_OK:9"

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
