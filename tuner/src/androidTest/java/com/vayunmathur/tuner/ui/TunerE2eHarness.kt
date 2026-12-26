package com.vayunmathur.tuner.ui

import android.Manifest
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.tuner.MainActivity
import com.vayunmathur.tuner.R
import com.vayunmathur.tuner.data.Instrument
import com.vayunmathur.tuner.data.InstrumentCatalog
import com.vayunmathur.tuner.data.TunerPrefs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import java.io.IOException

/**
 * Shared UiAutomator + Espresso-free Compose-host harness for `:tuner` instrumented E2E tests.
 *
 * Uses [UiDevice] polling with [SystemClock.uptimeMillis] deadlines (never `createComposeRule`,
 * whose Espresso idle-sync reflects on removed `InputManager` APIs on current Android releases).
 */
internal object TunerE2eHarness {
    const val CONTENT_TIMEOUT_MS: Long = 15_000L
    const val SHORT_TIMEOUT_MS: Long = 5_000L
    const val GATE_TIMEOUT_MS: Long = 3_000L
    const val ABSENCE_TIMEOUT_MS: Long = 1_500L
    private const val POLL_INTERVAL_MS: Long = 150L
    private const val SETTLE_DELAY_MS: Long = 350L

    // AppPermissionsGate chrome from :library:ui (kept as literals so tests never import library.ui.R).
    const val PERMISSION_GATE_TITLE: String = "Grant Required Permissions"
    const val PERMISSION_ROW_MICROPHONE: String = "Microphone"
    const val PERMISSION_PURPOSE_MICROPHONE: String = "Audio recording"
    const val PERMISSION_ACTION_GRANT: String = "Grant"

    val instrumentation: Instrumentation
        get() = InstrumentationRegistry.getInstrumentation()

    val device: UiDevice
        get() = UiDevice.getInstance(instrumentation)

    val targetContext: Context
        get() = instrumentation.targetContext

    val packageName: String
        get() = targetContext.packageName

    fun str(
        @StringRes id: Int,
        vararg args: Any,
    ): String = targetContext.getString(id, *args)

    fun noteIdleStates(): List<String> =
        listOf(
            str(R.string.listening),
            str(R.string.not_listening),
            str(R.string.capture_unavailable),
        )

    fun chordIdleStates(): List<String> =
        listOf(
            str(R.string.chord_prompt),
            str(R.string.not_listening),
            str(R.string.capture_unavailable),
        )

