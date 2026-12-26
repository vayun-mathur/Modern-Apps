package com.vayunmathur.emergency.ui

import android.app.Instrumentation
import android.app.UiAutomation
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.UiScrollable
import androidx.test.uiautomator.UiSelector
import com.vayunmathur.emergency.data.EmergencyPrefs
import com.vayunmathur.emergency.data.EmergencyRepository
import com.vayunmathur.emergency.intents.EmergencyIntents
import com.vayunmathur.emergency.notifications.SosActionReceiver
import com.vayunmathur.library.ui.DynamicTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import java.io.IOException
import java.util.regex.Pattern

/**
 * Shared UiAutomator + Compose-host harness for `:emergency` instrumented tests.
 *
 * Uses UiDevice polling rather than Espresso/ComposeTestRule (Compose's Espresso idle-sync
 * reflects on hidden InputManager APIs absent on current Android releases). Every timeout loop
 * uses monotonic [SystemClock.uptimeMillis] and resets persisted state before/after tests.
 */
internal object EmergencyE2eHarness {
    const val CONTENT_TIMEOUT_MS = 15_000L
    const val SHORT_TIMEOUT_MS = 4_000L
    const val GATE_TIMEOUT_MS = 3_000L
    const val POLL_INTERVAL_MS = 150L
    const val FIXED_NOW_MILLIS = 1_700_000_000_000L

    const val MAIN_ACTIVITY = "com.vayunmathur.emergency.MainActivity"
    const val VIEW_INFO_ALIAS = "com.vayunmathur.emergency.ui.ViewInfoActivity"
    const val EDIT_INFO_ALIAS = "com.vayunmathur.emergency.ui.EditInfoActivity"
    const val SOS_ACTIVITY = "com.vayunmathur.emergency.ui.SosActivity"
    const val PERMISSIONS_RATIONALE_ACTIVITY =
        "com.vayunmathur.emergency.ui.PermissionsRationaleActivity"
    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

    const val SECURE_KEY_GESTURE_ENABLED = "emergency_gesture_enabled"
    const val SECURE_KEY_SOUND_ENABLED = "emergency_gesture_sound_enabled"

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    fun instrumentation(): Instrumentation = InstrumentationRegistry.getInstrumentation()

    fun device(): UiDevice = UiDevice.getInstance(instrumentation())

    fun targetContext(): Context = instrumentation().targetContext

    fun packageName(): String = targetContext().packageName

