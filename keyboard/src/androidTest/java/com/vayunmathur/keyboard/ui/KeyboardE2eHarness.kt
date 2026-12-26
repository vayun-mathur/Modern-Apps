package com.vayunmathur.keyboard.ui

import android.app.UiAutomation
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PersistableBundle
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.keyboard.data.KeyboardPrefs
import com.vayunmathur.keyboard.data.KeyboardSettings
import com.vayunmathur.keyboard.domain.KeyboardLayouts
import com.vayunmathur.keyboard.platform.ime.KeyboardService
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/**
 * Shared UiAutomator harness for `:keyboard` instrumented E2E suites.
 *
 * Uses UiDevice polling rather than compose-test's Espresso idle-sync (which reflects on
 * hidden InputManager APIs removed on current Android releases). All fixture values are
 * deterministic and offline-only.
 */
internal object KeyboardE2eHarness {
    const val CONTENT_TIMEOUT_MS = 15_000L
    const val SHORT_TIMEOUT_MS = 5_000L
    const val GATE_TIMEOUT_MS = 5_000L
    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
    const val EDIT_TEXT_CLASS = "android.widget.EditText"
    const val SEEK_BAR_CLASS = "android.widget.SeekBar"

    private const val POLL_INTERVAL_MS = 150L
    private const val SETTLE_MS = 400L
    private const val MAX_SCROLL_SWIPES = 7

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

    fun targetContext(): Context = InstrumentationRegistry.getInstrumentation().targetContext

    fun packageName(): String = targetContext().packageName

    /** Reset all persisted keyboard settings and cached clips to clean defaults. */
    fun resetDefaults(clearSystemClipboard: Boolean = false) {
        val ctx = targetContext()
        val ds = KeyboardPrefs.openDataStore(ctx)
        val keys = KeyboardSettings.Keys
        runBlocking {
            ds.setBoolean(keys.HAPTIC, true)
            ds.setBoolean(keys.SOUND, false)
            ds.setBoolean(keys.AUTO_CAP, true)
            ds.setBoolean(keys.DOUBLE_SPACE_PERIOD, true)
            ds.setBoolean(keys.SHOW_SUGGESTIONS, true)
            ds.setBoolean(keys.AUTO_CORRECT, false)
            ds.setBoolean(keys.NUMBER_ROW, true)
            ds.setBoolean(keys.CLIPBOARD, true)
            ds.setDouble(keys.KEY_HEIGHT, KeyboardSettings.DEFAULT_KEY_HEIGHT_SCALE.toDouble())
            ds.setString(keys.ACTIVE_LAYOUT, KeyboardLayouts.DEFAULT.id)
            ds.setString(keys.EMOJI_RECENTS, "")
            ds.setString(keys.CLIPS, "")
            ds.snapshot()
        }
        runCatching { File(ctx.cacheDir, "clips").deleteRecursively() }
        if (clearSystemClipboard) clearClipboard()
    }

