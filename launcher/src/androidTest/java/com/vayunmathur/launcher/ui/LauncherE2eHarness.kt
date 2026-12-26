package com.vayunmathur.launcher.ui

import android.app.UiAutomation
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.os.UserManager
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.launcher.data.LauncherItemEntity
import com.vayunmathur.launcher.data.LauncherRepository
import com.vayunmathur.launcher.domain.ContainerRef
import com.vayunmathur.launcher.domain.LauncherItemType
import com.vayunmathur.launcher.domain.toRaw
import com.vayunmathur.launcher.platform.ComponentKey
import com.vayunmathur.launcher.platform.DefaultGrid
import com.vayunmathur.launcher.platform.KEY_ADD_APPS_TO_HOME
import com.vayunmathur.launcher.platform.KEY_COLUMNS
import com.vayunmathur.launcher.platform.KEY_DRAWER_LIST_LAYOUT
import com.vayunmathur.launcher.platform.KEY_DRAWER_TWO_LINE
import com.vayunmathur.launcher.platform.KEY_HOTSEAT
import com.vayunmathur.launcher.platform.KEY_ICON_SCALE
import com.vayunmathur.launcher.platform.KEY_LAUNCH_COUNTS
import com.vayunmathur.launcher.platform.KEY_NOTIFICATION_DOTS
import com.vayunmathur.launcher.platform.KEY_ROWS
import com.vayunmathur.launcher.platform.KEY_SEEDED
import com.vayunmathur.launcher.platform.KEY_SHOW_LABELS
import com.vayunmathur.launcher.platform.KEY_THEMED_ICONS
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import java.io.IOException

/** Deterministic installed launchable app discovered on the target device. */
internal data class InstalledLaunchableApp(
    val componentName: ComponentName,
    val label: String,
    val profileSerial: Long,
    val isSystemApp: Boolean,
) {
    val key: ComponentKey get() = ComponentKey(componentName, profileSerial)

    fun toDesktopEntity(
        screen: Int = 0,
        cellX: Int = 0,
        cellY: Int = 0,
        title: String? = null,
        hidden: Boolean = false,
    ): LauncherItemEntity =
        LauncherItemEntity(
            itemType = LauncherItemType.APPLICATION,
            containerId = ContainerRef.Desktop.toRaw(),
            screen = screen,
            cellX = cellX,
            cellY = cellY,
            title = title,
            packageName = componentName.packageName,
            className = componentName.className,
            profileSerial = profileSerial,
            hidden = hidden,
        )

    fun toHotseatEntity(
        rank: Int,
        title: String? = null,
    ): LauncherItemEntity =
        LauncherItemEntity(
            itemType = LauncherItemType.APPLICATION,
            containerId = ContainerRef.Hotseat.toRaw(),
            rank = rank,
            title = title,
            packageName = componentName.packageName,
            className = componentName.className,
            profileSerial = profileSerial,
        )
}

/**
 * Shared offline-reliable E2E test harness for `:launcher` UiAutomator journeys.
 *
 * Uses monotonic [SystemClock.uptimeMillis] polling (zero wall-clock / random fixtures),
 * deterministic DataStore and repository state resets, and real installed launchable apps
 * discovered via [LauncherApps] so tests never depend on third-party apps or network access.
 */
