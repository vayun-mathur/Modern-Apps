package com.vayunmathur.euicc.ui

import android.app.UiAutomation
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import com.vayunmathur.euicc.R
import com.vayunmathur.euicc.data.EuiccInfo
import com.vayunmathur.euicc.data.EuiccSnapshot
import com.vayunmathur.euicc.data.EuiccSnapshotCache
import com.vayunmathur.euicc.data.Notification
import com.vayunmathur.euicc.data.Profile
import com.vayunmathur.library.ui.DynamicTheme
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException

/**
 * Shared UiAutomator + ComponentActivity harness and deterministic fixtures for
 * `:euicc` instrumented E2E tests.
 *
 * Uses pure `Instrumentation` + `UiDevice` polling rather than `createComposeRule`
 * because Compose's Espresso idle-sync reflects on hidden `InputManager` APIs
 * absent on current Android releases. All wait loops use monotonic
 * [SystemClock.uptimeMillis] (never `System.currentTimeMillis`).
 */
internal object EuiccE2eSupport {
    const val TIMEOUT_MS = 20_000L
    const val SHORT_MS = 3_000L
    const val GATE_MS = 3_000L
    const val POLL_INTERVAL_MS = 100L
    const val SETTLE_MS = 250L

    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
    const val ADD_ESIM_ACTIVITY = "com.vayunmathur.euicc.platform.AddEsimActivity"
    const val LUI_ACTIVITY = "com.vayunmathur.euicc.platform.LuiActivity"
    const val ACTION_MANAGE_EMBEDDED_SUBSCRIPTIONS =
        "android.service.euicc.action.MANAGE_EMBEDDED_SUBSCRIPTIONS"
    const val EDIT_TEXT_CLASS = "android.widget.EditText"
    const val DESC_BACK = "Back"
    const val DESC_ADD = "Add"
    const val DESC_REFRESH = "Refresh"

    // Fixed deterministic fixtures (zero wall-clock or random inputs).
    const val FIXED_EID = "89044000001234567890123456789012"
    const val FIXED_EID_GROUPED = "8904 4000 0012 3456 7890 1234 5678 9012"
    const val FIXED_SVN = "2.2.0"
    const val FIXED_IMEI = "352099001761481"
    const val FIXED_CONFIRMATION_CODE = "987654"
    const val VALID_LPA_CODE = "LPA:1\$smdp.example.invalid\$MATCHING-ID"
    const val VALID_LPA_CODE_WITH_CC = "LPA:1\$smdp.example.invalid\$MATCHING-ID\$1.2.3\$1"
    const val VALID_RAW_CODE = "1\$smdp.example.invalid\$MATCHING-ID"

    val ENABLED_PROFILE =
        Profile(
            iccid = "98010000000000000001",
            iccidDisplay = "89010000000000000001",
            isdpAid = "A0000005591010FFFFFFFF8900000100",
            state = "enabled",
            profileClass = "operational",
            nickname = "Work",
            serviceProvider = "Example Mobile",
            name = "Work Plan",
        )

    val DISABLED_PROFILE =
        Profile(
            iccid = "98010000000000000002",
            iccidDisplay = "89010000000000000002",
            isdpAid = "A0000005591010FFFFFFFF8900000200",
            state = "disabled",
            profileClass = "operational",
            nickname = "",
            serviceProvider = "Travel eSIM",
            name = "Global Data",
        )

    val FALLBACK_PROFILE =
        Profile(
            iccid = "98010000000000000003",
            iccidDisplay = "890100009999",
            state = "disabled",
        )

    val NOTIFICATION_INSTALL =
        Notification(
            seqNumber = 3,
            operation = "install",
            address = "smdp.example.invalid",
            iccidDisplay = "89010000000000000001",
        )

    val NOTIFICATION_ENABLE =
        Notification(
            seqNumber = 4,
            operation = "enable",
            address = "smdp2.example.invalid",
            iccidDisplay = "89010000000000000002",
        )