    fun hasRecordAudioPermission(): Boolean =
        targetContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /**
     * Grants every manifest-declared permission headlessly via `pm grant`.
     * Never calls `pm revoke` in-process, which triggers Android's `killUid` and crashes the
     * instrumentation process when a granted permission transitions to revoked.
     */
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
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (_: SecurityException) {
                // Non-runtime or non-grantable permission: skip.
            } catch (_: IOException) {
                // Shell pipe failed: downstream assertions report ungranted state.
            }
        }
    }

    /** Clears persisted instrument preference so tests never inherit state from earlier runs. */
    fun resetInstrumentPref() {
        runBlocking {
            DataStoreUtils.getInstance(targetContext).removeKeys(listOf(TunerPrefs.KEY_INSTRUMENT))
        }
    }

    /** Seeds a raw instrument preference value (valid or intentionally corrupt) into DataStore. */
    fun seedInstrumentPref(rawValue: String) {
        runBlocking {
            DataStoreUtils.getInstance(targetContext).setString(TunerPrefs.KEY_INSTRUMENT, rawValue)
        }
    }

    /** Reads the currently persisted instrument ID from DataStore. */
    fun readInstrumentPrefAwait(): String? =
        runBlocking {
            DataStoreUtils.getInstance(targetContext).getStringAwait(TunerPrefs.KEY_INSTRUMENT)
        }

    /** Loads the bundled instrument catalog directly from `assets/instruments.json`. */
    fun loadCatalog(): InstrumentCatalog {
        val stream = targetContext.assets.open("instruments.json")
        val raw = stream.bufferedReader().use { it.readText() }
        return InstrumentCatalog.parse(raw)
    }

    fun guitar(catalog: InstrumentCatalog = loadCatalog()): Instrument = catalog.byId("guitar-standard")

    fun ukulele(catalog: InstrumentCatalog = loadCatalog()): Instrument = catalog.byId("ukulele-gcea")

    fun piano(catalog: InstrumentCatalog = loadCatalog()): Instrument = catalog.byId("piano")

    fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { instrumentation.uiAutomation.clearCache() }
        }
    }

    fun pressHomeOrLaunchHome() {
        device.pressHome()
        if (!device.wait(Until.gone(By.pkg(packageName)), SHORT_TIMEOUT_MS)) {
            val homeIntent =
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            targetContext.startActivity(homeIntent)
            device.wait(Until.gone(By.pkg(packageName)), SHORT_TIMEOUT_MS)
        }
    }

    fun launchMainActivity(grantPermissions: Boolean = true) {
        if (grantPermissions) grantAllRequestedPermissions()
        val intent =
            checkNotNull(targetContext.packageManager.getLaunchIntentForPackage(packageName)) {
                "no launcher intent for $packageName"
            }
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        val monitor = instrumentation.addMonitor(MainActivity::class.java.name, null, false)
        try {
            targetContext.startActivity(intent)
            val started = instrumentation.waitForMonitorWithTimeout(monitor, CONTENT_TIMEOUT_MS)
            assertNotNull("fresh MainActivity instance never started", started)
            val focusDeadline = SystemClock.uptimeMillis() + SHORT_TIMEOUT_MS
            while (SystemClock.uptimeMillis() < focusDeadline) {
                var focused = false
                instrumentation.runOnMainSync {
                    focused = started!!.hasWindowFocus()
                }
                if (focused) break
                SystemClock.sleep(50L)
            }
        } finally {
            instrumentation.removeMonitor(monitor)
        }
        clearAccessibilityCache()
        assertNotNull(
            "package $packageName never appeared in foreground",
            device.wait(Until.hasObject(By.pkg(packageName)), CONTENT_TIMEOUT_MS),
        )
        device.waitForIdle()
    }

    /**
     * Launches a real [ComponentActivity] (from `ui-test-manifest`) without Espresso, renders
     * [content] inside [DynamicTheme], runs [block], and finishes the activity cleanly.
     */
    fun withComposeHost(
        content: @Composable () -> Unit,
        block: (ComponentActivity) -> Unit,
    ) {
        val intent =
            Intent(targetContext, ComponentActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }
        val activity = instrumentation.startActivitySync(intent) as ComponentActivity
        try {
            instrumentation.runOnMainSync {
                activity.setContent {
                    DynamicTheme {
                        content()
                    }
                }
            }
            device.wait(Until.hasObject(By.pkg(packageName)), CONTENT_TIMEOUT_MS)
            block(activity)
        } finally {
            instrumentation.runOnMainSync {
                if (!activity.isFinishing) activity.finish()
            }
            SystemClock.sleep(SETTLE_DELAY_MS)
        }
    }

    fun waitText(
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(By.text(text))?.let { return it }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        clearAccessibilityCache()
        return device.findObject(By.text(text))
    }

    fun waitDesc(
        desc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(By.desc(desc))?.let { return it }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        clearAccessibilityCache()
        return device.findObject(By.desc(desc))
    }

    fun waitDescContains(
        part: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(By.descContains(part))?.let { return it }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        clearAccessibilityCache()
        return device.findObject(By.descContains(part))
    }

    fun waitAnyText(
        texts: List<String>,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): String? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            for (candidate in texts) {
                if (device.findObject(By.text(candidate)) != null) return candidate
            }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        return null
    }

    fun waitGoneText(
        text: String,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (device.findObject(By.text(text)) == null) return true
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        clearAccessibilityCache()
        return device.findObject(By.text(text)) == null
    }

    fun clickText(
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val target = checkNotNull(waitText(text, timeoutMs)) { "expected clickable text '$text'" }
        target.click()
        SystemClock.sleep(SETTLE_DELAY_MS)
    }

    fun clickDesc(
        desc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val target = checkNotNull(waitDesc(desc, timeoutMs)) { "expected clickable desc '$desc'" }
        target.click()
        SystemClock.sleep(SETTLE_DELAY_MS)
    }

    fun swipeUp() {
        val w = device.displayWidth
        val h = device.displayHeight
        device.swipe(w / 2, (h * 0.78).toInt(), w / 2, (h * 0.25).toInt(), 16)
        SystemClock.sleep(SETTLE_DELAY_MS)
    }

    fun swipeHorizontal(
        bounds: Rect,
        leftToRight: Boolean,
    ) {
        val startX = if (leftToRight) bounds.left + bounds.width() / 6 else bounds.right - bounds.width() / 6
        val endX = if (leftToRight) bounds.right - bounds.width() / 6 else bounds.left + bounds.width() / 6
        val y = bounds.centerY()
        device.swipe(startX, y, endX, y, 18)
        SystemClock.sleep(SETTLE_DELAY_MS)
    }

    /**
     * Reads Android's live `AccessibilityNodeInfo.stateDescription` for a Compose node identified by
     * [contentDescription] (e.g. `FretDiagram` and `PianoKeyboard`).
     */
    fun waitStateDescriptionForContentDescription(
        contentDescription: String,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ): String? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            val root = instrumentation.uiAutomation.rootInActiveWindow
            if (root != null) {
                val found = findStateDescription(root, contentDescription)
                if (found != null) return found
            }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        return null
    }

    private fun findStateDescription(
        node: AccessibilityNodeInfo,
        targetContentDescription: String,
    ): String? {
        if (node.contentDescription?.toString() == targetContentDescription) {
            val state = node.stateDescription?.toString()
            if (!state.isNullOrEmpty()) return state
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val match = findStateDescription(child, targetContentDescription)
            if (match != null) return match
        }
        return null
    }
}
