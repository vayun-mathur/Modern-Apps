package com.vayunmathur.parentalcontrols.ui

import android.app.Instrumentation
import android.app.UiAutomation
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.parentalcontrols.data.BedtimeSchedule
import com.vayunmathur.parentalcontrols.data.DowntimeSchedule
import com.vayunmathur.parentalcontrols.data.ParentPin
import com.vayunmathur.parentalcontrols.data.ParentalControlsPrefs
import com.vayunmathur.parentalcontrols.data.SchoolTimeSchedule
import com.vayunmathur.parentalcontrols.data.SupervisionRules
import com.vayunmathur.parentalcontrols.intents.ParentalControlsIntentContract
import com.vayunmathur.parentalcontrols.platform.ExemptPackages
import com.vayunmathur.parentalcontrols.platform.SupervisionMaster
import com.vayunmathur.parentalcontrols.platform.WebContentFilters
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException

/**
 * Shared UiAutomator harness for `:parentalcontrols` instrumentation E2E tests.
 *
 * Uses UiDevice polling rather than compose-test (see [FullE2eTest]), resets app
 * state deterministically between tests via the in-process data owners, and keeps
 * every selector anchored to `res/values/strings.xml`.
 */
internal object ParentalControlsE2eHarness {
    const val CONTENT_TIMEOUT_MS = 15_000L
    const val SHORT_TIMEOUT_MS = 3_000L
    const val ABSENT_TIMEOUT_MS = 1_500L
    const val GATE_TIMEOUT_MS = 4_000L
    const val POLL_INTERVAL_MS = 200L
    const val CLICK_SETTLE_MS = 500L
    const val MAX_SCROLL_SWIPES = 6

    const val MAIN_ACTIVITY_CLASS = "com.vayunmathur.parentalcontrols.MainActivity"
    const val SETUP_ACTIVITY_CLASS = "com.vayunmathur.parentalcontrols.ui.SetupActivity"

    const val TEST_PIN = "2468"
    const val ALT_PIN = "3579"
    const val WRONG_PIN = "0000"

    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

    // Dashboard strings
    const val DASHBOARD_TITLE = "Parental controls"
    const val CONTROLS_FOR_PHONE = "Controls for this phone"
    const val ENFORCEMENT_UNAVAILABLE = "Controls not enforcing"
    const val ENFORCEMENT_UNAVAILABLE_HINT = "Saved rules won't enforce until enabled in Settings."
    const val DAILY_LIMIT_ROW = "Daily limit"
    const val APP_LIMITS_ROW = "App limits"
    const val BEDTIME_ROW = "Child bedtime"
    const val DOWNTIME_ROW = "Downtime"
    const val SCHOOL_TIME_ROW = "School time"
    const val WEB_FILTERS_ROW = "Web content filters"
    const val MANAGE_PIN_ROW = "Manage your PIN"
    const val SUMMARY_OFF = "Off"
    const val SUMMARY_NOT_SET = "Not set"
    const val SUMMARY_APP_LIMITS_SET = "App limits set"
    const val SUMMARY_NO_APP_LIMITS = "No app limits"

    // Daily limit & app limits strings
    const val DAILY_BUDGET = "Daily budget"
    const val NO_LIMIT = "No limit"
    const val APPS_EMPTY = "No apps found"

    // Schedule strings
    const val BEDTIME_ENABLE = "Use a bedtime schedule"
    const val DOWNTIME_ENABLE = "Use a downtime schedule"
    const val SCHOOL_ENABLE = "Use a school time schedule"
    const val STARTS_AT = "Starts at"
    const val ENDS_AT = "Ends at"
    const val DAYS = "Days"
    const val BEDTIME_APPS = "Apps"
    const val DOWNTIME_APPS = "Approved apps"
    const val SCHOOL_APPS = "Learning apps"

    // Web filters strings
    const val FILTER_EXPLICIT_SITES = "Filter explicit sites"
    const val WEB_FILTERS_NOT_ENFORCED = "Saved, not yet enforced"
    const val WEB_FILTERS_SUPERVISED_ONLY = "Supervised devices only"

    // PIN setup & gate strings
    const val PIN_SETUP_TITLE = "Set parent PIN"
    const val PIN_SETUP_HINT = "Choose a parent PIN (4+ digits)."
    const val PIN_MISMATCH = "PINs do not match."
    const val PIN_GATE_TITLE = "Parent PIN"
    const val PIN_CHALLENGE_HINT = "Enter the parent PIN to continue."
    const val PIN_UNLOCK = "Unlock"
    const val PIN_WRONG = "Wrong PIN. Try again."
    const val PIN_LOCKED_OUT = "Too many tries. Try again later."