    fun grantAllRequestedPermissions() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val uiAutomation = instrumentation.uiAutomation
        val context = instrumentation.targetContext
        val packageManager = context.packageManager
        val pkg = context.packageName
        grantAllRequestedPermissions(uiAutomation, packageManager, pkg)
    }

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
                // Shell pipe failed; downstream assertions surface missing access.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (_: SecurityException) {
                // Appop absent on this Android release.
            } catch (_: IOException) {
                // Shell pipe failed.
            }
        }
    }

    fun launch(device: UiDevice) {
        grantAllRequestedPermissions()
        val context = targetContext()
        val pkg = context.packageName
        val intent = context.packageManager.getLaunchIntentForPackage(pkg)
        assertNotNull("no launcher intent for $pkg", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        device.wait(Until.hasObject(By.pkg(pkg)), CONTENT_TIMEOUT_MS)
        assertNotNull(
            "keyboard setup screen never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text("Enable keyboard")), CONTENT_TIMEOUT_MS),
        )
    }

    fun relaunch(device: UiDevice) = launch(device)

    fun waitFor(
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(selector)?.let { return it }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        clearAccessibilityCache()
        return device.findObject(selector)
    }

    fun waitCondition(
        timeoutMs: Long = SHORT_TIMEOUT_MS,
        predicate: () -> Boolean,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (predicate()) return true
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        clearAccessibilityCache()
        return predicate()
    }

    fun isInSafeViewport(
        device: UiDevice,
        obj: UiObject2,
    ): Boolean {
        val bounds = obj.visibleBounds
        val minY = (device.displayHeight * 0.12f).toInt()
        val maxY = (device.displayHeight * 0.85f).toInt()
        return bounds.height() > 0 && bounds.centerY() in minY..maxY
    }

    fun swipeScrollDown(device: UiDevice) {
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * 0.76f).toInt()
        val endY = (device.displayHeight * 0.30f).toInt()
        device.swipe(x, startY, x, endY, 18)
        SystemClock.sleep(SETTLE_MS)
    }

    fun swipeScrollUp(device: UiDevice) {
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * 0.28f).toInt()
        val endY = (device.displayHeight * 0.78f).toInt()
        device.swipe(x, startY, x, endY, 18)
        SystemClock.sleep(SETTLE_MS)
    }

    fun scrollToTop(device: UiDevice) {
        repeat(MAX_SCROLL_SWIPES) {
            val top = device.findObject(By.text("Enable keyboard"))
            if (top != null && isInSafeViewport(device, top)) return
            swipeScrollUp(device)
        }
    }

    /** Scroll vertically until [selector] is visible inside the safe clickable viewport. */
    fun scrollTo(
        device: UiDevice,
        selector: BySelector,
    ): UiObject2? {
        clearAccessibilityCache()
        device.findObject(selector)?.takeIf { isInSafeViewport(device, it) }?.let { return it }
        repeat(MAX_SCROLL_SWIPES) {
            swipeScrollDown(device)
            clearAccessibilityCache()
            device.findObject(selector)?.takeIf { isInSafeViewport(device, it) }?.let { return it }
        }
        scrollToTop(device)
        clearAccessibilityCache()
        device.findObject(selector)?.takeIf { isInSafeViewport(device, it) }?.let { return it }
        repeat(MAX_SCROLL_SWIPES) {
            swipeScrollDown(device)
            clearAccessibilityCache()
            device.findObject(selector)?.takeIf { isInSafeViewport(device, it) }?.let { return it }
        }
        clearAccessibilityCache()
        return device.findObject(selector)
    }

    fun scrollToText(
        device: UiDevice,
        text: String,
    ): UiObject2? = scrollTo(device, By.text(text))

    fun scrollToEditText(device: UiDevice): UiObject2? {
        scrollToText(device, "Try the keyboard here")
        return device.findObjects(By.clazz(EDIT_TEXT_CLASS)).firstOrNull()
    }

    /** Find the checkable `SettingsSwitchRow` node for [title]. */
    fun findSwitchRow(
        device: UiDevice,
        title: String,
    ): UiObject2? {
        device.findObject(By.checkable(true).text(title))?.let { return it }
        device.findObject(By.checkable(true).textContains(title))?.let { return it }
        device.findObject(By.checkable(true).hasDescendant(By.text(title)))?.let { return it }
        var cur: UiObject2? = device.findObject(By.text(title))
        repeat(4) {
            if (cur == null) return@repeat
            if (cur.isCheckable) return cur
            cur = cur.parent
        }
        return null
    }

    fun isSwitchChecked(
        device: UiDevice,
        title: String,
    ): Boolean {
        assertNotNull("switch '$title' not found on setup screen", scrollToText(device, title))
        val row = findSwitchRow(device, title)
        assertNotNull("checkable switch node not found for '$title'", row)
        return row!!.isChecked
    }

    fun toggleSwitch(
        device: UiDevice,
        title: String,
    ): Boolean {
        assertNotNull("switch '$title' not found on setup screen", scrollToText(device, title))
        val row = findSwitchRow(device, title)
        assertNotNull("checkable switch node not found for '$title'", row)
        val before = row!!.isChecked
        row.click()
        val flipped =
            waitCondition(SHORT_TIMEOUT_MS) {
                findSwitchRow(device, title)?.isChecked == !before
            }
        assertTrue("switch '$title' did not flip from $before", flipped)
        return !before
    }

    fun shell(command: String): String {
        val uiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation
        return try {
            val pfd = uiAutomation.executeShellCommand(command)
            FileInputStream(pfd.fileDescriptor).use { it.readBytes().decodeToString().trim() }
        } catch (_: Exception) {
            ""
        }
    }

    /** Resolve this package's IME id even when not yet enabled (`ime list -a -s`). */
    fun resolveImeId(): String {
        val pkg = packageName()
        val listed =
            shell("ime list -a -s")
                .lineSequence()
                .map { it.trim() }
                .firstOrNull { it.startsWith("$pkg/") }
        return listed ?: ComponentName(targetContext(), KeyboardService::class.java).flattenToShortString()
    }

    fun currentDefaultIme(): String =
        shell("settings get secure default_input_method").takeUnless { it == "null" }.orEmpty()

    fun enabledImeIds(): Set<String> =
        shell("ime list -s")
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

    /**
     * Enable and select this IME via shell for the duration of [block], restoring the
     * host's previous default IME on exit.
     */
    fun withSelectedIme(
        device: UiDevice,
        block: (imeId: String) -> Unit,
    ) {
        val imeId = resolveImeId()
        val previousDefault = currentDefaultIme()
        try {
            shell("ime enable $imeId")
            shell("ime set $imeId")
            waitCondition(SHORT_TIMEOUT_MS) {
                currentDefaultIme().contains(packageName())
            }
            block(imeId)
        } finally {
            runCatching {
                if (isImeVisible(device)) {
                    device.pressBack()
                    SystemClock.sleep(SETTLE_MS)
                }
            }
            if (previousDefault.isNotBlank() && !previousDefault.contains(packageName())) {
                shell("ime set $previousDefault")
            }
        }
    }

    /** True only when our IME window itself is rendered (not merely SetupScreen text). */
    fun isImeVisible(device: UiDevice): Boolean =
        device.hasObject(By.desc("Insert space")) ||
            device.hasObject(By.text("?123")) ||
            device.hasObject(By.text("Clear all")) ||
            device.hasObject(By.desc("Close emoji search"))

    /** Scroll to the try field, focus it, and wait for our IME window to appear. */
    fun focusTryFieldAndAwaitIme(device: UiDevice): Boolean {
        val field = scrollToEditText(device)
        assertNotNull("try field never appeared on setup screen", field)
        field!!.click()
        return waitCondition(8_000L) { isImeVisible(device) }
    }

    /** Find an object located in the IME region (lower portion of the display). */
    fun findImeObject(
        device: UiDevice,
        selector: BySelector,
    ): UiObject2? {
        clearAccessibilityCache()
        val minTop = (device.displayHeight * 0.30f).toInt()
        return device
            .findObjects(selector)
            .filter { it.visibleBounds.top >= minTop }
            .maxByOrNull { it.visibleBounds.top }
            ?: device.findObject(selector)
    }

    fun tapImeKey(
        device: UiDevice,
        label: String,
    ): Boolean {
        val key = findImeObject(device, By.text(label)) ?: return false
        key.click()
        SystemClock.sleep(180L)
        return true
    }

    fun tapImeDesc(
        device: UiDevice,
        desc: String,
    ): Boolean {
        val key = findImeObject(device, By.desc(desc)) ?: return false
        key.click()
        SystemClock.sleep(220L)
        return true
    }

    fun longPressObject(
        device: UiDevice,
        obj: UiObject2,
    ) {
        val b = obj.visibleBounds
        device.swipe(b.centerX(), b.centerY(), b.centerX(), b.centerY(), 120)
        SystemClock.sleep(500L)
    }

    fun setClipboardText(
        text: String,
        sensitive: Boolean = false,
    ) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        instrumentation.runOnMainSync {
            val cm = ctx.getSystemService(ClipboardManager::class.java) ?: return@runOnMainSync
            val clip = ClipData.newPlainText("e2e", text)
            if (sensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                clip.description.extras =
                    PersistableBundle().apply {
                        putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                    }
            }
            cm.setPrimaryClip(clip)
        }
        SystemClock.sleep(SETTLE_MS)
    }

    fun clearClipboard() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        instrumentation.runOnMainSync {
            val cm = ctx.getSystemService(ClipboardManager::class.java) ?: return@runOnMainSync
            runCatching { cm.clearPrimaryClip() }
        }
    }

    fun readTryFieldText(device: UiDevice): String {
        clearAccessibilityCache()
        return device
            .findObjects(By.clazz(EDIT_TEXT_CLASS))
            .firstOrNull()
            ?.text
            .orEmpty()
    }

    fun returnToApp(device: UiDevice) {
        val pkg = packageName()
        repeat(3) {
            if (device.currentPackageName == pkg && device.hasObject(By.text("Enable keyboard"))) return
            device.pressBack()
            SystemClock.sleep(SETTLE_MS)
        }
        if (device.currentPackageName != pkg) {
            launch(device)
        }
    }
}
