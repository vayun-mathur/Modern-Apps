package com.vayunmathur.astronomy.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException
import java.util.regex.Pattern

/**
 * Shared offline-reliable UiAutomator harness for `:astronomy` instrumentation E2E tests.
 *
 * Uses [SystemClock.uptimeMillis] for every wait deadline (never wall-clock time or unseeded
 * randomness), grants manifest permissions headlessly, and avoids Compose Espresso idle-sync
 * reflection issues on current Android releases.
 */
internal object AstronomyE2eHarness {
    const val CONTENT_TIMEOUT_MS = 15_000L
    const val SHORT_TIMEOUT_MS = 5_000L
    const val GATE_TIMEOUT_MS = 5_000L
    private const val POLL_INTERVAL_MS = 150L
    private const val CLICK_SETTLE_MS = 400L
    private const val SCROLL_SETTLE_MS = 400L

    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

    // Deterministic mid-latitude observer coordinates (San Francisco) so Polaris is always
    // circumpolar, Acrux never rises, and Sun/Moon/Mars/Sirius/M31 have normal rise/transit/set.
    const val DETERMINISTIC_LAT = "37.77"
    const val DETERMINISTIC_LON = "-122.42"

    const val DESC_SEARCH = "Search"
    const val DESC_SETTINGS = "Settings"
    const val DESC_BACK = "Back"
    const val DESC_CLOSE = "Close"
    const val DESC_CAMERA_OVERLAY = "Camera overlay"
    const val DESC_SKY_MAP_PREFIX = "Interactive night sky map"

