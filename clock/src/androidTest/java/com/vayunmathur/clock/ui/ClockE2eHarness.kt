package com.vayunmathur.clock.ui

import android.app.Instrumentation
import android.app.NotificationManager
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.clock.data.Alarm
import com.vayunmathur.clock.data.ClockPrefs
import com.vayunmathur.clock.data.ClockRepository
import com.vayunmathur.clock.data.Timer
import com.vayunmathur.clock.platform.ALARM_RING_NOTIFICATION_ID
import com.vayunmathur.clock.platform.AlarmScheduler
import com.vayunmathur.clock.platform.StopwatchActionReceiver
import com.vayunmathur.clock.platform.WorldClockCities
import com.vayunmathur.clock.service.AlarmSoundService
import com.vayunmathur.clock.ui.components.sendTimerNotification
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.time.Instant

/**
 * Shared UiAutomator harness for Clock instrumented E2E tests.
 *
 * Uses UiDevice polling (not compose-test, whose Espresso idle-sync reflects on removed
 * InputManager APIs), deterministic fixed fixtures, and [SystemClock.uptimeMillis] for every
 * polling deadline so tests stay offline-reliable on headless `Medium_Phone`.
 */
internal object ClockE2eHarness {
    const val CONTENT_TIMEOUT_MS = 15_000L
    const val SHORT_TIMEOUT_MS = 5_000L
    const val GATE_TIMEOUT_MS = 3_000L
    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

    const val TAB_CLOCK = "Clock"
    const val TAB_ALARM = "Alarm"
    const val TAB_TIMER = "Timer"
    const val TAB_STOPWATCH = "Stopwatch"

    /** Fixed deterministic fixture timestamp (2026-01-17T12:00:00Z). */
    val FIXED_INSTANT: Instant = Instant.fromEpochMilliseconds(1_768_651_200_000L)

    /** Fixed deterministic past timestamp (2001-09-09T01:46:40Z). */
    val FIXED_PAST_INSTANT: Instant = Instant.fromEpochMilliseconds(1_000_000_000_000L)

    /** Fixed deterministic future timestamp (2100-01-01T00:00:00Z). */
    val FIXED_FUTURE_INSTANT: Instant = Instant.fromEpochMilliseconds(4_102_444_800_000L)

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    fun instrumentation(): Instrumentation = InstrumentationRegistry.getInstrumentation()

    fun device(): UiDevice = UiDevice.getInstance(instrumentation())

    fun targetContext(): Context = instrumentation().targetContext

    fun packageName(): String = targetContext().packageName

    fun repository(): ClockRepository = ClockRepository.get(targetContext())

    /**
     * Minimal suspend runner. `runBlocking` cannot be used in instrumented tests here because the
     * test APK and app APK carry different coroutines linkage.
     */
    fun <T> block(call: suspend () -> T): T {
        var result: Result<T>? = null
        val latch = CountDownLatch(1)
        call.startCoroutine(
            object : Continuation<T> {
                override val context = EmptyCoroutineContext

                override fun resumeWith(r: Result<T>) {
                    result = r
                    latch.countDown()
                }
            },
        )
        check(latch.await(30, TimeUnit.SECONDS)) { "suspend call timed out" }
        return result!!.getOrThrow()
    }

    fun clearCache() {
        instrumentation().uiAutomation.clearCache()
    }

