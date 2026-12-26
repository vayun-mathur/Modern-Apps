package com.vayunmathur.logviewer.ui

import android.app.Instrumentation
import android.app.UiAutomation
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.logviewer.R
import com.vayunmathur.logviewer.intents.ErrorReportActivity
import com.vayunmathur.logviewer.intents.LogViewerIntents
import com.vayunmathur.logviewer.intents.LogcatActivity
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.GZIPOutputStream

/**
 * Shared UiAutomator + instrumentation harness for `:logviewer` E2E tests.
 *
 * Uses [UiDevice] polling rather than Compose Espresso rules because Espresso's
 * idle-sync reflects on removed hidden `InputManager` APIs on current Android
 * emulator images. Deadlines use monotonic [SystemClock.uptimeMillis] rather
 * than wall-clock time so tests stay deterministic.
 */
internal object LogViewerE2eHarness {
    const val TIMEOUT_MS = 20_000L
    const val SHORT_TIMEOUT_MS = 4_000L
    const val GATE_TIMEOUT_MS = 3_000L
    const val SETTLE_MS = 350L
    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
    const val EDIT_TEXT_CLASS = "android.widget.EditText"

    // Icon contentDescriptions from library/ui/icons.tsv.
    const val DESC_SEARCH = "Search"
    const val DESC_SHARE = "Share"
    const val DESC_CLOSE = "Close"
    const val DESC_CLEAR = "Clear"
    const val DESC_ZOOM_IN = "Increase size"
    const val DESC_ZOOM_OUT = "Decrease size"

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    fun instrumentation(): Instrumentation = InstrumentationRegistry.getInstrumentation()

    fun device(): UiDevice = UiDevice.getInstance(instrumentation())

    fun targetContext(): Context = instrumentation().targetContext

    fun packageName(): String = targetContext().packageName

    fun str(
        resId: Int,
        vararg args: Any,
    ): String = if (args.isEmpty()) targetContext().getString(resId) else targetContext().getString(resId, *args)

    fun grantAllRequestedPermissions() {
        val inst = instrumentation()
        val ctx = inst.targetContext
        val pkg = ctx.packageName
        val ua: UiAutomation = inst.uiAutomation
        val info =
            try {
                ctx.packageManager.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $pkg not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            runShellBestEffort(ua, "pm grant $pkg $permission")
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            runShellBestEffort(ua, command.format(pkg))
        }
    }

    fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation().uiAutomation.clearCache()
        }
    }

    private fun runShellBestEffort(
        uiAutomation: UiAutomation,
        command: String,
    ) {
        try {
            uiAutomation.executeShellCommand(command).close()
        } catch (_: SecurityException) {
            // Not grantable/revocable on this build.
        } catch (_: IOException) {
            // Shell pipe unavailable.
        }
    }

    fun logcatIntent(targetPackage: String? = null): Intent {
        val ctx = targetContext()
        val action =
            if (targetPackage == null) {
                LogViewerIntents.ACTION_LOGCAT
            } else {
                LogViewerIntents.ACTION_PKG_LOGCAT
            }
        return Intent(ctx, LogcatActivity::class.java)
            .setAction(action)
            .apply {
                if (targetPackage != null) putExtra(Intent.EXTRA_PACKAGE_NAME, targetPackage)
            }
    }

    fun errorReportIntent(
        message: String,
        title: String? = null,
        errorType: String? = null,
        showReportButton: Boolean = false,
        sourcePackage: String? = null,
    ): Intent {
        val ctx = targetContext()
        return Intent(LogViewerIntents.ACTION_ERROR_REPORT)
            .setComponent(ComponentName(ctx.packageName, ErrorReportActivity::class.java.name))
            .putExtra(LogViewerIntents.EXTRA_GZIPPED_MESSAGE, gzip(message))
            .putExtra(LogViewerIntents.EXTRA_SHOW_REPORT_BUTTON, showReportButton)
            .apply {
                if (title != null) putExtra(Intent.EXTRA_TITLE, title)
                if (errorType != null) putExtra(LogViewerIntents.EXTRA_ERROR_TYPE, errorType)
                if (sourcePackage != null) {
                    val appInfo =
                        try {
                            ctx.packageManager.getApplicationInfo(sourcePackage, 0)
                        } catch (_: PackageManager.NameNotFoundException) {
                            ApplicationInfo().apply { packageName = sourcePackage }
                        }
                    putExtra(LogViewerIntents.EXTRA_SOURCE_APP_INFO, appInfo)
                }
            }
    }

    fun gzip(text: String): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(text.toByteArray(Charsets.UTF_8)) }
        return out.toByteArray()
    }

    fun assertGateAbsent(device: UiDevice) {
        assertNull(
            "unexpected permission gate showing",
            findTextOrNull(device, PERMISSION_GATE_TITLE, GATE_TIMEOUT_MS),
        )
    }

    fun findTextOrNull(
        device: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(By.text(text))?.let { return it }
            SystemClock.sleep(150L)
        }
        clearAccessibilityCache()
        return device.findObject(By.text(text))
    }

    fun waitText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val node = findTextOrNull(device, text, timeoutMs)
        assertNotNull("never appeared: '$text'", node)
        return requireNotNull(node)
    }

    fun waitTextContains(
        device: UiDevice,
        part: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(By.textContains(part))?.let { return it }
            SystemClock.sleep(150L)
        }
        clearAccessibilityCache()
        val node = device.findObject(By.textContains(part))
        assertNotNull("never appeared (contains): '$part'", node)
        return requireNotNull(node)
    }

    fun waitDesc(
        device: UiDevice,
        desc: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(By.desc(desc))?.let { return it }
            SystemClock.sleep(150L)
        }
        clearAccessibilityCache()
        val node = device.findObject(By.desc(desc))
        assertNotNull("never appeared (desc): '$desc'", node)
        return requireNotNull(node)
    }

    fun waitTextGone(
        device: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (!device.hasObject(By.text(text))) return
            SystemClock.sleep(150L)
        }
        clearAccessibilityCache()
        assertTrue("expected '$text' to disappear", !device.hasObject(By.text(text)))
    }

    fun findClickableWithText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(By.clickable(true).text(text))?.let { return it }
            device.findObject(By.clickable(true).hasDescendant(By.text(text)))?.let { return it }
            device.findObject(By.text(text))?.let { return it }
            SystemClock.sleep(150L)
        }
        throw AssertionError("clickable text never appeared: '$text'")
    }

    fun findClickableWithDesc(
        device: UiDevice,
        desc: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(By.clickable(true).desc(desc))?.let { return it }
            device.findObject(By.clickable(true).hasDescendant(By.desc(desc)))?.let { return it }
            device.findObject(By.desc(desc))?.let { return it }
            SystemClock.sleep(150L)
        }
        throw AssertionError("clickable desc never appeared: '$desc'")
    }

    fun clickText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        val target = findClickableWithText(device, text, timeoutMs)
        clickNode(device, target)
    }

    fun clickDesc(
        device: UiDevice,
        desc: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        val target = findClickableWithDesc(device, desc, timeoutMs)
        clickNode(device, target)
    }

    fun clickNode(
        device: UiDevice,
        node: UiObject2,
    ) {
        if (node.isClickable) {
            node.click()
        } else {
            val bounds = node.visibleBounds
            device.click(bounds.centerX(), bounds.centerY())
        }
        SystemClock.sleep(SETTLE_MS)
    }

    fun openFilterDialog(device: UiDevice) {
        clickDesc(device, DESC_SEARCH)
        waitText(device, str(R.string.set_filter))
    }

    fun fillFirstEditText(
        device: UiDevice,
        value: String,
    ) {
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
        var field: UiObject2? = null
        while (SystemClock.uptimeMillis() < deadline && field == null) {
            clearAccessibilityCache()
            field = device.findObjects(By.clazz(EDIT_TEXT_CLASS)).firstOrNull()
            if (field == null) SystemClock.sleep(150L)
        }
        assertNotNull("no EditText appeared", field)
        val target = requireNotNull(field)
        target.click()
        target.setText(value)
        SystemClock.sleep(SETTLE_MS)
    }

    fun readClipboardText(): String? {
        var result: String? = null
        instrumentation().runOnMainSync {
            val clipboard = targetContext().getSystemService(ClipboardManager::class.java)
            val clip = clipboard?.primaryClip
            if (clip != null && clip.itemCount > 0) {
                result = clip.getItemAt(0).coerceToText(targetContext()).toString()
            }
        }
        return result
    }

    fun clearClipboard() {
        instrumentation().runOnMainSync {
            val clipboard = targetContext().getSystemService(ClipboardManager::class.java)
            clipboard?.clearPrimaryClip()
        }
    }

    fun waitClipboardContains(
        expectedSubstring: String,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ): String {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        var last: String? = null
        while (SystemClock.uptimeMillis() < deadline) {
            last = readClipboardText()
            if (last != null && last.contains(expectedSubstring)) return last
            SystemClock.sleep(150L)
        }
        throw AssertionError("clipboard never contained '$expectedSubstring'; last='$last'")
    }

    fun <T : android.app.Activity> waitDestroyed(
        scenario: ActivityScenario<T>,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (scenario.state == Lifecycle.State.DESTROYED) return
            SystemClock.sleep(150L)
        }
        throw AssertionError("expected activity to finish (DESTROYED), still in ${scenario.state}")
    }

    fun swipeUp(device: UiDevice) {
        val x = device.displayWidth / 2
        device.swipe(x, (device.displayHeight * 0.75).toInt(), x, (device.displayHeight * 0.25).toInt(), 20)
        SystemClock.sleep(SETTLE_MS)
    }

    fun swipeDown(device: UiDevice) {
        val x = device.displayWidth / 2
        device.swipe(x, (device.displayHeight * 0.25).toInt(), x, (device.displayHeight * 0.75).toInt(), 20)
        SystemClock.sleep(SETTLE_MS)
    }

    fun scrollUntilTextContains(
        device: UiDevice,
        part: String,
        maxSwipes: Int = 10,
    ): UiObject2 {
        repeat(maxSwipes) {
            clearAccessibilityCache()
            device.findObject(By.textContains(part))?.let { return it }
            swipeUp(device)
        }
        return waitTextContains(device, part, SHORT_TIMEOUT_MS)
    }

    fun returnToPackage(
        device: UiDevice,
        pkg: String,
        maxBacks: Int = 3,
    ) {
        repeat(maxBacks) {
            if (device.currentPackageName == pkg) return
            device.pressBack()
            device.wait(Until.hasObject(By.pkg(pkg)), SHORT_TIMEOUT_MS)
        }
    }
}