    /**
     * Stops any active SOS countdown, clears both device-protected preference stores, and
     * synchronously reloads [EmergencyRepository] so tests are strictly order-independent.
     */
    fun resetEmergencyState(context: Context = targetContext()) {
        SosActionReceiver.stopCountdown(context)
        val deviceContext = context.applicationContext.createDeviceProtectedStorageContext()
        deviceContext
            .getSharedPreferences(EmergencyPrefs.INFO_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        deviceContext
            .getSharedPreferences(EmergencyPrefs.OVERRIDE_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        runBlocking {
            EmergencyRepository.get(context).load()
        }
    }

    fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation = instrumentation().uiAutomation,
        packageManager: PackageManager = targetContext().packageManager,
        packageName: String = packageName(),
    ) {
        val info =
            try {
                packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            runShellCommand(uiAutomation, "pm grant $packageName $permission")
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            runShellCommand(uiAutomation, command.format(packageName))
        }
    }

    fun clearA11yCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation().uiAutomation.clearCache()
        }
    }

    fun pollObject(
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            clearA11yCache()
            device.findObject(selector)?.let { return it }
            if (SystemClock.uptimeMillis() >= deadline) return null
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
    }

    fun pollGone(
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            clearA11yCache()
            if (device.findObject(selector) == null) return true
            if (SystemClock.uptimeMillis() >= deadline) return false
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
    }

    fun launchMainActivity(
        device: UiDevice = device(),
        context: Context = targetContext(),
        action: String = Intent.ACTION_MAIN,
        componentClass: String = MAIN_ACTIVITY,
        clearTask: Boolean = true,
    ) {
        val flags =
            if (clearTask) {
                Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK
            } else {
                Intent.FLAG_ACTIVITY_NEW_TASK
            }
        val intent =
            Intent(action)
                .setComponent(ComponentName(context.packageName, componentClass))
                .addFlags(flags)
        context.startActivity(intent)
        pollObject(device, By.pkg(context.packageName), CONTENT_TIMEOUT_MS)
        device.waitForIdle()
    }

    fun launchSosActivity(
        intent: Intent,
        device: UiDevice = device(),
        context: Context = targetContext(),
    ) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        pollObject(device, By.pkg(context.packageName), CONTENT_TIMEOUT_MS)
        device.waitForIdle()
    }

    fun assertGateAbsent(device: UiDevice) {
        assertNull(
            "permission gate is showing; grants did not clear it",
            pollObject(device, By.text(PERMISSION_GATE_TITLE), GATE_TIMEOUT_MS),
        )
    }

    /**
     * Launches the manifest-declared [ComponentActivity] from `ui-test-manifest` and renders
     * [content] inside [DynamicTheme], driving it with UiAutomator without Espresso.
     */
    fun withComposeHost(
        content: @Composable () -> Unit,
        block: (device: UiDevice, activity: ComponentActivity) -> Unit,
    ) {
        val instr = instrumentation()
        val ctx = instr.targetContext
        val device = UiDevice.getInstance(instr)
        val intent =
            Intent()
                .setComponent(ComponentName(ctx.packageName, ComponentActivity::class.java.name))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        val activity = instr.startActivitySync(intent) as ComponentActivity
        try {
            instr.runOnMainSync {
                activity.setContent {
                    DynamicTheme {
                        content()
                    }
                }
            }
            pollObject(device, By.pkg(ctx.packageName), CONTENT_TIMEOUT_MS)
            device.waitForIdle()
            block(device, activity)
        } finally {
            instr.runOnMainSync {
                if (!activity.isFinishing) {
                    activity.finish()
                }
            }
            device.waitForIdle()
        }
    }

    /**
     * Matches either an exact text node [token] or a Compose `mergeDescendants` accessibility node
     * where [token] is one of the comma- or newline-delimited merged text segments.
     */
    fun tokenSelector(token: String): BySelector {
        val quoted = Pattern.quote(token)
        return By.text(Pattern.compile("(^|.*, |.*\\n)$quoted($|, .*|\\n.*)", Pattern.DOTALL))
    }

    fun waitText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = pollObject(device, By.text(text), timeoutMs)
        assertNotNull("expected text '$text' to appear", obj)
        return requireNotNull(obj)
    }

    fun waitTextContains(
        device: UiDevice,
        part: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = pollObject(device, By.textContains(part), timeoutMs)
        assertNotNull("expected text containing '$part' to appear", obj)
        return requireNotNull(obj)
    }

    fun waitToken(
        device: UiDevice,
        token: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = pollObject(device, tokenSelector(token), timeoutMs)
        assertNotNull("expected token '$token' to appear", obj)
        return requireNotNull(obj)
    }

    fun waitDesc(
        device: UiDevice,
        desc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = pollObject(device, By.pkg(packageName()).desc(desc), timeoutMs)
        assertNotNull("expected contentDescription '$desc' to appear", obj)
        return requireNotNull(obj)
    }

    fun waitGoneText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ) {
        val gone = pollGone(device, By.text(text), timeoutMs)
        assertNotNull("expected text '$text' to disappear", if (gone) true else null)
    }

    fun waitGoneToken(
        device: UiDevice,
        token: String,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ) {
        val gone = pollGone(device, tokenSelector(token), timeoutMs)
        assertNotNull("expected token '$token' to disappear", if (gone) true else null)
    }

    fun waitGoneDesc(
        device: UiDevice,
        desc: String,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ) {
        val gone = pollGone(device, By.pkg(packageName()).desc(desc), timeoutMs)
        assertNotNull("expected contentDescription '$desc' to disappear", if (gone) true else null)
    }

    fun assertAbsentText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = 1_500L,
    ) {
        assertNull(
            "unexpected text '$text' was visible",
            pollObject(device, By.text(text), timeoutMs),
        )
    }

    fun assertAbsentToken(
        device: UiDevice,
        token: String,
        timeoutMs: Long = 1_500L,
    ) {
        assertNull(
            "unexpected token '$token' was visible",
            pollObject(device, tokenSelector(token), timeoutMs),
        )
    }

    /**
     * Finds a selector currently visible or scrolls a scrollable container forward/backward to
     * bring off-screen nodes into view on smaller viewports like `Medium_Phone`.
     */
    fun findOrScrollTo(
        device: UiDevice,
        selector: BySelector,
        description: String,
        maxScrollSteps: Int = 8,
    ): UiObject2 {
        pollObject(device, selector, SHORT_TIMEOUT_MS)?.let { return it }
        val scrollable = UiScrollable(UiSelector().scrollable(true))
        if (scrollable.exists()) {
            repeat(maxScrollSteps) {
                clearA11yCache()
                device.findObject(selector)?.let { return it }
                if (!scrollable.scrollForward()) return@repeat
                device.waitForIdle()
            }
            clearA11yCache()
            device.findObject(selector)?.let { return it }
            repeat(maxScrollSteps) {
                clearA11yCache()
                device.findObject(selector)?.let { return it }
                if (!scrollable.scrollBackward()) return@repeat
                device.waitForIdle()
            }
        }
        val found = pollObject(device, selector, SHORT_TIMEOUT_MS)
        assertNotNull("could not find '$description' even after scrolling", found)
        return requireNotNull(found)
    }

    fun findOrScrollToText(
        device: UiDevice,
        text: String,
    ): UiObject2 = findOrScrollTo(device, By.text(text), text)

    fun findOrScrollToToken(
        device: UiDevice,
        token: String,
    ): UiObject2 = findOrScrollTo(device, tokenSelector(token), token)

    fun findOrScrollToDesc(
        device: UiDevice,
        desc: String,
    ): UiObject2 = findOrScrollTo(device, By.pkg(packageName()).desc(desc), desc)

    fun clickObject(
        device: UiDevice,
        obj: UiObject2,
    ) {
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        device.waitForIdle()
    }

    fun clickText(
        device: UiDevice,
        text: String,
    ) {
        clickObject(device, findOrScrollToText(device, text))
    }

    fun clickToken(
        device: UiDevice,
        token: String,
    ) {
        clickObject(device, findOrScrollToToken(device, token))
    }

    fun clickDesc(
        device: UiDevice,
        desc: String,
    ) {
        clickObject(device, findOrScrollToDesc(device, desc))
    }

    fun <T> waitUntilNotNull(
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
        description: String,
        check: () -> T?,
    ): T {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            check()?.let { return it }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        clearA11yCache()
        check()?.let { return it }
        throw AssertionError("timed out waiting for: $description")
    }

    fun waitUntilTrue(
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
        description: String,
        check: () -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            if (check()) return
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        clearA11yCache()
        if (check()) return
        throw AssertionError("timed out waiting for: $description")
    }

    /**
     * Temporarily sets a `Settings.Secure` integer via shell and restores the previous value in
     * `finally` so test runs never leave emulator settings altered.
     */
    fun withSecureSetting(
        key: String,
        value: Int,
        block: () -> Unit,
    ) {
        val uiAutomation = instrumentation().uiAutomation
        val previous = readSecureSetting(uiAutomation, key)
        try {
            runShellCommand(uiAutomation, "settings put secure $key $value")
            block()
        } finally {
            if (previous == null || previous == "null") {
                runShellCommand(uiAutomation, "settings delete secure $key")
            } else {
                runShellCommand(uiAutomation, "settings put secure $key $previous")
            }
        }
    }

    fun readSecureSetting(
        uiAutomation: UiAutomation,
        key: String,
    ): String? = runShellCommand(uiAutomation, "settings get secure $key")?.trim()

    private fun runShellCommand(
        uiAutomation: UiAutomation,
        command: String,
    ): String? =
        try {
            val pfd = uiAutomation.executeShellCommand(command)
            ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
        } catch (_: SecurityException) {
            null
        } catch (_: IOException) {
            null
        }

    fun editEmergencyInfoAction(): String = EmergencyIntents.ACTION_EDIT_EMERGENCY_INFO

    fun editMedicalInfoAction(): String = EmergencyIntents.ACTION_EDIT_MEDICAL_INFO

    fun emergencyAssistanceAction(): String = EmergencyIntents.ACTION_EMERGENCY_ASSISTANCE
}