    private val DATE_YEAR_PATTERN = Pattern.compile(".*\\b\\d{4}\\b.*")
    private val TIME_LABEL_PATTERN = Pattern.compile("^\\d{1,2}:\\d{2}:\\d{2}(\\s?[APap][Mm])?$")

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
            "appops set %s GET_USAGE_STATS allow",
        )

    fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
        }
    }

    fun device(): UiDevice = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    fun pkg(): String = InstrumentationRegistry.getInstrumentation().targetContext.packageName

    fun launch(device: UiDevice) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertTrue(
            "app package $packageName never appeared in foreground",
            device.wait(Until.hasObject(By.pkg(packageName)), CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "sky map chrome never appeared",
            waitDesc(device, DESC_SEARCH),
        )
    }

    fun launchApplicationPreferences(device: UiDevice) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent =
            Intent(Intent.ACTION_APPLICATION_PREFERENCES)
                .setPackage(packageName)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertTrue(
            "app package $packageName never appeared for APPLICATION_PREFERENCES",
            device.wait(Until.hasObject(By.pkg(packageName)), CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "permission gate is showing for APPLICATION_PREFERENCES",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
    }

    fun relaunch(device: UiDevice) = launch(device)

    fun grantAllRequestedPermissions(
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
                // Not a headlessly grantable permission.
            } catch (_: IOException) {
                // Shell pipe failed; gate assertion catches missing runtime permissions.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (_: SecurityException) {
                // Appop missing on this release.
            } catch (_: IOException) {
                // Shell pipe failed.
            }
        }
    }

    /**
     * Seeds deterministic observer coordinates via Settings -> Location -> Save location so
     * headless emulators without a cached GPS fix still compute VisibleSky, Alt/Az, and
     * Rise/Transit/Set deterministically.
     */
    fun ensureDeterministicLocation(
        device: UiDevice,
        lat: String = DETERMINISTIC_LAT,
        lon: String = DETERMINISTIC_LON,
    ) {
        assertTrue("open Settings for manual location", clickDesc(device, DESC_SETTINGS))
        assertNotNull("Settings screen title", waitText(device, "Settings"))
        assertTrue("scroll to Location section", scrollDownUntilText(device, "Use current location"))
        assertTrue("set Latitude field", setSettingsCoordinateField(device, index = 0, value = lat))
        assertTrue("scroll to Longitude field", scrollDownUntilText(device, "Save location"))
        assertTrue("set Longitude field", setSettingsCoordinateField(device, index = 1, value = lon))
        assertTrue("scroll to Save location", scrollDownUntilText(device, "Save location"))
        assertTrue("tap Save location", clickText(device, "Save location"))
        waitText(device, "Location saved", SHORT_TIMEOUT_MS)
        navigateBackToSkyMap(device)
    }

    fun navigateBackToSkyMap(device: UiDevice) {
        clearAccessibilityCache()
        val back = device.wait(Until.findObject(By.pkg(pkg()).desc(DESC_BACK)), SHORT_TIMEOUT_MS)
        if (back != null) {
            back.click()
            SystemClock.sleep(CLICK_SETTLE_MS)
        } else {
            device.pressBack()
        }
        assertNotNull("sky map must return after back", waitDesc(device, DESC_SEARCH))
    }

    fun waitUntil(
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            val matched =
                try {
                    condition()
                } catch (_: StaleObjectException) {
                    false
                }
            if (matched) return true
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        return false
    }

    fun waitText(
        device: UiDevice,
        text: String,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(By.text(text))?.let { return it }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        clearAccessibilityCache()
        return device.findObject(By.text(text))
    }

    fun waitTextContains(
        device: UiDevice,
        part: String,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(By.textContains(part))?.let { return it }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        clearAccessibilityCache()
        return device.findObject(By.textContains(part))
    }

    fun waitDesc(
        device: UiDevice,
        desc: String,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(By.desc(desc))?.let { return it }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        clearAccessibilityCache()
        return device.findObject(By.desc(desc))
    }

    fun waitDescContains(
        device: UiDevice,
        part: String,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(By.descContains(part))?.let { return it }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        clearAccessibilityCache()
        return device.findObject(By.descContains(part))
    }

    fun assertText(
        device: UiDevice,
        text: String,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ) {
        assertNotNull("expected text '$text'", waitText(device, text, timeout))
    }

    fun assertTextContains(
        device: UiDevice,
        part: String,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ) {
        assertNotNull("expected text containing '$part'", waitTextContains(device, part, timeout))
    }

    fun assertNoText(
        device: UiDevice,
        text: String,
        timeout: Long = 1_500L,
    ) {
        val gone =
            waitUntil(timeout) {
                !device.hasObject(By.text(text))
            }
        assertTrue("unexpected text '$text'", gone)
    }

    fun clickText(
        device: UiDevice,
        text: String,
        timeout: Long = SHORT_TIMEOUT_MS,
    ): Boolean {
        val node = waitText(device, text, timeout) ?: return false
        node.click()
        SystemClock.sleep(CLICK_SETTLE_MS)
        return true
    }

    fun clickDesc(
        device: UiDevice,
        desc: String,
        timeout: Long = SHORT_TIMEOUT_MS,
    ): Boolean {
        val node = waitDesc(device, desc, timeout) ?: return false
        node.click()
        SystemClock.sleep(CLICK_SETTLE_MS)
        return true
    }

    fun clickDescContains(
        device: UiDevice,
        part: String,
        timeout: Long = SHORT_TIMEOUT_MS,
    ): Boolean {
        val node = waitDescContains(device, part, timeout) ?: return false
        node.click()
        SystemClock.sleep(CLICK_SETTLE_MS)
        return true
    }

    fun editTextsSorted(
        device: UiDevice,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ): List<UiObject2> {
        val deadline = SystemClock.uptimeMillis() + timeout
        var found: List<UiObject2> = emptyList()
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            found = device.findObjects(By.clazz("android.widget.EditText"))
            if (found.isNotEmpty()) break
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        return found.sortedBy {
            try {
                it.visibleBounds.top
            } catch (_: StaleObjectException) {
                Int.MAX_VALUE
            }
        }
    }

    fun setEdit(
        device: UiDevice,
        index: Int,
        value: String,
    ): Boolean {
        val fields = editTextsSorted(device)
        if (index >= fields.size) return false
        val field = fields[index]
        field.click()
        field.setText(value)
        SystemClock.sleep(CLICK_SETTLE_MS)
        return true
    }

    fun dismissImeIfOpen(device: UiDevice) {
        val uiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val imeOpen =
            uiAutomation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        if (imeOpen) {
            device.pressBack()
            SystemClock.sleep(CLICK_SETTLE_MS)
            clearAccessibilityCache()
        }
    }

    fun setSettingsCoordinateField(
        device: UiDevice,
        index: Int,
        value: String,
    ): Boolean {
        val fields = editTextsSorted(device)
        if (index >= fields.size) return false
        val field = fields[index]
        field.click()
        SystemClock.sleep(250L)
        val refreshed = editTextsSorted(device)
        if (index >= refreshed.size) return false
        refreshed[index].setText(value)
        SystemClock.sleep(CLICK_SETTLE_MS)
        dismissImeIfOpen(device)
        return true
    }

    /**
     * Finds a checkable Compose row or toggle button (e.g. `SettingsSwitchRow` or `ToggleButton`)
     * by its visible [label], handling both merged-text and descendant-text node structures.
     */
    fun findCheckableByText(
        device: UiDevice,
        label: String,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            try {
                device.findObject(By.checkable(true).text(label))?.let { return it }
                device.findObject(By.checkable(true).hasDescendant(By.text(label)))?.let { return it }
                var cursor = device.findObject(By.text(label))
                while (cursor != null) {
                    if (cursor.isCheckable) return cursor
                    cursor = cursor.parent
                }
            } catch (_: StaleObjectException) {
                // Retry on next poll tick after recomposition.
            }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        return null
    }

    fun waitForCheckedState(
        device: UiDevice,
        label: String,
        expected: Boolean,
        timeout: Long = SHORT_TIMEOUT_MS,
    ): Boolean =
        waitUntil(timeout) {
            findCheckableByText(device, label, timeout = 300L)?.isChecked == expected
        }

    fun setSwitchChecked(
        device: UiDevice,
        label: String,
        desired: Boolean,
    ) {
        val row = findCheckableByText(device, label)
        assertNotNull("switch row '$label' not found", row)
        if (row!!.isChecked != desired) {
            row.click()
            assertTrue(
                "switch '$label' should become $desired",
                waitForCheckedState(device, label, desired),
            )
        }
    }

    /**
     * Locates a `SettingsSliderRow` slider unambiguously by its semantics `contentDescription`
     * prefix (`"Magnitude limit:"` or `"FOV:"`), falling back to ordered `SeekBar` index.
     */
    fun findSettingsSlider(
        device: UiDevice,
        labelPrefix: String,
        fallbackIndex: Int,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            try {
                val byDesc = device.findObject(By.descContains(labelPrefix))
                if (byDesc != null && byDesc.visibleBounds.width() > 0) {
                    return byDesc
                }
                val bars =
                    device
                        .findObjects(By.clazz("android.widget.SeekBar"))
                        .sortedBy { it.visibleBounds.top }
                if (fallbackIndex < bars.size && bars[fallbackIndex].visibleBounds.width() > 0) {
                    return bars[fallbackIndex]
                }
            } catch (_: StaleObjectException) {
                // Retry on next poll tick.
            }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        return null
    }

    /**
     * Drags a horizontal slider safely inside its track (20%..80% bounds so Android's edge
     * back-gesture zone never intercepts the swipe).
     */
    fun dragSlider(
        device: UiDevice,
        slider: UiObject2,
        startFraction: Float,
        endFraction: Float,
    ) {
        val b = slider.visibleBounds
        val startX = (b.left + b.width() * startFraction.coerceIn(0.18f, 0.82f)).toInt()
        val endX = (b.left + b.width() * endFraction.coerceIn(0.18f, 0.82f)).toInt()
        val y = b.centerY()
        device.swipe(startX, y, endX, y, 20)
        SystemClock.sleep(500L)
    }

    fun scrollDown(device: UiDevice) {
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * 0.78f).toInt()
        val endY = (device.displayHeight * 0.28f).toInt()
        device.swipe(x, startY, x, endY, 18)
        SystemClock.sleep(SCROLL_SETTLE_MS)
    }

    fun scrollUp(device: UiDevice) {
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * 0.28f).toInt()
        val endY = (device.displayHeight * 0.78f).toInt()
        device.swipe(x, startY, x, endY, 18)
        SystemClock.sleep(SCROLL_SETTLE_MS)
    }

    private fun isInSafeViewport(
        device: UiDevice,
        node: UiObject2,
    ): Boolean {
        val b = node.visibleBounds
        val minY = (device.displayHeight * 0.14f).toInt()
        val maxY = (device.displayHeight * 0.82f).toInt()
        return b.height() > 0 && b.centerY() in minY..maxY
    }

    fun scrollDownUntilText(
        device: UiDevice,
        text: String,
        maxSwipes: Int = 6,
    ): Boolean {
        clearAccessibilityCache()
        device.findObject(By.text(text))?.takeIf { isInSafeViewport(device, it) }?.let { return true }
        repeat(maxSwipes) {
            scrollDown(device)
            clearAccessibilityCache()
            device.findObject(By.text(text))?.takeIf { isInSafeViewport(device, it) }?.let { return true }
        }
        clearAccessibilityCache()
        return device.hasObject(By.text(text))
    }

    fun scrollUpUntilText(
        device: UiDevice,
        text: String,
        maxSwipes: Int = 6,
    ): Boolean {
        clearAccessibilityCache()
        device.findObject(By.text(text))?.takeIf { isInSafeViewport(device, it) }?.let { return true }
        repeat(maxSwipes) {
            scrollUp(device)
            clearAccessibilityCache()
            device.findObject(By.text(text))?.takeIf { isInSafeViewport(device, it) }?.let { return true }
        }
        clearAccessibilityCache()
        return device.hasObject(By.text(text))
    }

    /**
     * Locates the `HistoryScrubberCard` date chip in the bottom half of the SkyMap screen.
     * Matches any locale's `FormatStyle.MEDIUM` date (4-digit year, no ':' time separator)
     * across any widget class (`Button` from `AssistChip`, `TextView`, etc.).
     */
    fun findDateChip(
        device: UiDevice,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val minY = device.displayHeight / 2
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            try {
                val match =
                    device
                        .findObjects(By.text(DATE_YEAR_PATTERN))
                        .firstOrNull { node ->
                            val text = node.text.orEmpty()
                            node.visibleBounds.top >= minY && !text.contains(":")
                        }
                if (match != null) return match
            } catch (_: StaleObjectException) {
                // Retry on next poll tick.
            }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        return null
    }

    /** Locates the `HistoryScrubberCard` clock text (`HH:mm:ss` / `h:mm:ss AM/PM`). */
    fun findTimeLabel(
        device: UiDevice,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val minY = device.displayHeight / 2
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            try {
                val match =
                    device
                        .findObjects(By.text(TIME_LABEL_PATTERN))
                        .firstOrNull { node -> node.visibleBounds.top >= minY }
                if (match != null) return match
            } catch (_: StaleObjectException) {
                // Retry on next poll tick.
            }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        return null
    }

    fun anyOfTexts(
        device: UiDevice,
        texts: List<String>,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ): String? {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            for (t in texts) {
                if (device.hasObject(By.text(t)) || device.hasObject(By.textContains(t))) {
                    return t
                }
            }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        return null
    }

    /**
     * Opens Search from SkyMap, types [query], clicks the result row identified by its
     * [resultSubtitle] (never the EditText itself), and asserts `ObjectDetail` opened.
     */
    fun openObjectDetailViaSearch(
        device: UiDevice,
        query: String,
        resultSubtitle: String,
    ) {
        assertTrue("open Search from SkyMap", clickDesc(device, DESC_SEARCH))
        assertTrue("type '$query' into search field", setEdit(device, 0, query))
        val row = waitText(device, resultSubtitle, CONTENT_TIMEOUT_MS)
        assertNotNull("expected search result row with subtitle '$resultSubtitle' for query '$query'", row)
        row!!.click()
        SystemClock.sleep(CLICK_SETTLE_MS)
        assertText(device, "Rise / Transit / Set")
    }
}
