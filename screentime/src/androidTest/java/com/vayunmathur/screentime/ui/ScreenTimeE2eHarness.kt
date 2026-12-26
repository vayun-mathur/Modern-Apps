package com.vayunmathur.screentime.ui

import android.app.Instrumentation
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.screentime.data.AppTimer
import com.vayunmathur.screentime.data.PausedApps
import com.vayunmathur.screentime.data.ScreenTimePrefs
import com.vayunmathur.screentime.data.ScreenTimeRules
import com.vayunmathur.screentime.data.WindDownSchedule
import com.vayunmathur.screentime.intents.ScreenTimeEntryIntent
import com.vayunmathur.screentime.platform.SpentState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/**
 * Shared UiAutomator + Room/prefs harness for `:screentime` instrumentation E2E tests.
 *
 * Uses UiDevice polling rather than ComposeTestRule (Compose Espresso idle-sync reflects
 * on hidden InputManager APIs removed on current Android releases). Every shell command
 * drains its stdout pipe to EOF so `pm grant` and `appops set` complete synchronously
 * before any activity launch.
 */
internal object ScreenTimeE2eHarness {
    const val TIMEOUT_MS = 20_000L
    const val SHORT_TIMEOUT_MS = 5_000L
    const val GONE_TIMEOUT_MS = 5_000L
    const val POLL_MS = 250L
    const val CLICK_SETTLE_MS = 500L
    const val SWIPE_SETTLE_MS = 700L
    const val MAX_SCROLLS = 6
    const val SCROLL_STEPS = 12
    const val SWIPE_STEPS = 14
    const val SCROLL_FROM = 0.75
    const val SCROLL_TO = 0.30
    const val SWIPE_LEFT_FRAC = 0.22
    const val SWIPE_RIGHT_FRAC = 0.78

    const val MAIN_ACTIVITY = "com.vayunmathur.screentime.MainActivity"
    const val PREFERRED_FIXTURE_PKG = "com.android.settings"
    const val PERMISSION_MANAGE_APP_OPS = "android.permission.MANAGE_APP_OPS_MODES"

    // Strings matching res/values/strings.xml verbatim
    const val APP_NAME = "Screen Time"
    const val PERIOD_WEEK = "Week"
    const val PERIOD_DAY = "Day"
    const val PERIOD_LIMITS = "Limits"
    const val STAT_TOTAL = "Total screen time"
    const val STAT_DAILY_AVERAGE = "Daily average"
    const val STAT_HOURLY_AVERAGE = "Hourly average"
    const val RANGE_TODAY = "Today"
    const val WEEK_RANGE_SEP = " – "
    const val CHART_DESC_PREFIX = "Usage chart"

    const val NO_ACCESS_TITLE = "Usage access is off"
    const val NO_ACCESS_HINT = "Allow usage access in Settings to view screen time."
    const val NO_ACCESS_ACTION = "Open usage access"
    const val NO_ACCESS_UNAVAILABLE = "Usage access settings are unavailable on this device."
    const val NO_USAGE_TITLE = "Nothing used yet"
    const val NO_USAGE_HINT = "Apps you use will appear here."
    const val APP_PAUSED = "Paused"

    const val LIMITS_TITLE = "App limits"
    const val LIMITS_HINT =
        "Apps pause automatically when they reach their daily limit. Tap an app to set or change its limit."

    const val DETAILS_TITLE = "Time spent"
    const val DETAILS_USAGE = "Usage"
    const val DETAILS_TIMER = "Timer"
    const val DETAILS_PAUSE_TITLE = "Pause"
    const val DETAILS_PAUSE_APP = "Pause this app"
    const val DETAILS_PAUSE_APP_HINT = "Blocks this app until unpaused."
    const val DETAILS_NO_APP = "Select an app from the dashboard."

    const val TIMER_NONE = "No timer"
    const val TIMER_15_MIN = "15 min"
    const val TIMER_30_MIN = "30 min"
    const val TIMER_45_MIN = "45 min"
    const val TIMER_1_H = "1 h"

    const val WINDDOWN_TITLE = "Wind Down"
    const val WINDDOWN_ENABLE = "Use wind-down"
    const val WINDDOWN_ENABLE_HINT = "Apply grayscale and quiet mode on a schedule."
    const val WINDDOWN_START = "Starts at"
    const val WINDDOWN_END = "Ends at"
    const val WINDDOWN_EFFECTS = "Effects"
    const val WINDDOWN_GRAYSCALE = "Grayscale"
    const val WINDDOWN_GRAYSCALE_HINT = "Show the screen in black and white."
    const val WINDDOWN_GRAYSCALE_UNAVAILABLE = "System grayscale needs MAOS wellbeing access."
    const val WINDDOWN_DND = "Do Not Disturb"
    const val WINDDOWN_DND_HINT = "Silence calls and notifications (needs DND access)."
    const val WINDDOWN_CUSTOM = "Custom wind down"
    const val WINDDOWN_FOR_30_MIN = "Wind down for 30 min"
    const val WINDDOWN_FOR_1_H = "Wind down for 1 h"
    const val WINDDOWN_FOR_2_H = "Wind down for 2 h"
    const val WINDDOWN_ACTIVE_UNTIL_PREFIX = "Wind down is on until "
    const val WINDDOWN_END_NOW = "End now"