    /** Polls [cond] until true using monotonic [SystemClock.uptimeMillis] deadlines. */
    fun awaitUntil(
        description: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
        pollMs: Long = 100L,
        cond: () -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearCache()
            val met =
                try {
                    cond()
                } catch (_: StaleObjectException) {
                    false
                }
            if (met) return
            SystemClock.sleep(pollMs)
        }
        throw AssertionError("timed out after ${timeoutMs}ms waiting for: $description")
    }

    fun grantAllRequestedPermissions() {
        val inst = instrumentation()
        val ctx = inst.targetContext
        grantAllRequestedPermissions(inst.uiAutomation, ctx.packageManager, ctx.packageName)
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
                // Shell pipe failed; gate assertion reports any missing grant.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (_: SecurityException) {
                // Appop absent on this API level.
            } catch (_: IOException) {
                // Shell pipe failed; gate assertion reports any missing grant.
            }
        }
    }

    /**
     * Resets Room alarms/timers, world-clock cities, stopwatch state, alarm defaults, and any
     * lingering sound service or ring notification so every test runs against clean deterministic
     * state regardless of execution order.
     */
    fun resetAppState() {
        val ctx = targetContext()
        val repo = ClockRepository.get(ctx)
        val prefs = ClockPrefs.get(ctx)
        val ds = prefs.dataStore

        ctx.stopService(Intent(ctx, AlarmSoundService::class.java))
        ctx.getSystemService(NotificationManager::class.java)?.apply {
            cancel(ALARM_RING_NOTIFICATION_ID)
            cancel(StopwatchActionReceiver.STOPWATCH_NOTIFICATION_ID)
        }

        block {
            repo.getAllAlarms().forEach { alarm ->
                runCatching { AlarmScheduler.cancel(ctx, alarm) }
                runCatching { repo.deleteAlarm(alarm) }
            }
            repo.getAllTimers().forEach { timer ->
                runCatching { sendTimerNotification(ctx, timer, false) }
                runCatching { repo.deleteTimer(timer) }
            }
            WorldClockCities.set(ds, emptyList())
            ds.setBoolean(StopwatchActionReceiver.KEY_STOPWATCH_RUNNING, false)
            ds.setLong(StopwatchActionReceiver.KEY_STOPWATCH_TOTAL, 0L)
            ds.setLong(StopwatchActionReceiver.KEY_STOPWATCH_START, 0L)
            ds.setLong(StopwatchActionReceiver.KEY_STOPWATCH_START_MONO, 0L)
            ds.setString(StopwatchActionReceiver.KEY_STOPWATCH_LAPS, "")
            prefs.setDefaultVibrate(ClockPrefs.DEFAULT_VIBRATE)
            prefs.setDefaultSnoozeMinutes(ClockPrefs.DEFAULT_SNOOZE_MINUTES)
            prefs.setDefaultGradualVolumeSeconds(ClockPrefs.DEFAULT_GRADUAL_SECONDS)
            ds.removeKeys(listOf(ClockPrefs.KEY_DEFAULT_RINGTONE))
        }
    }

    fun launch(device: UiDevice = device()): UiDevice {
        val ctx = targetContext()
        val pkg = ctx.packageName
        grantAllRequestedPermissions()
        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)
        assertNotNull("no launcher intent for $pkg", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        assertTrue(
            "app package $pkg did not come to foreground",
            device.wait(Until.hasObject(By.pkg(pkg)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Alarm tab never appeared; the app may have crashed or stalled on launch",
            waitText(device, TAB_ALARM, CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.findObject(By.text(PERMISSION_GATE_TITLE)),
        )
        return device
    }

    fun relaunch(device: UiDevice): UiDevice = launch(device)

    private fun waitSelector(
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearCache()
            val found =
                try {
                    device.findObject(selector)
                } catch (_: StaleObjectException) {
                    null
                }
            if (found != null) return found
            SystemClock.sleep(100L)
        }
        clearCache()
        return try {
            device.findObject(selector)
        } catch (_: StaleObjectException) {
            null
        }
    }

    fun waitText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? = waitSelector(device, By.text(text), timeoutMs)

    fun waitTextContains(
        device: UiDevice,
        part: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? = waitSelector(device, By.textContains(part), timeoutMs)

    fun waitDesc(
        device: UiDevice,
        desc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? = waitSelector(device, By.desc(desc), timeoutMs)

    fun waitDescContains(
        device: UiDevice,
        part: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? = waitSelector(device, By.descContains(part), timeoutMs)

    /**
     * Checks enabled state on the control's clickable ancestor container (or [node] itself),
     * since Material3 Button/IconButton puts `enabled=false` on the clickable wrapper.
     */
    fun isControlEnabled(node: UiObject2?): Boolean {
        var cur = node ?: return false
        repeat(6) {
            if (!cur.isEnabled) return false
            if (cur.isClickable) return true
            cur = cur.parent ?: return cur.isEnabled
        }
        return true
    }

    fun assertText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitText(device, text, timeoutMs)
        assertNotNull("expected text '$text'", obj)
        return obj!!
    }

    fun assertTextContains(
        device: UiDevice,
        part: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitTextContains(device, part, timeoutMs)
        assertNotNull("expected text containing '$part'", obj)
        return obj!!
    }

    fun assertNoText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ) {
        awaitUntil("text '$text' absent", timeoutMs) { !device.hasObject(By.text(text)) }
    }

    fun assertNoDesc(
        device: UiDevice,
        desc: String,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ) {
        awaitUntil("desc '$desc' absent", timeoutMs) {
            !device.hasObject(By.desc(desc)) && !device.hasObject(By.descContains(desc))
        }
    }

    fun waitUntilGone(
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ) {
        awaitUntil("selector gone", timeoutMs) { !device.hasObject(selector) }
    }

    /**
     * Selects a bottom-navigation tab by picking the bottom-most match for [tabLabel], so a card
     * label or dialog title sharing the same text (e.g. "Alarm" or "Timer") is never tapped
     * instead of the tab bar.
     */
    fun selectTab(
        device: UiDevice,
        tabLabel: String,
    ) {
        assertText(device, tabLabel)
        val matches = device.findObjects(By.text(tabLabel))
        assertTrue("expected tab '$tabLabel'", matches.isNotEmpty())
        val tab = matches.maxBy { it.visibleBounds.bottom }
        tab.click()
        device.waitForIdle()
    }

    /**
     * Finds a clickable node whose own contentDescription or descendant contentDescription matches
     * [desc] (handles both merged and unmerged Compose semantics trees).
     */
    fun findClickableByDesc(
        device: UiDevice,
        desc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val pkg = packageName()
        val scopePkg = desc == "Back"
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearCache()
            val direct =
                if (scopePkg) {
                    device.findObject(By.pkg(pkg).clickable(true).desc(desc))
                        ?: device.findObject(By.pkg(pkg).clickable(true).hasDescendant(By.desc(desc)))
                        ?: device.findObject(By.pkg(pkg).desc(desc))
                } else {
                    device.findObject(By.clickable(true).desc(desc))
                        ?: device.findObject(By.clickable(true).hasDescendant(By.desc(desc)))
                        ?: device.findObject(By.clickable(true).descContains(desc))
                        ?: device.findObject(By.clickable(true).hasDescendant(By.descContains(desc)))
                        ?: device.findObject(By.desc(desc))
                }
            if (direct != null) return direct
            SystemClock.sleep(100L)
        }
        return null
    }

    fun clickClickableByDesc(
        device: UiDevice,
        desc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val target = findClickableByDesc(device, desc, timeoutMs)
        assertNotNull("expected clickable control with desc '$desc'", target)
        target!!.click()
        device.waitForIdle()
    }

    fun clickText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val start = SystemClock.uptimeMillis()
        val deadline = start + timeoutMs
        var target: UiObject2? = null
        while (SystemClock.uptimeMillis() < deadline) {
            clearCache()
            target =
                device.findObject(By.clickable(true).text(text))
                    ?: device.findObject(By.clickable(true).hasDescendant(By.text(text)))
            if (target != null) break
            val plain = device.findObject(By.text(text))
            if (plain != null && SystemClock.uptimeMillis() - start >= 500L) {
                target = plain
                break
            }
            SystemClock.sleep(100L)
        }
        assertNotNull("expected text '$text' to click", target)
        target!!.click()
        device.waitForIdle()
    }

    fun clickTextContains(
        device: UiDevice,
        part: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val target = waitTextContains(device, part, timeoutMs)
        assertNotNull("expected text containing '$part' to click", target)
        target!!.click()
        device.waitForIdle()
    }

    /**
     * Finds a checkable switch/checkbox/toggle row associated with [label], handling both merged
     * `toggleable` rows (`By.checkable(true).text(label)`) and unmerged children.
     */
    fun findToggleByText(
        device: UiDevice,
        label: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearCache()
            device.findObject(By.checkable(true).text(label))?.let { return it }
            device.findObject(By.checkable(true).textContains(label))?.let { return it }
            device.findObject(By.checkable(true).hasDescendant(By.text(label)))?.let { return it }
            device.findObject(By.checkable(true).descContains(label))?.let { return it }
            SystemClock.sleep(100L)
        }
        return null
    }

    /** Finds a checkable control by its accessibility content description (exact or substring). */
    fun findCheckableByDesc(
        device: UiDevice,
        descPart: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearCache()
            device.findObject(By.checkable(true).desc(descPart))?.let { return it }
            device.findObject(By.checkable(true).descContains(descPart))?.let { return it }
            device.findObject(By.checkable(true).hasDescendant(By.descContains(descPart)))?.let { return it }
            val byDesc = device.findObject(By.descContains(descPart))
            if (byDesc != null) {
                byDesc.findObject(By.checkable(true))?.let { return it }
                var cur: UiObject2? = byDesc
                repeat(4) {
                    val c = cur ?: return@repeat
                    if (c.isCheckable) return c
                    cur = c.parent
                }
            }
            SystemClock.sleep(100L)
        }
        return null
    }

    fun isSoftKeyboardVisible(): Boolean {
        val output =
            try {
                instrumentation()
                    .uiAutomation
                    .executeShellCommand("dumpsys input_method")
                    .use { pfd ->
                        java.io
                            .FileInputStream(pfd.fileDescriptor)
                            .bufferedReader()
                            .readText()
                    }
            } catch (_: IOException) {
                return false
            }
        return output.contains("mInputShown=true")
    }

    fun dismissImeIfShown(device: UiDevice) {
        if (isSoftKeyboardVisible()) {
            device.pressBack()
            SystemClock.sleep(300L)
            device.waitForIdle()
            clearCache()
        }
    }

    fun setEditText(
        device: UiDevice,
        index: Int,
        value: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        var target: UiObject2? = null
        awaitUntil("EditText[$index] present", timeoutMs) {
            val fields = device.findObjects(By.clazz("android.widget.EditText"))
            if (index < fields.size) {
                target = fields[index]
                true
            } else {
                false
            }
        }
        val field = target!!
        field.click()
        field.setText(value)
        device.waitForIdle()
        dismissImeIfShown(device)
    }

    /**
     * Dismisses a soft keyboard only if [expectedVisibleText] is obscured; avoids blindly pressing
     * Back when no IME is open (which would dismiss an AlertDialog).
     */
    fun ensureVisibleAfterEdit(
        device: UiDevice,
        expectedVisibleText: String,
    ): UiObject2 {
        waitText(device, expectedVisibleText, 1_500L)?.let { return it }
        device.pressBack()
        device.waitForIdle()
        return assertText(device, expectedVisibleText, CONTENT_TIMEOUT_MS)
    }

    /** Creates an alarm from the Alarm tab (empty state CTA or Add FAB) via NewAlarmDialog. */
    fun createAlarmViaUi(
        device: UiDevice,
        name: String,
    ) {
        val emptyCta = device.findObject(By.text("Set an alarm"))
        if (emptyCta != null) {
            emptyCta.click()
        } else {
            clickClickableByDesc(device, "Add")
        }
        assertText(device, "Save")
        if (name.isNotEmpty()) {
            setEditText(device, 0, name)
        }
        val save = ensureVisibleAfterEdit(device, "Save")
        save.click()
        waitUntilGone(device, By.text("Save"))
        if (name.isNotEmpty()) {
            assertText(device, name)
        }
    }

    /** Horizontal swipe right on content region (`Alarm -> Clock` in `CLOCK_SWIPE_PAGES`). */
    fun swipeRightOnContent(device: UiDevice) {
        val y = (device.displayHeight * 0.45f).toInt()
        val startX = (device.displayWidth * 0.15f).toInt()
        val endX = (device.displayWidth * 0.85f).toInt()
        device.swipe(startX, y, endX, y, 15)
        device.waitForIdle()
    }

    /** Horizontal swipe left on content region (`Clock -> Alarm` in `CLOCK_SWIPE_PAGES`). */
    fun swipeLeftOnContent(device: UiDevice) {
        val y = (device.displayHeight * 0.45f).toInt()
        val startX = (device.displayWidth * 0.85f).toInt()
        val endX = (device.displayWidth * 0.15f).toInt()
        device.swipe(startX, y, endX, y, 15)
        device.waitForIdle()
    }

    fun seedAlarm(alarm: Alarm): Alarm =
        block {
            val repo = repository()
            val id = repo.upsertAlarm(alarm)
            repo.getAlarm(id)
        }

    fun seedTimer(timer: Timer): Timer =
        block {
            val repo = repository()
            val id = repo.upsertTimer(timer)
            repo.getTimer(id)
        }
}