    // Lock screen strings
    const val LOCK_BEDTIME_TITLE = "Bedtime"
    const val LOCK_BEDTIME_HINT = "Unavailable during bedtime."
    const val LOCK_DOWNTIME_TITLE = "Downtime"
    const val LOCK_DOWNTIME_HINT = "Unavailable during downtime."
    const val LOCK_SCHOOL_TITLE = "School time"
    const val LOCK_SCHOOL_HINT = "Unavailable during school hours."
    const val LOCK_DAILY_TITLE = "Daily limit reached"
    const val LOCK_DAILY_HINT = "Unlocks again at midnight."
    const val LOCK_APPLIMIT_TITLE = "App limit reached"
    const val LOCK_APPLIMIT_HINT = "Unlocks again at midnight."
    const val LOCK_ASK_PARENT = "Ask a parent for more time"
    const val LOCK_OK = "OK"

    // Shared dialog buttons
    const val SAVE = "Save"
    const val CANCEL = "Cancel"

    private const val EDIT_TEXT_CLASS = "android.widget.EditText"
    private const val RESET_SENTINEL_DAY = "1970-01-01"

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s GET_USAGE_STATS allow",
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    private val RESERVED_APP_LABELS =
        setOf(
            DASHBOARD_TITLE,
            DAILY_LIMIT_ROW,
            APP_LIMITS_ROW,
            BEDTIME_ROW,
            DOWNTIME_ROW,
            SCHOOL_TIME_ROW,
            WEB_FILTERS_ROW,
            BEDTIME_APPS,
            DOWNTIME_APPS,
            SCHOOL_APPS,
            DAYS,
            NO_LIMIT,
            SAVE,
            CANCEL,
        )

    fun instrumentation(): Instrumentation = InstrumentationRegistry.getInstrumentation()

    fun device(): UiDevice = UiDevice.getInstance(instrumentation())

    fun targetContext(): Context = instrumentation().targetContext

    fun grantAllRequestedPermissions(instrumentation: Instrumentation = instrumentation()) {
        val context = instrumentation.targetContext
        val packageName = context.packageName
        val uiAutomation: UiAutomation = instrumentation.uiAutomation
        val info =
            try {
                context.packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (_: SecurityException) {
                // Not a headlessly grantable permission.
            } catch (_: IOException) {
                // Shell pipe failed; downstream assertions report missing permissions.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (_: SecurityException) {
                // Appop unavailable on this release.
            } catch (_: IOException) {
                // Shell pipe failed; downstream assertions report missing access.
            }
        }
    }

    /** Resets PIN, preferences, and Room rules so every test starts from a clean deterministic baseline. */
    fun resetAppState(context: Context = targetContext()) {
        ParentPin.get(context).clear()
        SupervisionMaster.setEnabled(context, true)
        WebContentFilters.setEnabled(context, false)
        val prefs = ParentalControlsPrefs.get(context)
        prefs.replaceManagedBlockedPackages(emptySet())
        prefs.setRegisteredObserverPackages(emptySet())
        prefs.resetLimitStateForDay(RESET_SENTINEL_DAY)
        val rules = SupervisionRules.get(context)
        runBlocking {
            rules.setSchedule(BedtimeSchedule())
            rules.setDowntime(DowntimeSchedule())
            rules.setSchoolTime(SchoolTimeSchedule())
            rules.setDailyLimit(null)
            for (rule in rules.allRulesNow()) {
                rules.delete(rule)
            }
            rules.bonusesToday(RESET_SENTINEL_DAY)
        }
    }