    const val FRICTION_NUDGE_TITLE = "Still want this?"
    const val FRICTION_NUDGE_HINT = "Take a moment before opening this app."
    const val FRICTION_SPENT_TITLE = "Time's up"
    const val FRICTION_SPENT_HINT = "Paused until midnight."
    const val FRICTION_BREAK = "Take a break"
    const val FRICTION_CONTINUE = "Continue"
    const val FRICTION_OPEN_ANYWAY = "Open anyway"

    const val SAVE = "Save"
    const val CANCEL = "Cancel"

    fun instrumentation(): Instrumentation = InstrumentationRegistry.getInstrumentation()

    fun device(): UiDevice = UiDevice.getInstance(instrumentation())

    fun targetContext(): Context = instrumentation().targetContext

    fun packageName(): String = targetContext().packageName

    fun runShellCommand(command: String): String {
        val pfd = instrumentation().uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
    }

    fun grantAllPermissions(grantUsageAccess: Boolean = true) {
        val ctx = targetContext()
        val pkg = ctx.packageName
        val info =
            try {
                ctx.packageManager.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $pkg not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                runShellCommand("pm grant $pkg $permission")
            } catch (_: Exception) {
                // Non-runtime or privileged permissions cannot be pm-granted headlessly.
            }
        }
        setUsageAccess(grantUsageAccess)
        try {
            runShellCommand("appops set $pkg SCHEDULE_EXACT_ALARM allow")
        } catch (_: Exception) {
        }
    }

    fun setUsageAccess(allow: Boolean) {
        val pkg = packageName()
        val mode = if (allow) "allow" else "ignore"
        try {
            runShellCommand("appops set $pkg GET_USAGE_STATS $mode")
        } catch (_: Exception) {
        }
    }

    fun canSelfGrantUsageAccess(context: Context): Boolean =
        context.checkSelfPermission(PERMISSION_MANAGE_APP_OPS) == PackageManager.PERMISSION_GRANTED

    /** Resets all Room tables and SharedPreferences to clean deterministic defaults. */
    fun resetState(context: Context = targetContext()) {
        runBlocking {
            val rules = ScreenTimeRules.get(context)
            for (timer in rules.allTimersNow()) {
                rules.delete(timer)
            }
            rules.setPaused(PausedApps())
            rules.setWindDown(WindDownSchedule())
        }
        val prefs = ScreenTimePrefs(context)
        prefs.setManualWindDownUntil(0L)
        prefs.setSpentPackages(emptySet())
        prefs.setSuspendedPackages(emptySet())
        prefs.setRegisteredObserverPackages(emptySet())
        prefs.clearGrayscaleApplied()
        prefs.clearDndApplied()
    }

    fun seedTimer(
        context: Context,
        packageName: String,
        minutes: Int,
    ) {
        runBlocking {
            ScreenTimeRules.get(context).upsert(AppTimer(packageName, minutes))
        }
    }

    fun seedPaused(
        context: Context,
        packages: List<String>,
    ) {
        runBlocking {
            ScreenTimeRules.get(context).setPaused(PausedApps(pausedPackages = packages))
        }
    }

    fun seedWindDown(
        context: Context,
        schedule: WindDownSchedule,
    ) {
        runBlocking {
            ScreenTimeRules.get(context).setWindDown(schedule)
        }
    }

    /**
     * Resolves a deterministic, real, non-self launchable app installed on the device
     * (matching [com.vayunmathur.screentime.platform.ScreenTimeViewModel]'s launcher query).
     * Prefers `com.android.settings`, falling back to the first alphabetically sorted package.
     */
    fun resolveDeterministicApp(context: Context = targetContext()): Pair<String, String> {
        val pm = context.packageManager
        val self = context.packageName
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val infos =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(launcherIntent, 0)
            }
        val apps =
            infos
                .mapNotNull { it.activityInfo?.applicationInfo }
                .distinctBy { it.packageName }
                .filter { it.packageName != self }
                .map { info ->
                    val label = runCatching { pm.getApplicationLabel(info).toString() }.getOrDefault(info.packageName)
                    info.packageName to label
                }.sortedBy { it.second.lowercase() }
        assertTrue("expected at least one non-self launchable app on device", apps.isNotEmpty())
        return apps.firstOrNull { it.first == PREFERRED_FIXTURE_PKG } ?: apps.first()
    }

    fun launchMain(
        device: UiDevice,
        context: Context = targetContext(),
        action: String = Intent.ACTION_MAIN,
    ) {
        val pkg = context.packageName
        val intent =
            Intent(action)
                .setComponent(ComponentName(pkg, MAIN_ACTIVITY))
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        assertTrue(
            "expected package $pkg in foreground after launch",
            device.wait(Until.hasObject(By.pkg(pkg)), TIMEOUT_MS),
        )
    }

    fun launchDashboardAlias(
        device: UiDevice,
        context: Context = targetContext(),
    ) {
        launchMain(device, context, action = ScreenTimeEntryIntent.ACTION_DASHBOARD)
    }

    fun launchWindDown(
        device: UiDevice,
        context: Context = targetContext(),
    ) {
        launchMain(device, context, action = ScreenTimeEntryIntent.ACTION_BEDTIME_SETTINGS)
    }

    fun launchAppDetails(
        device: UiDevice,
        context: Context = targetContext(),
        targetPackage: String?,
    ) {
        val pkg = context.packageName
        val intent =
            Intent(ScreenTimeEntryIntent.ACTION_APP_DETAILS)
                .setComponent(ComponentName(pkg, MAIN_ACTIVITY))
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        if (targetPackage != null) {
            intent.putExtra(ScreenTimeEntryIntent.EXTRA_DETAILS_PACKAGE, targetPackage)
        }
        context.startActivity(intent)
        assertTrue(
            "expected package $pkg in foreground after AppDetails launch",
            device.wait(Until.hasObject(By.pkg(pkg)), TIMEOUT_MS),
        )
    }

    fun launchSuspendedAppDetails(
        device: UiDevice,
        context: Context = targetContext(),
        targetPackage: String,
    ) {
        val pkg = context.packageName
        val intent =
            Intent(ScreenTimeEntryIntent.ACTION_SHOW_SUSPENDED_APP_DETAILS)
                .setComponent(ComponentName(pkg, MAIN_ACTIVITY))
                .setData(Uri.parse("package:$targetPackage"))
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        assertTrue(
            "expected package $pkg in foreground after suspended details launch",
            device.wait(Until.hasObject(By.pkg(pkg)), TIMEOUT_MS),
        )
    }

    fun launchFriction(
        device: UiDevice,
        context: Context = targetContext(),
        targetPackage: String,
        nudge: Boolean,
    ) {
        val intent =
            FrictionActivity
                .intent(context, targetPackage, nudge)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        assertTrue(
            "expected FrictionActivity in foreground",
            device.wait(Until.hasObject(By.pkg(context.packageName)), TIMEOUT_MS),
        )
    }

    fun waitText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), timeoutMs)
        assertNotNull("expected text '$text' to appear", obj)
        return requireNotNull(obj)
    }

    fun waitTextContains(
        device: UiDevice,
        part: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = device.wait(Until.findObject(By.textContains(part)), timeoutMs)
        assertNotNull("expected text containing '$part' to appear", obj)
        return requireNotNull(obj)
    }

    fun waitDesc(
        device: UiDevice,
        desc: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = device.wait(Until.findObject(By.desc(desc)), timeoutMs)
        assertNotNull("expected contentDescription '$desc' to appear", obj)
        return requireNotNull(obj)
    }

    fun waitDescContains(
        device: UiDevice,
        part: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = device.wait(Until.findObject(By.descContains(part)), timeoutMs)
        assertNotNull("expected contentDescription containing '$part' to appear", obj)
        return requireNotNull(obj)
    }

    fun waitAny(
        device: UiDevice,
        vararg texts: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): String {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) {
                if (device.findObject(By.text(t)) != null) return t
            }
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("none appeared within ${timeoutMs}ms: ${texts.joinToString()}")
    }

    fun assertNoText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = 1_500L,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (device.findObject(By.text(text)) == null) return
            Thread.sleep(POLL_MS)
        }
        assertNull("unexpected text '$text' is visible", device.findObject(By.text(text)))
    }

    fun waitGone(
        device: UiDevice,
        text: String,
        timeoutMs: Long = GONE_TIMEOUT_MS,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (device.findObject(By.text(text)) == null) return
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("text '$text' did not disappear within ${timeoutMs}ms")
    }

    fun clickCenter(
        device: UiDevice,
        obj: UiObject2,
    ) {
        val b = obj.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(CLICK_SETTLE_MS)
    }

    fun clickText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        clickCenter(device, waitText(device, text, timeoutMs))
    }

    fun clickTextIfPresent(
        device: UiDevice,
        text: String,
        timeoutMs: Long = 2_000L,
    ): Boolean {
        val obj = device.wait(Until.findObject(By.text(text)), timeoutMs) ?: return false
        clickCenter(device, obj)
        return true
    }

    fun clickDesc(
        device: UiDevice,
        desc: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        clickCenter(device, waitDesc(device, desc, timeoutMs))
    }

    fun scrollToText(
        device: UiDevice,
        text: String,
    ): UiObject2 {
        repeat(MAX_SCROLLS) {
            device.findObject(By.text(text))?.let { return it }
            swipeUp(device)
        }
        return waitText(device, text)
    }

    fun scrollToTextContains(
        device: UiDevice,
        part: String,
    ): UiObject2 {
        repeat(MAX_SCROLLS) {
            device.findObject(By.textContains(part))?.let { return it }
            swipeUp(device)
        }
        return waitTextContains(device, part)
    }

    fun scrollUpToText(
        device: UiDevice,
        text: String,
    ): UiObject2 {
        repeat(MAX_SCROLLS) {
            device.findObject(By.text(text))?.let { return it }
            swipeDown(device)
        }
        return waitText(device, text)
    }

    fun swipeUp(device: UiDevice) {
        device.swipe(
            device.displayWidth / 2,
            (device.displayHeight * SCROLL_FROM).toInt(),
            device.displayWidth / 2,
            (device.displayHeight * SCROLL_TO).toInt(),
            SCROLL_STEPS,
        )
        Thread.sleep(CLICK_SETTLE_MS)
    }

    fun swipeDown(device: UiDevice) {
        device.swipe(
            device.displayWidth / 2,
            (device.displayHeight * SCROLL_TO).toInt(),
            device.displayWidth / 2,
            (device.displayHeight * SCROLL_FROM).toInt(),
            SCROLL_STEPS,
        )
        Thread.sleep(CLICK_SETTLE_MS)
    }

    /**
     * Swipes horizontally across the usage card strictly inside the middle 56% of screen
     * width so Android edge-swipe Back gesture is never triggered.
     *
     * [toPreviousPage] = true drags left-to-right (steps back one day/week in HorizontalPager);
     * false drags right-to-left (steps forward one day/week).
     */
    fun swipeUsageCard(
        device: UiDevice,
        toPreviousPage: Boolean,
    ) {
        val anchor =
            device.findObject(By.descContains(CHART_DESC_PREFIX))
                ?: waitText(device, STAT_TOTAL)
        val y = anchor.visibleBounds.centerY()
        val leftX = (device.displayWidth * SWIPE_LEFT_FRAC).toInt()
        val rightX = (device.displayWidth * SWIPE_RIGHT_FRAC).toInt()
        if (toPreviousPage) {
            device.swipe(leftX, y, rightX, y, SWIPE_STEPS)
        } else {
            device.swipe(rightX, y, leftX, y, SWIPE_STEPS)
        }
        Thread.sleep(SWIPE_SETTLE_MS)
    }

    /**
     * Reads the checked state of a [com.vayunmathur.library.ui.SettingsSwitchRow] whose
     * toggleable container encloses [title].
     */
    fun findRowSwitchChecked(
        device: UiDevice,
        title: String,
    ): Boolean? {
        val rowText = waitText(device, title)
        val rowCenterY = rowText.visibleBounds.centerY()
        val checkables = device.findObjects(By.checkable(true))
        val enclosing =
            checkables.firstOrNull { node ->
                val b = node.visibleBounds
                rowCenterY in b.top..b.bottom
            }
        return enclosing?.isChecked
    }

    fun readTextContains(
        device: UiDevice,
        part: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): String {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val text =
                try {
                    device.findObject(By.textContains(part))?.text
                } catch (_: StaleObjectException) {
                    null
                }
            if (text != null) return text
            Thread.sleep(POLL_MS)
        }
        return waitTextContains(device, part, SHORT_TIMEOUT_MS).text
    }

    fun visibleTextsContains(
        device: UiDevice,
        part: String,
    ): List<String> =
        device.findObjects(By.textContains(part)).mapNotNull { obj ->
            try {
                obj.text
            } catch (_: StaleObjectException) {
                null
            }
        }

    fun waitUntil(
        description: String,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
        predicate: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val matched =
                try {
                    predicate()
                } catch (_: StaleObjectException) {
                    false
                }
            if (matched) return
            Thread.sleep(POLL_MS)
        }
        val finalMatched =
            try {
                predicate()
            } catch (_: StaleObjectException) {
                false
            }
        assertTrue("timed out waiting for: $description", finalMatched)
    }

    fun isSpent(
        context: Context,
        packageName: String,
    ): Boolean = SpentState(context).hasSpent(packageName)
}