    val SEEDED_SNAPSHOT =
        EuiccSnapshot(
            eid = FIXED_EID,
            info = EuiccInfo(svn = FIXED_SVN),
            profiles = listOf(ENABLED_PROFILE, DISABLED_PROFILE),
            notifications = listOf(NOTIFICATION_INSTALL, NOTIFICATION_ENABLE),
        )

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    val targetContext: Context get() = instrumentation.targetContext
    val packageName: String get() = targetContext.packageName
    val device: UiDevice get() = UiDevice.getInstance(instrumentation)

    fun str(
        @StringRes id: Int,
        vararg args: Any,
    ): String = if (args.isEmpty()) targetContext.getString(id) else targetContext.getString(id, *args)

    fun clearSnapshotCache() {
        EuiccSnapshotCache.clear(targetContext)
    }

    fun seedSnapshotCache(snapshot: EuiccSnapshot = SEEDED_SNAPSHOT) {
        EuiccSnapshotCache.write(targetContext, snapshot)
    }

    fun grantAllRequestedPermissions() {
        val ua: UiAutomation = instrumentation.uiAutomation
        val pm: PackageManager = targetContext.packageManager
        val pkg = packageName
        val info =
            try {
                pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $pkg not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $pkg $permission").close()
            } catch (_: SecurityException) {
                // Privileged/signature permissions are not shell-grantable.
            } catch (_: IOException) {
                // Shell pipe failed; downstream content assertions report any gate.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                ua.executeShellCommand(command.format(pkg)).close()
            } catch (_: SecurityException) {
                // Appop unavailable on this release.
            } catch (_: IOException) {
                // Shell pipe failed.
            }
        }
    }

    fun clearA11yCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.clearCache()
        }
    }

    /**
     * Material3 `Button`/`TextButton`/`IconButton` puts `enabled=false` on the clickable or
     * `android.widget.Button` container rather than on an inner `TextView` or icon child.
     */
    fun isControlEnabled(node: UiObject2?): Boolean {
        if (node == null) return false
        var current: UiObject2? = node
        while (current != null) {
            if (!current.isEnabled) return false
            if (current.isClickable) return true
            current = current.parent
        }
        val buttonChild = node.findObject(By.clazz("android.widget.Button"))
        if (buttonChild != null && !buttonChild.isEnabled) return false
        return node.isEnabled
    }

    fun findFresh(
        selector: BySelector,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            device.findObject(selector)?.let { return it }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        clearA11yCache()
        return device.findObject(selector)
    }

    fun launchAddEsim(
        intent: Intent? = null,
        expectChooser: Boolean = true,
    ): UiDevice {
        val uiDevice = device
        grantAllRequestedPermissions()
        val launchIntent =
            (intent ?: Intent()).apply {
                setComponent(ComponentName(packageName, ADD_ESIM_ACTIVITY))
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        targetContext.startActivity(launchIntent)
        assertNull(
            "permission gate showing",
            findFresh(By.text(PERMISSION_GATE_TITLE), GATE_MS),
        )
        if (expectChooser) {
            waitText(str(R.string.scan_qr_button))
        }
        return uiDevice
    }

    fun launchLui(action: String? = ACTION_MANAGE_EMBEDDED_SUBSCRIPTIONS): UiDevice {
        val uiDevice = device
        grantAllRequestedPermissions()
        val launchIntent =
            Intent().apply {
                if (action != null) this.action = action
                setComponent(ComponentName(packageName, LUI_ACTIVITY))
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        targetContext.startActivity(launchIntent)
        assertNull(
            "permission gate showing",
            findFresh(By.text(PERMISSION_GATE_TITLE), GATE_MS),
        )
        return uiDevice
    }

    /**
     * Hosts an arbitrary `:euicc` composable on a live `ComponentActivity`
     * window inside `DynamicTheme` without invoking Espresso's broken
     * `InputManager` idle-sync.
     */
    fun withComposeHost(
        content: @Composable () -> Unit,
        block: (ComponentActivity) -> Unit,
    ) {
        val intent =
            Intent(targetContext, ComponentActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        val activity = instrumentation.startActivitySync(intent) as ComponentActivity
        try {
            instrumentation.runOnMainSync {
                activity.enableEdgeToEdge()
                activity.setContent { DynamicTheme { content() } }
            }
            instrumentation.waitForIdleSync()
            block(activity)
        } finally {
            instrumentation.runOnMainSync {
                if (!activity.isFinishing) activity.finish()
            }
            instrumentation.waitForIdleSync()
        }
    }

    fun waitText(
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = findFresh(By.text(text), timeoutMs)
        return checkNotNull(obj) { "never appeared: $text" }
    }

    fun waitTextContains(
        substring: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = findFresh(By.textContains(substring), timeoutMs)
        return checkNotNull(obj) { "never appeared (contains): $substring" }
    }

    fun waitDesc(
        description: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val selector = By.pkg(packageName).desc(description)
        val obj = findFresh(selector, timeoutMs)
        return checkNotNull(obj) { "never appeared (desc): $description" }
    }

    fun waitAnyText(
        vararg texts: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): String {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            for (t in texts) {
                if (device.findObject(By.text(t)) != null) return t
            }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    fun waitCondition(
        description: String,
        timeoutMs: Long = TIMEOUT_MS,
        condition: () -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            if (condition()) return
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        clearA11yCache()
        if (condition()) return
        throw AssertionError("condition never satisfied: $description")
    }

    fun waitGone(
        text: String,
        timeoutMs: Long = SHORT_MS,
    ) {
        waitCondition("text '$text' should disappear", timeoutMs) {
            device.findObject(By.text(text)) == null
        }
    }

    fun clickText(
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        val obj = waitText(text, timeoutMs)
        clickObject(obj)
    }

    fun clickTextContains(
        substring: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        val obj = waitTextContains(substring, timeoutMs)
        clickObject(obj)
    }

    fun clickDesc(
        description: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        val obj = waitDesc(description, timeoutMs)
        clickObject(obj)
    }

    fun clickObject(obj: UiObject2) {
        if (obj.isClickable) {
            obj.click()
        } else {
            val bounds = obj.visibleBounds
            device.click(bounds.centerX(), bounds.centerY())
        }
        SystemClock.sleep(SETTLE_MS)
    }

    fun scrollToText(
        text: String,
        maxSwipes: Int = 6,
    ): UiObject2 {
        repeat(maxSwipes) {
            clearA11yCache()
            device.findObject(By.text(text))?.let { return it }
            swipeUp()
        }
        return waitText(text, SHORT_MS)
    }

    fun scrollToTextContains(
        substring: String,
        maxSwipes: Int = 6,
    ): UiObject2 {
        repeat(maxSwipes) {
            clearA11yCache()
            device.findObject(By.textContains(substring))?.let { return it }
            swipeUp()
        }
        return waitTextContains(substring, SHORT_MS)
    }

    fun swipeUp() {
        val w = device.displayWidth
        val h = device.displayHeight
        device.swipe(w / 2, (h * 0.75f).toInt(), w / 2, (h * 0.30f).toInt(), 18)
        SystemClock.sleep(SETTLE_MS)
    }

    fun fillField(
        index: Int,
        value: String,
    ) {
        var fields: List<UiObject2> = emptyList()
        waitCondition("no edit fields", TIMEOUT_MS) {
            fields = device.findObjects(By.clazz(EDIT_TEXT_CLASS))
            fields.size > index
        }
        assertTrue("missing field $index of ${fields.size}", fields.size > index)
        fields[index].click()
        fields[index].setText(value)
        hideSoftKeyboard()
        SystemClock.sleep(SETTLE_MS)
    }

    fun hideSoftKeyboard() {
        instrumentation.runOnMainSync {
            val resumed = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
            for (activity in resumed) {
                val imm = activity.getSystemService(InputMethodManager::class.java) ?: continue
                val token = activity.currentFocus?.windowToken ?: activity.window?.decorView?.windowToken
                if (token != null) {
                    imm.hideSoftInputFromWindow(token, 0)
                }
            }
        }
    }
}