    fun launchMain(
        device: UiDevice = device(),
        context: Context = targetContext(),
        action: String = Intent.ACTION_MAIN,
        extras: (Intent.() -> Unit)? = null,
        clearTask: Boolean = true,
    ) {
        val intent =
            Intent(action).setComponent(ComponentName(context.packageName, MAIN_ACTIVITY_CLASS))
        if (clearTask) {
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        extras?.invoke(intent)
        context.startActivity(intent)
        device.wait(Until.hasObject(By.pkg(context.packageName)), CONTENT_TIMEOUT_MS)
        assertGateAbsent(device)
    }

    fun launchSetupActivity(context: Context = targetContext()) {
        val intent =
            Intent(ParentalControlsIntentContract.ACTION_INSTALL_SUPERVISION_APP)
                .setComponent(ComponentName(context.packageName, SETUP_ACTIVITY_CLASS))
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun launchLockActivity(
        context: Context,
        activityClass: Class<out BaseLockActivity>,
        blockedPackage: String? = null,
    ) {
        val intent =
            BaseLockActivity
                .intent(context, activityClass, blockedPackage)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun assertGateAbsent(device: UiDevice) {
        assertNull(
            "permission gate showing",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
    }

    private fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation().uiAutomation.clearCache()
        }
    }

    fun waitText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(By.text(text))?.let { return it }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        val found = device.wait(Until.findObject(By.text(text)), 500L)
        assertNotNull("expected text '$text'", found)
        return requireNotNull(found)
    }

    fun waitTextContains(
        device: UiDevice,
        substring: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(By.textContains(substring))?.let { return it }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        val found = device.wait(Until.findObject(By.textContains(substring)), 500L)
        assertNotNull("expected text containing '$substring'", found)
        return requireNotNull(found)
    }

    fun waitDesc(
        device: UiDevice,
        desc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(By.desc(desc))?.let { return it }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        val found = device.wait(Until.findObject(By.desc(desc)), 500L)
        assertNotNull("expected contentDescription '$desc'", found)
        return requireNotNull(found)
    }

    fun waitAnyText(
        device: UiDevice,
        vararg texts: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): String {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            for (text in texts) {
                if (device.findObject(By.text(text)) != null) return text
            }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        throw AssertionError("none of [${texts.joinToString()}] appeared")
    }

    fun waitGone(
        device: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (device.findObject(By.text(text)) == null) return
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        clearAccessibilityCache()
        assertTrue(
            "expected text '$text' to disappear",
            device.findObject(By.text(text)) == null,
        )
    }

    fun waitUntil(
        description: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
        condition: () -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        assertTrue("timed out waiting for: $description", condition())
    }

    fun assertTextAbsent(
        device: UiDevice,
        text: String,
        timeoutMs: Long = ABSENT_TIMEOUT_MS,
    ) {
        assertNull(
            "unexpected text '$text'",
            device.wait(Until.findObject(By.text(text)), timeoutMs),
        )
    }

    fun scrollToText(
        device: UiDevice,
        text: String,
    ): UiObject2 {
        device.wait(Until.findObject(By.text(text)), SHORT_TIMEOUT_MS)?.let { return it }
        repeat(MAX_SCROLL_SWIPES) {
            swipeVertical(device, fromFraction = 0.75f, toFraction = 0.25f)
            device.findObject(By.text(text))?.let { return it }
        }
        repeat(MAX_SCROLL_SWIPES) {
            swipeVertical(device, fromFraction = 0.25f, toFraction = 0.75f)
            device.findObject(By.text(text))?.let { return it }
        }
        return waitText(device, text, SHORT_TIMEOUT_MS)
    }

    fun scrollToDesc(
        device: UiDevice,
        desc: String,
    ): UiObject2 {
        device.wait(Until.findObject(By.desc(desc)), SHORT_TIMEOUT_MS)?.let { return it }
        repeat(MAX_SCROLL_SWIPES) {
            swipeVertical(device, fromFraction = 0.75f, toFraction = 0.25f)
            device.findObject(By.desc(desc))?.let { return it }
        }
        return waitDesc(device, desc, SHORT_TIMEOUT_MS)
    }

    fun clickText(
        device: UiDevice,
        text: String,
    ) {
        val target = scrollToText(device, text)
        val bounds = target.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        SystemClock.sleep(CLICK_SETTLE_MS)
    }

    fun clickDesc(
        device: UiDevice,
        desc: String,
    ) {
        val target = scrollToDesc(device, desc)
        val bounds = target.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        SystemClock.sleep(CLICK_SETTLE_MS)
    }

    /**
     * Clicks [optionText] strictly inside the currently visible AlertDialog window (located via
     * its Cancel button's root container), preventing clicks from landing on duplicate labels in
     * the Activity window behind the dialog.
     */
    fun clickInDialog(
        device: UiDevice,
        optionText: String,
    ) {
        val cancelButton = waitText(device, CANCEL)
        var root = cancelButton
        while (root.parent != null) {
            root = root.parent
        }
        var option = root.findObject(By.text(optionText))
        if (option == null) {
            val bounds = root.visibleBounds
            repeat(3) {
                device.swipe(
                    bounds.centerX(),
                    (bounds.top + bounds.height() * 0.75f).toInt(),
                    bounds.centerX(),
                    (bounds.top + bounds.height() * 0.25f).toInt(),
                    15,
                )
                SystemClock.sleep(POLL_INTERVAL_MS)
                option = root.findObject(By.text(optionText))
                if (option != null) return@repeat
            }
        }
        assertNotNull("option '$optionText' not found inside open dialog", option)
        val bounds = requireNotNull(option).visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        SystemClock.sleep(CLICK_SETTLE_MS)
    }

    fun fillField(
        device: UiDevice,
        index: Int,
        value: String,
    ) {
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("no edit fields found", fields)
        val list = requireNotNull(fields)
        assertTrue("missing edit field $index (only ${list.size} present)", list.size > index)
        val field = list[index]
        field.click()
        SystemClock.sleep(POLL_INTERVAL_MS)
        field.text = value
        SystemClock.sleep(POLL_INTERVAL_MS)
    }

    fun isEffectivelyEnabled(
        device: UiDevice,
        text: String,
    ): Boolean {
        val node = scrollToText(device, text)
        var cursor: UiObject2? = node
        while (cursor != null) {
            if (!cursor.isEnabled) return false
            cursor = cursor.parent
        }
        return true
    }

    /**
     * Reads the checked state of a `SettingsSwitchRow` labeled [title]. Handles both merged
     * Compose `toggleable` nodes and separate switch descendants, failing loudly if absent.
     */
    fun switchChecked(
        device: UiDevice,
        title: String,
    ): Boolean {
        scrollToText(device, title)
        val merged = device.findObject(By.checkable(true).textContains(title))
        if (merged != null) return merged.isChecked
        val label = device.findObject(By.text(title)) ?: device.findObject(By.textContains(title))
        assertNotNull("switch row '$title' not found", label)
        var cursor: UiObject2? = label
        while (cursor != null) {
            if (cursor.isCheckable) return cursor.isChecked
            cursor = cursor.parent
        }
        val labelBounds = requireNotNull(label).visibleBounds
        val nearby =
            device
                .findObjects(By.checkable(true))
                .firstOrNull { checkable ->
                    val b = checkable.visibleBounds
                    labelBounds.centerY() in b.top..b.bottom ||
                        kotlin.math.abs(b.centerY() - labelBounds.centerY()) < 120
                }
        assertNotNull("no checkable switch node associated with '$title'", nearby)
        return requireNotNull(nearby).isChecked
    }

    fun ensureSwitchState(
        device: UiDevice,
        title: String,
        desired: Boolean,
    ) {
        if (switchChecked(device, title) != desired) {
            clickText(device, title)
        }
        val deadline = SystemClock.uptimeMillis() + SHORT_TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            if (switchChecked(device, title) == desired) return
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        assertEquals("switch '$title' did not reach $desired", desired, switchChecked(device, title))
    }

    fun createPinFromSetupScreen(
        device: UiDevice,
        pin: String = TEST_PIN,
    ) {
        waitText(device, PIN_SETUP_TITLE)
        fillField(device, 0, pin)
        fillField(device, 1, pin)
        clickText(device, SAVE)
    }

    fun unlockPinGate(
        device: UiDevice,
        pin: String = TEST_PIN,
    ) {
        waitText(device, PIN_CHALLENGE_HINT)
        fillField(device, 0, pin)
        clickText(device, PIN_UNLOCK)
    }

    fun openGatedScreen(
        device: UiDevice,
        dashboardRow: String,
        expectedDestinationText: String,
        pin: String = TEST_PIN,
    ) {
        clickText(device, dashboardRow)
        unlockPinGate(device, pin)
        waitText(device, expectedDestinationText)
    }

    fun firstSupervisableApp(context: Context = targetContext()): Pair<String, String>? {
        val pm = context.packageManager
        val exempt = ExemptPackages.resolve(context)
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, 0)
            }
        val apps =
            resolved
                .mapNotNull { it.activityInfo?.applicationInfo }
                .distinctBy { it.packageName }
                .filter { it.packageName !in exempt }
                .map { info ->
                    val label =
                        runCatching { pm.getApplicationLabel(info).toString() }
                            .getOrDefault(info.packageName)
                    info.packageName to label
                }.sortedBy { it.second.lowercase() }
        val counts = apps.groupingBy { it.second }.eachCount()
        return apps.firstOrNull { (_, label) ->
            label.isNotBlank() && label !in RESERVED_APP_LABELS && counts[label] == 1
        } ?: apps.firstOrNull()
    }

    private fun swipeVertical(
        device: UiDevice,
        fromFraction: Float,
        toFraction: Float,
    ) {
        val centerX = device.displayWidth / 2
        val startY = (device.displayHeight * fromFraction).toInt()
        val endY = (device.displayHeight * toFraction).toInt()
        device.swipe(centerX, startY, centerX, endY, 15)
        SystemClock.sleep(POLL_INTERVAL_MS)
    }
}
