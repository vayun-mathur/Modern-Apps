package com.vayunmathur.measure.ui

import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.util.LocalSnackbarHostState
import com.vayunmathur.measure.data.MeasurePreferences
import com.vayunmathur.measure.data.MeasurePrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException

/**
 * Shared UiAutomator E2E harness for `:measure`.
 *
 * Uses [UiDevice] polling rather than Compose Espresso rules because Compose's
 * Espresso idle-sync reflects on hidden `InputManager` APIs absent on current
 * Android releases. For deterministic state-driven composable E2E tests,
 * [composeInActivity] hosts the real Compose content inside [ComponentActivity]
 * (registered by `ui-test-manifest` in the `dev` variant) and drives it with
 * real [UiDevice] touch/semantics queries.
 */
internal class MeasureE2eHarness {
    val instrumentation: Instrumentation
        get() = InstrumentationRegistry.getInstrumentation()

    val device: UiDevice
        get() = UiDevice.getInstance(instrumentation)

    val targetContext: Context
        get() = instrumentation.targetContext

    val packageName: String
        get() = targetContext.packageName

    fun resetPreferences() {
        runBlocking {
            DataStoreUtils.getInstance(targetContext).removeKeys(ALL_PREF_KEYS)
        }
    }

    fun readPreferences(): MeasurePreferences =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                MeasurePrefs(targetContext, scope).loadAwait()
            } finally {
                scope.cancel()
            }
        }

    fun grantAllRequestedPermissions() {
        val uiAutomation = instrumentation.uiAutomation
        val pm = targetContext.packageManager
        val info =
            try {
                pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            execShellQuiet(uiAutomation, "pm grant $packageName $permission")
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            execShellQuiet(uiAutomation, command.format(packageName))
        }
    }

    fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.clearCache()
        }
    }

    fun launch(grantPermissions: Boolean = true) {
        if (grantPermissions) {
            grantAllRequestedPermissions()
        }
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertTrue(
            "app package $packageName never appeared in foreground",
            device.wait(Until.hasObject(By.pkg(packageName)), CONTENT_TIMEOUT_MS),
        )
    }

    fun launchAction(
        action: String,
        grantPermissions: Boolean = true,
    ) {
        if (grantPermissions) {
            grantAllRequestedPermissions()
        }
        val intent =
            Intent(action).apply {
                setPackage(packageName)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        targetContext.startActivity(intent)
        assertTrue(
            "app package $packageName never appeared for action $action",
            device.wait(Until.hasObject(By.pkg(packageName)), CONTENT_TIMEOUT_MS),
        )
    }

    fun relaunch() = launch(grantPermissions = true)

    fun composeInActivity(content: @Composable () -> Unit): ActivityScenario<ComponentActivity> {
        val scenario = ActivityScenario.launch(ComponentActivity::class.java)
        scenario.onActivity { activity ->
            activity.setContent {
                DynamicTheme {
                    val snackbarHostState = remember { SnackbarHostState() }
                    CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            content()
                            SnackbarHost(
                                hostState = snackbarHostState,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }
                }
            }
        }
        assertTrue(
            "ComponentActivity never entered foreground for $packageName",
            device.wait(Until.hasObject(By.pkg(packageName)), CONTENT_TIMEOUT_MS),
        )
        return scenario
    }

    fun findObjectPolling(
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

    fun waitText(
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? = findObjectPolling(By.text(text), timeoutMs)

    fun waitTextContains(
        part: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? = findObjectPolling(By.textContains(part), timeoutMs)

    fun waitDesc(
        desc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? = findObjectPolling(By.desc(desc), timeoutMs)

    fun waitDescContains(
        part: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? = findObjectPolling(By.descContains(part), timeoutMs)

    fun assertText(
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitText(text, timeoutMs)
        assertNotNull("expected text '$text'", obj)
        return obj!!
    }

    fun assertTextContains(
        part: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitTextContains(part, timeoutMs)
        assertNotNull("expected text containing '$part'", obj)
        return obj!!
    }

    fun assertDesc(
        desc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitDesc(desc, timeoutMs)
        assertNotNull("expected contentDescription '$desc'", obj)
        return obj!!
    }

    fun assertDescContains(
        part: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitDescContains(part, timeoutMs)
        assertNotNull("expected contentDescription containing '$part'", obj)
        return obj!!
    }

    fun assertNoText(
        text: String,
        timeoutMs: Long = ABSENT_TIMEOUT_MS,
    ) {
        val gone =
            waitUntil(timeoutMs) {
                device.findObject(By.text(text)) == null
            }
        assertTrue("expected text '$text' to be absent", gone)
    }

    fun assertNoTextImmediate(
        text: String,
        timeoutMs: Long = GATE_TIMEOUT_MS,
    ) {
        assertNull(
            "unexpected text '$text'",
            waitText(text, timeoutMs),
        )
    }

    fun assertInForeground() {
        assertEquals(packageName, device.currentPackageName)
    }

    fun clickText(
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val obj = assertText(text, timeoutMs)
        obj.click()
        device.waitForIdle(IDLE_TIMEOUT_MS)
    }

    fun clickDesc(
        desc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val obj = assertDesc(desc, timeoutMs)
        obj.click()
        device.waitForIdle(IDLE_TIMEOUT_MS)
    }

    /**
     * Taps a bottom-bar tab by [label]. When the active screen's top-bar title shares the
     * same text (e.g. "Compass", "Level", "Ruler", "Measure"), picks the bottom-most match.
     */
    fun clickBottomTab(
        label: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        var matches: List<UiObject2> = emptyList()
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            matches = device.findObjects(By.pkg(packageName).text(label))
            if (matches.isNotEmpty()) break
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        assertTrue("bottom tab '$label' not found", matches.isNotEmpty())
        val tab = matches.maxByOrNull { it.visibleBounds.centerY() }!!
        tab.click()
        device.waitForIdle(IDLE_TIMEOUT_MS)
    }

    fun openSettingsFromTopBar() {
        clickDesc(DESC_SETTINGS)
        assertText(TEXT_SETTINGS)
    }

    fun pressTopBarBack() {
        val obj = findObjectPolling(By.pkg(packageName).desc(DESC_BACK), CONTENT_TIMEOUT_MS)
        assertNotNull("expected contentDescription '$DESC_BACK' in $packageName", obj)
        obj!!.click()
        device.waitForIdle(IDLE_TIMEOUT_MS)
    }

    fun scrollToText(
        text: String,
        maxSwipes: Int = 6,
    ): UiObject2 {
        waitText(text, SHORT_TIMEOUT_MS)?.let { return it }
        repeat(maxSwipes) {
            swipeUp()
            waitText(text, SCROLL_POLL_MS)?.let { return it }
        }
        repeat(maxSwipes) {
            swipeDown()
            waitText(text, SCROLL_POLL_MS)?.let { return it }
        }
        return assertText(text, SHORT_TIMEOUT_MS)
    }

    fun scrollToTop(swipes: Int = 4) {
        repeat(swipes) { swipeDown() }
    }

    fun swipeUp() {
        val w = device.displayWidth
        val h = device.displayHeight
        device.swipe(w / 2, (h * 0.80).toInt(), w / 2, (h * 0.25).toInt(), SWIPE_STEPS)
        device.waitForIdle(IDLE_TIMEOUT_MS)
    }

    fun swipeDown() {
        val w = device.displayWidth
        val h = device.displayHeight
        device.swipe(w / 2, (h * 0.25).toInt(), w / 2, (h * 0.80).toInt(), SWIPE_STEPS)
        device.waitForIdle(IDLE_TIMEOUT_MS)
    }

    fun findSwitchRow(title: String): UiObject2 {
        scrollToText(title)
        val found = findSwitchRowOnScreen(title)
        assertNotNull("switch row for '$title' not found", found)
        return found!!
    }

    fun assertSwitchState(
        title: String,
        expectedChecked: Boolean,
        expectedEnabled: Boolean = true,
    ) {
        val row = findSwitchRow(title)
        assertEquals("switch '$title' checked state", expectedChecked, row.isChecked)
        assertEquals("switch '$title' enabled state", expectedEnabled, row.isEnabled)
    }

    fun toggleSwitchAndVerify(title: String): Boolean {
        val before = findSwitchRow(title).isChecked
        findSwitchRow(title).click()
        val flipped =
            waitUntil(SHORT_TIMEOUT_MS) {
                findSwitchRowOnScreen(title)?.isChecked == !before
            }
        assertTrue("switch '$title' did not flip from $before to ${!before}", flipped)
        return !before
    }

    fun isControlEnabled(
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): Boolean {
        val obj = findObjectPolling(selector, timeoutMs)
        assertNotNull("control matching $selector not found", obj)
        return effectiveEnabled(obj!!)
    }

    fun assertControlEnabled(
        selector: BySelector,
        expectedEnabled: Boolean,
        label: String,
    ) {
        val matched =
            waitUntil(SHORT_TIMEOUT_MS) {
                val obj = device.findObject(selector) ?: return@waitUntil false
                effectiveEnabled(obj) == expectedEnabled
            }
        assertTrue("expected '$label' enabled=$expectedEnabled", matched)
    }

    fun anyOfTexts(
        texts: List<String>,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): String? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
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

    fun anyOfDescs(
        descs: List<String>,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): String? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            for (d in descs) {
                if (device.hasObject(By.desc(d)) || device.hasObject(By.descContains(d))) {
                    return d
                }
            }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        return null
    }

    fun waitUntil(
        timeoutMs: Long,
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

    fun dismissSystemPermissionDialogIfPresent() {
        val denyLabels = listOf("Don't allow", "Don\u2019t allow", "Deny", "DENY")
        val label = anyOfTexts(denyLabels, timeoutMs = 2_000L) ?: return
        device.findObject(By.text(label))?.click()
        device.waitForIdle(IDLE_TIMEOUT_MS)
    }

    private fun findSwitchRowOnScreen(title: String): UiObject2? {
        device.findObject(By.checkable(true).textContains(title))?.let { return it }
        device.findObject(By.checkable(true).hasDescendant(By.text(title)))?.let { return it }
        val titleObj = device.findObject(By.text(title)) ?: return null
        val titleBounds = titleObj.visibleBounds
        return device
            .findObjects(By.checkable(true))
            .firstOrNull { candidate ->
                val b = candidate.visibleBounds
                b.top <= titleBounds.centerY() && b.bottom >= titleBounds.centerY()
            }
    }

    private fun effectiveEnabled(obj: UiObject2): Boolean {
        if (!obj.isEnabled) return false
        var current = obj.parent
        while (current != null) {
            if (current.isClickable) {
                return current.isEnabled
            }
            current = current.parent
        }
        return obj.isEnabled
    }

    private fun execShellQuiet(
        uiAutomation: UiAutomation,
        command: String,
    ) {
        try {
            uiAutomation.executeShellCommand(command).close()
        } catch (ignored: SecurityException) {
            // Permission or appop cannot be changed via shell on this build.
        } catch (ignored: IOException) {
            // Shell pipe failed; downstream UI assertions report any missing grant.
        }
    }

    companion object {
        const val CONTENT_TIMEOUT_MS = 15_000L
        const val SHORT_TIMEOUT_MS = 5_000L
        const val GATE_TIMEOUT_MS = 4_000L
        const val ABSENT_TIMEOUT_MS = 3_000L
        const val IDLE_TIMEOUT_MS = 1_500L
        private const val SCROLL_POLL_MS = 700L
        private const val POLL_INTERVAL_MS = 150L
        private const val SWIPE_STEPS = 18

        const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        const val DESC_SETTINGS = "Settings"
        const val DESC_BACK = "Back"
        const val DESC_DELETE = "Delete"
        const val DESC_UNDO = "Undo"
        const val TEXT_SETTINGS = "Settings"

        /** Deterministic epoch timestamp for saved measurement fixtures. */
        const val FIXED_EPOCH_MS = 1_700_000_000_000L

        val ALL_PREF_KEYS: List<String> =
            listOf(
                MeasurePrefs.KEY_IMPERIAL,
                MeasurePrefs.KEY_FRACTIONAL,
                MeasurePrefs.KEY_TRUE_NORTH,
                MeasurePrefs.KEY_DIAGNOSTICS,
                MeasurePrefs.KEY_HAPTICS,
                MeasurePrefs.KEY_KEEP_SCREEN_ON,
                MeasurePrefs.KEY_LEVEL_PITCH,
                MeasurePrefs.KEY_LEVEL_ROLL,
                MeasurePrefs.KEY_LEVEL_EDGE,
            )

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