internal object LauncherE2eHarness {
    const val CONTENT_TIMEOUT_MS = 15_000L
    const val SHORT_TIMEOUT_MS = 5_000L
    const val QUICK_TIMEOUT_MS = 2_000L
    const val SEARCH_PLACEHOLDER = "Search"
    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
    const val EDIT_TEXT_CLASS = "android.widget.EditText"
    const val SEEK_BAR_CLASS = "android.widget.SeekBar"

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation().uiAutomation.clearCache()
        }
    }

    fun instrumentation() = InstrumentationRegistry.getInstrumentation()

    fun context(): Context = instrumentation().targetContext

    fun pkg(): String = context().packageName

    fun device(): UiDevice = UiDevice.getInstance(instrumentation())

    fun repo(): LauncherRepository = LauncherRepository.get(context())

    fun dataStore(): DataStoreUtils = DataStoreUtils.getInstance(context())

    fun grantAllRequestedPermissions() {
        val inst = instrumentation()
        val ctx = inst.targetContext
        grantPermissions(inst.uiAutomation, ctx.packageManager, ctx.packageName)
    }

    private fun grantPermissions(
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
                // Ignored: assertions verify actual access.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (_: SecurityException) {
                // Appop missing on this release.
            } catch (_: IOException) {
                // Ignored.
            }
        }
    }

    /** Resets all launcher DataStore preferences to defaults and clears the workspace database. */
    fun resetToDefaults(
        clearWorkspace: Boolean = true,
        markSeeded: Boolean = true,
    ) = runBlocking {
        val ds = dataStore()
        ds.setLong(KEY_COLUMNS, DefaultGrid.columns.toLong())
        ds.setLong(KEY_ROWS, DefaultGrid.rows.toLong())
        ds.setLong(KEY_HOTSEAT, DefaultGrid.hotseatSlots.toLong())
        ds.setBoolean(KEY_SHOW_LABELS, true)
        ds.setDouble(KEY_ICON_SCALE, 1.0)
        ds.setBoolean(KEY_DRAWER_LIST_LAYOUT, false)
        ds.setBoolean(KEY_DRAWER_TWO_LINE, false)
        ds.setBoolean(KEY_ADD_APPS_TO_HOME, true)
        ds.setBoolean(KEY_NOTIFICATION_DOTS, true)
        ds.setBoolean(KEY_THEMED_ICONS, false)
        ds.setString(KEY_LAUNCH_COUNTS, "")
        ds.setBoolean(KEY_SEEDED, markSeeded)
        if (clearWorkspace) {
            clearDatabase()
        }
    }

    suspend fun clearDatabase() {
        val r = repo()
        r.getAll().forEach { r.remove(it.id) }
    }

    /**
     * Discovers real launchable activities in the primary user, sorted deterministically by
     * case-insensitive label then flattened component name.
     */
    fun discoverInstalledApps(): List<InstalledLaunchableApp> {
        val ctx = context()
        val launcherApps = ctx.getSystemService(LauncherApps::class.java)
        val userManager = ctx.getSystemService(UserManager::class.java)
        val primary = Process.myUserHandle()
        val serial = userManager.getSerialNumberForUser(primary)
        val pm = ctx.packageManager
        return launcherApps
            .getActivityList(null, primary)
            .mapNotNull { info ->
                val label =
                    info.label
                        ?.toString()
                        .orEmpty()
                        .trim()
                if (label.isEmpty()) return@mapNotNull null
                val isSystem =
                    runCatching {
                        val flags = pm.getApplicationInfo(info.componentName.packageName, 0).flags
                        flags and ApplicationInfo.FLAG_SYSTEM != 0
                    }.getOrDefault(true)
                InstalledLaunchableApp(
                    componentName = info.componentName,
                    label = label,
                    profileSerial = serial,
                    isSystemApp = isSystem,
                )
            }.sortedWith(
                compareBy<InstalledLaunchableApp, String>(String.CASE_INSENSITIVE_ORDER) { it.label }
                    .thenBy { it.componentName.flattenToString() },
            )
    }

    /** Returns the Settings app if installed, otherwise the first deterministic system app. */
    fun pickSystemApp(apps: List<InstalledLaunchableApp>): InstalledLaunchableApp {
        val preferred =
            apps.firstOrNull {
                it.isSystemApp && it.label.equals("Settings", ignoreCase = true)
            }
        return preferred
            ?: apps.firstOrNull { it.isSystemApp }
            ?: apps.first()
    }

    /** Returns `:launcher` itself (guaranteed non-system, uninstallable) or another non-system app. */
    fun pickRemovableApp(apps: List<InstalledLaunchableApp>): InstalledLaunchableApp {
        val selfPkg = pkg()
        return apps.firstOrNull { it.componentName.packageName == selfPkg && !it.isSystemApp }
            ?: apps.firstOrNull { !it.isSystemApp }
            ?: error("Expected at least one non-system app (including $selfPkg) on emulator")
    }

    /** Launches `MainActivity` fresh and waits for the app window to enter the foreground. */
    fun launchHome(
        device: UiDevice = device(),
        waitForLabel: String? = null,
    ) {
        grantAllRequestedPermissions()
        val ctx = context()
        val packageName = ctx.packageName
        val intent = ctx.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        assertTrue(
            "launcher did not come to foreground",
            device.wait(Until.hasObject(By.pkg(packageName)), CONTENT_TIMEOUT_MS),
        )
        device.waitForIdle(QUICK_TIMEOUT_MS)
        if (waitForLabel != null) {
            assertNotNull(
                "workspace did not finish loading expected label '$waitForLabel'",
                waitText(device, waitForLabel, CONTENT_TIMEOUT_MS),
            )
        } else {
            // Wait past Route.Loading so HomeContent's gesture root is mounted.
            waitUntil(CONTENT_TIMEOUT_MS) {
                device.currentPackageName == packageName
            }
            SystemClock.sleep(500L)
        }
    }

    fun openDrawerBySwipe(device: UiDevice): Boolean {
        val width = device.displayWidth
        val height = device.displayHeight
        repeat(3) {
            device.swipe(width / 2, (height * 0.80).toInt(), width / 2, (height * 0.25).toInt(), 18)
            if (waitText(device, SEARCH_PLACEHOLDER, SHORT_TIMEOUT_MS) != null) return true
            SystemClock.sleep(400L)
        }
        return false
    }

    fun closeDrawerBySwipeDown(device: UiDevice): Boolean {
        val width = device.displayWidth
        val height = device.displayHeight
        repeat(3) {
            device.swipe(width / 2, (height * 0.30).toInt(), width / 2, (height * 0.88).toInt(), 18)
            if (waitTextGone(device, SEARCH_PLACEHOLDER, SHORT_TIMEOUT_MS)) return true
            SystemClock.sleep(400L)
        }
        return false
    }

    /**
     * Long-presses an empty area of the workspace (bottom-middle above the hotseat, where seeded
     * top-row tests keep cells vacant) and waits for [WorkspaceOptionsContent] to appear.
     */
    fun openWorkspaceOptions(device: UiDevice): Boolean {
        val width = device.displayWidth
        val height = device.displayHeight
        val candidates =
            listOf(
                (width * 0.50).toInt() to (height * 0.68).toInt(),
                (width * 0.78).toInt() to (height * 0.68).toInt(),
                (width * 0.50).toInt() to (height * 0.52).toInt(),
            )
        for ((x, y) in candidates) {
            longPressPoint(device, x, y)
            if (waitText(device, "Home settings", SHORT_TIMEOUT_MS) != null) return true
            // If an item menu opened instead, dismiss it before trying the next candidate.
            if (device.hasObject(By.text("App info")) || device.hasObject(By.text("Uninstall"))) {
                device.pressBack()
                SystemClock.sleep(300L)
            }
        }
        return false
    }

    fun openHomeSettingsFromWorkspace(device: UiDevice): Boolean {
        if (!openWorkspaceOptions(device)) return false
        val entry = waitText(device, "Home settings", SHORT_TIMEOUT_MS) ?: return false
        entry.click()
        return waitText(device, "Columns", CONTENT_TIMEOUT_MS) != null
    }

    fun longPressPoint(
        device: UiDevice,
        x: Int,
        y: Int,
    ) {
        device.swipe(x, y, x, y, 120)
        SystemClock.sleep(400L)
    }

    fun longPressObject(
        device: UiDevice,
        target: UiObject2,
    ) {
        val b = target.visibleBounds
        longPressPoint(device, b.centerX(), b.centerY())
    }

    fun swipeToNextPage(device: UiDevice) {
        val width = device.displayWidth
        val height = device.displayHeight
        device.swipe((width * 0.85).toInt(), height / 2, (width * 0.15).toInt(), height / 2, 18)
        SystemClock.sleep(600L)
    }

    fun swipeToPrevPage(device: UiDevice) {
        val width = device.displayWidth
        val height = device.displayHeight
        device.swipe((width * 0.15).toInt(), height / 2, (width * 0.85).toInt(), height / 2, 18)
        SystemClock.sleep(600L)
    }

    /** Scrolls a vertical scrollable container (e.g. Home settings) until [text] is visible. */
    fun scrollToText(
        device: UiDevice,
        text: String,
        maxSwipes: Int = 6,
    ): UiObject2? {
        waitText(device, text, QUICK_TIMEOUT_MS)?.let { return it }
        val width = device.displayWidth
        val height = device.displayHeight
        repeat(maxSwipes) {
            device.swipe(width / 2, (height * 0.78).toInt(), width / 2, (height * 0.25).toInt(), 20)
            SystemClock.sleep(300L)
            clearAccessibilityCache()
            device.findObject(By.text(text))?.let { return it }
        }
        // Try scrolling back up in case we started partway down.
        repeat(maxSwipes) {
            device.swipe(width / 2, (height * 0.28).toInt(), width / 2, (height * 0.80).toInt(), 20)
            SystemClock.sleep(300L)
            clearAccessibilityCache()
            device.findObject(By.text(text))?.let { return it }
        }
        return null
    }

    fun waitSelector(
        device: UiDevice,
        selector: BySelector,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(selector)?.let { return it }
            SystemClock.sleep(150L)
        }
        clearAccessibilityCache()
        return device.findObject(selector)
    }

    fun waitText(
        device: UiDevice,
        text: String,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? = waitSelector(device, By.text(text), timeout)

    fun waitTextContains(
        device: UiDevice,
        part: String,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? = waitSelector(device, By.textContains(part), timeout)

    fun waitDesc(
        device: UiDevice,
        desc: String,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? = waitSelector(device, By.desc(desc), timeout)

    fun waitTextGone(
        device: UiDevice,
        text: String,
        timeout: Long = SHORT_TIMEOUT_MS,
    ): Boolean = waitUntil(timeout) { !device.hasObject(By.text(text)) }

    fun findSearchEditText(
        device: UiDevice,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? =
        waitSelector(device, By.clazz(EDIT_TEXT_CLASS), timeout)
            ?: waitDesc(device, SEARCH_PLACEHOLDER, timeout)

    fun setSearchQuery(
        device: UiDevice,
        query: String,
    ): Boolean {
        if (query.isEmpty()) {
            clearAccessibilityCache()
            val clearButton =
                device.findObject(By.clickable(true).hasDescendant(By.desc("Close")))
                    ?: device.findObject(By.desc("Close"))
            if (clearButton != null) {
                clearButton.click()
                SystemClock.sleep(400L)
                return true
            }
        }
        val field = findSearchEditText(device) ?: return false
        field.click()
        SystemClock.sleep(200L)
        if (query.isEmpty()) {
            field.clear()
        } else {
            field.setText(query)
        }
        SystemClock.sleep(400L)
        return true
    }

    /**
     * Presses Back to dismiss a sheet or overlay. When a search field had focus, the first Back
     * press may dismiss only the IME, so retries once if [goneSelector] is still present.
     */
    fun dismissWithBack(
        device: UiDevice,
        goneSelector: BySelector,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ): Boolean {
        repeat(2) {
            device.pressBack()
            if (waitUntil(timeoutMs) { !device.hasObject(goneSelector) }) return true
        }
        return false
    }

    /** Finds a SettingsSwitchRow node by its title text (merged toggleable semantics node). */
    fun findSwitchRow(
        device: UiDevice,
        title: String,
    ): UiObject2? {
        scrollToText(device, title) ?: return null
        clearAccessibilityCache()
        return device.findObject(By.checkable(true).hasDescendant(By.text(title)))
            ?: device.findObjects(By.checkable(true)).firstOrNull { node ->
                node.text?.contains(title) == true || node.findObject(By.text(title)) != null
            }
            ?: device.findObject(By.text(title))
    }

    fun waitUntil(
        timeoutMs: Long,
        stepMs: Long = 100L,
        predicate: () -> Boolean,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (predicate()) return true
            SystemClock.sleep(stepMs)
        }
        clearAccessibilityCache()
        return predicate()
    }
}
