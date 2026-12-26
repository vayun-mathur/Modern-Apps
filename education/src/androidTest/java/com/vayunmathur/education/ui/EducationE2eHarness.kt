package com.vayunmathur.education.ui

import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import com.vayunmathur.education.data.EducationRepository
import com.vayunmathur.education.data.Learner
import com.vayunmathur.education.data.SkillProgress
import com.vayunmathur.education.platform.EducationAchievements
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException
import kotlin.math.abs

/**
 * Shared UiAutomator harness for `:education` E2E tests.
 *
 * Uses UiDevice accessibility-tree polling (not compose-test's Espresso
 * idle-sync, which reflects on removed InputManager APIs on current Android
 * releases). Every test resets Room + DataStore before launching so tests are
 * isolated and order-independent within a single instrumentation process.
 */
internal object EducationE2eHarness {
    const val CONTENT_TIMEOUT_MS = 20_000L
    const val SHORT_TIMEOUT_MS = 3_000L
    const val GATE_TIMEOUT_MS = 5_000L
    const val POLL_INTERVAL_MS = 150L
    const val MAX_SCROLLS = 10
    const val SCROLL_STEPS = 20

    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
    const val EDIT_TEXT_CLASS = "android.widget.EditText"
    const val LEARN_TITLE = "Learn"
    const val SETTINGS_DESC = "Settings"
    const val BADGES_DESC = "Badges"
    const val BACK_DESC = "Back"
    const val DELETE_DESC = "Delete"
    const val ACHIEVEMENT_BANNER_TITLE = "Achievement Unlocked!"

    const val GATE_TITLE = "Grown-ups only"
    const val PARENT_TITLE = "Parent settings"
    const val NEW_PIN_LABEL = "New PIN"
    const val SAVE_LABEL = "Save"
    const val SAVED_LABEL = "Saved"
    const val ENTER_LABEL = "Enter"
    const val CANCEL_LABEL = "Cancel"
    const val OK_LABEL = "OK"
    const val INCORRECT_PIN_LABEL = "Incorrect PIN"

    private const val NEXT_MONTH_DESC = "Change to next month"
    private const val SWITCH_TO_INPUT_MODE_DESC = "Switch to text input mode"
    private const val FALLBACK_FUTURE_DATE_INPUT = "06152030"

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    fun targetContext(): Context = InstrumentationRegistry.getInstrumentation().targetContext

    fun packageName(): String = targetContext().packageName

    fun clearA11yCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
        }
    }

    /**
     * Material3 `Button`/`IconButton` puts `enabled=false` on the clickable or
     * `android.widget.Button` container rather than the inner `TextView` or icon child.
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
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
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

    fun findObjectsFresh(
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): List<UiObject2> {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            val found = device.findObjects(selector)
            if (found.isNotEmpty()) return found
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        clearA11yCache()
        return device.findObjects(selector)
    }

    fun waitGoneFresh(
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            if (device.findObject(selector) == null) return true
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        clearA11yCache()
        return device.findObject(selector) == null
    }

    /**
     * Resets the learner row, skill progress, deadlines, and badge DataStore
     * so every test starts from a clean, deterministic state without killing
     * the instrumentation process.
     */
    fun resetAppState(context: Context = targetContext()) {
        runBlocking(Dispatchers.IO) {
            val repo = EducationRepository.get(context)
            repo.upsertLearner(Learner())
            repo.getAllSkillProgress().forEach { sp ->
                if (sp.stars != 0 || sp.attempts != 0 || sp.lastPracticedEpochDay != 0L) {
                    repo.upsertSkillProgress(SkillProgress(skillId = sp.skillId))
                }
            }
            repo.deadlinesFlow().first().forEach { deadline ->
                repo.deleteDeadline(deadline)
            }
            val achievements = EducationAchievements(context)
            try {
                achievements.forgetAll()
            } finally {
                achievements.close()
            }
        }
    }

    /** Resets persistent state, grants permissions, and launches the app onto the Learn catalog. */
    fun launchClean(): UiDevice {
        resetAppState()
        return launchAndWaitForHome(expectedTitle = LEARN_TITLE)
    }

    /** Relaunches the app without resetting persistent state, verifying persisted data survives restart. */
    fun relaunch(expectedHomeTitle: String = LEARN_TITLE): UiDevice =
        launchAndWaitForHome(expectedTitle = expectedHomeTitle)

    private fun launchAndWaitForHome(expectedTitle: String): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val context = instrumentation.targetContext
        val pkg = context.packageName

        grantAllRequestedPermissions(instrumentation.uiAutomation, context.packageManager, pkg)

        val intent = context.packageManager.getLaunchIntentForPackage(pkg)
        assertNotNull("no launcher intent for $pkg", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)

        assertNull(
            "permission gate is showing; grants did not clear it",
            findFresh(device, By.text(PERMISSION_GATE_TITLE), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "home catalog ($expectedTitle) never appeared; the app may have crashed on launch",
            findFresh(device, By.text(expectedTitle), CONTENT_TIMEOUT_MS),
        )
        return device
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
                // Shell pipe failed; downstream content assertions report missing access.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (_: SecurityException) {
                // Appop missing on this release.
            } catch (_: IOException) {
                // Shell pipe failed.
            }
        }
    }

    /** Dismisses any transient achievement toast banner so it never obscures top-bar controls. */
    fun dismissAchievementBannerIfPresent(device: UiDevice) {
        clearA11yCache()
        val banner = device.findObject(By.text(ACHIEVEMENT_BANNER_TITLE))
        if (banner != null) {
            banner.click()
            waitGoneFresh(device, By.text(ACHIEVEMENT_BANNER_TITLE), SHORT_TIMEOUT_MS)
            device.waitForIdle()
        }
    }

    fun openBadges(device: UiDevice) {
        dismissAchievementBannerIfPresent(device)
        clickDesc(device, BADGES_DESC)
    }

    fun openParentArea(device: UiDevice) {
        dismissAchievementBannerIfPresent(device)
        clickDesc(device, SETTINGS_DESC)
    }

    fun openParentSettings(
        device: UiDevice,
        pin: String? = null,
    ) {
        openParentArea(device)
        val gate = findFresh(device, By.text(GATE_TITLE), SHORT_TIMEOUT_MS)
        if (gate != null) {
            assertNotNull("parent gate opened unexpectedly without a test PIN", pin)
            enterSingleEditText(device, pin!!)
            clickText(device, ENTER_LABEL)
        }
        waitText(device, PARENT_TITLE)
    }

    fun navigateUp(device: UiDevice) {
        dismissAchievementBannerIfPresent(device)
        clickDesc(device, BACK_DESC)
    }

    fun waitText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = findFresh(device, By.text(text), timeoutMs)
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    fun waitTextContains(
        device: UiDevice,
        snippet: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = findFresh(device, By.textContains(snippet), timeoutMs)
        assertNotNull("never appeared (contains): $snippet", obj)
        return obj!!
    }

    fun waitDesc(
        device: UiDevice,
        desc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val selector = By.pkg(packageName()).desc(desc)
        val obj = findFresh(device, selector, timeoutMs)
        assertNotNull("never appeared (desc): $desc", obj)
        return obj!!
    }

    fun waitDescContains(
        device: UiDevice,
        snippet: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = findFresh(device, By.pkg(packageName()).descContains(snippet), timeoutMs)
        assertNotNull("never appeared (descContains): $snippet", obj)
        return obj!!
    }

    fun swipeDown(device: UiDevice) {
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * 3) / 4
        val endY = device.displayHeight / 4
        device.swipe(x, startY, x, endY, SCROLL_STEPS)
        device.waitForIdle()
    }

    fun swipeUp(device: UiDevice) {
        val x = device.displayWidth / 2
        val startY = device.displayHeight / 4
        val endY = (device.displayHeight * 3) / 4
        device.swipe(x, startY, x, endY, SCROLL_STEPS)
        device.waitForIdle()
    }

    fun scrollUntilVisible(
        device: UiDevice,
        text: String,
    ) {
        if (findFresh(device, By.text(text), SHORT_TIMEOUT_MS) != null) return
        repeat(MAX_SCROLLS) {
            swipeDown(device)
            clearA11yCache()
            if (device.findObject(By.text(text)) != null) return
        }
        repeat(MAX_SCROLLS) {
            swipeUp(device)
            clearA11yCache()
            if (device.findObject(By.text(text)) != null) return
        }
    }

    fun scrollUntilVisibleContains(
        device: UiDevice,
        snippet: String,
    ) {
        if (findFresh(device, By.textContains(snippet), SHORT_TIMEOUT_MS) != null) return
        repeat(MAX_SCROLLS) {
            swipeDown(device)
            clearA11yCache()
            if (device.findObject(By.textContains(snippet)) != null) return
        }
        repeat(MAX_SCROLLS) {
            swipeUp(device)
            clearA11yCache()
            if (device.findObject(By.textContains(snippet)) != null) return
        }
    }

    fun scrollUntilDescVisible(
        device: UiDevice,
        desc: String,
    ) {
        val sel = By.pkg(packageName()).desc(desc)
        if (findFresh(device, sel, SHORT_TIMEOUT_MS) != null) return
        repeat(MAX_SCROLLS) {
            swipeDown(device)
            clearA11yCache()
            if (device.findObject(sel) != null) return
        }
        repeat(MAX_SCROLLS) {
            swipeUp(device)
            clearA11yCache()
            if (device.findObject(sel) != null) return
        }
    }

    fun scrollUntilDescContainsVisible(
        device: UiDevice,
        snippet: String,
    ) {
        val sel = By.pkg(packageName()).descContains(snippet)
        if (findFresh(device, sel, SHORT_TIMEOUT_MS) != null) return
        repeat(MAX_SCROLLS) {
            swipeDown(device)
            clearA11yCache()
            if (device.findObject(sel) != null) return
        }
        repeat(MAX_SCROLLS) {
            swipeUp(device)
            clearA11yCache()
            if (device.findObject(sel) != null) return
        }
    }

    fun clickText(
        device: UiDevice,
        text: String,
    ) {
        scrollUntilVisible(device, text)
        SystemClock.sleep(200L)
        val obj = waitText(device, text)
        var target: UiObject2? = obj
        while (target != null && !target.isClickable) {
            target = target.parent
        }
        if (target != null && target.isClickable) {
            target.click()
        } else {
            val bounds = obj.visibleBounds
            device.click(bounds.centerX(), bounds.centerY())
        }
        device.waitForIdle()
        SystemClock.sleep(250L)
    }

    fun clickDesc(
        device: UiDevice,
        desc: String,
    ) {
        scrollUntilDescVisible(device, desc)
        SystemClock.sleep(150L)
        val obj = waitDesc(device, desc)
        var target: UiObject2? = obj
        while (target != null && !target.isClickable) {
            target = target.parent
        }
        if (target != null && target.isClickable) {
            target.click()
        } else {
            val bounds = obj.visibleBounds
            device.click(bounds.centerX(), bounds.centerY())
        }
        device.waitForIdle()
        SystemClock.sleep(250L)
    }

    fun clickDescContains(
        device: UiDevice,
        snippet: String,
    ) {
        scrollUntilDescContainsVisible(device, snippet)
        SystemClock.sleep(150L)
        val obj = waitDescContains(device, snippet)
        var target: UiObject2? = obj
        while (target != null && !target.isClickable) {
            target = target.parent
        }
        if (target != null && target.isClickable) {
            target.click()
        } else {
            val bounds = obj.visibleBounds
            device.click(bounds.centerX(), bounds.centerY())
        }
        device.waitForIdle()
        SystemClock.sleep(250L)
    }

    /** Enters [value] into the single visible EditText (ParentGate PIN or Quiz text/numeric input). */
    fun enterSingleEditText(
        device: UiDevice,
        value: String,
    ) {
        val fields = findObjectsFresh(device, By.clazz(EDIT_TEXT_CLASS), CONTENT_TIMEOUT_MS)
        assertTrue("EditText field missing", fields.isNotEmpty())
        fields[0].click()
        fields[0].setText(value)
        device.waitForIdle()
    }

    /**
     * Finds the EditText closest vertically to [anchorText] (for multi-field screens
     * like ParentPage where Name, Grade, Band override, and New PIN all expose EditText).
     */
    fun enterEditTextNear(
        device: UiDevice,
        anchorText: String,
        value: String,
    ) {
        scrollUntilVisible(device, anchorText)
        val anchorY = waitText(device, anchorText).visibleBounds.centerY()
        val fields = findObjectsFresh(device, By.clazz(EDIT_TEXT_CLASS), CONTENT_TIMEOUT_MS)
        val target = fields.minByOrNull { abs(it.visibleBounds.centerY() - anchorY) }
        assertNotNull("EditText near $anchorText not found", target)
        target!!.click()
        target.setText(value)
        device.waitForIdle()
    }

    /** Clicks the button with [buttonText] in the same row as [rowTitle] (e.g. a specific unit's Set date). */
    fun clickButtonInRow(
        device: UiDevice,
        rowTitle: String,
        buttonText: String,
    ) {
        scrollUntilVisible(device, rowTitle)
        val rowY = waitText(device, rowTitle).visibleBounds.centerY()
        clearA11yCache()
        val candidates = device.findObjects(By.text(buttonText))
        val target = candidates.minByOrNull { abs(it.visibleBounds.centerY() - rowY) }
        assertNotNull("button '$buttonText' not found in row '$rowTitle'", target)
        val bounds = target!!.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        device.waitForIdle()
    }

    /**
     * Selects the 15th of the next month inside Material3's DatePickerDialog so the
     * resulting deadline is deterministically in the future (> 14 days ahead) on any
     * calendar date without calling any runtime clock APIs.
     */
    fun selectNextMonthDay15(device: UiDevice) {
        val nextMonth = findFresh(device, By.desc(NEXT_MONTH_DESC), CONTENT_TIMEOUT_MS)
        if (nextMonth != null) {
            nextMonth.click()
            device.waitForIdle()
            val day15 =
                findFresh(
                    device,
                    By.clickable(true).textContains(" 15,"),
                    SHORT_TIMEOUT_MS,
                )
            if (day15 != null) {
                day15.click()
                device.waitForIdle()
                return
            }
        }
        // Fallback for non-en-US date formatting: switch to Material3 text input mode.
        val switchInput = findFresh(device, By.desc(SWITCH_TO_INPUT_MODE_DESC), CONTENT_TIMEOUT_MS)
        assertNotNull("DatePicker day 15 cell and text-input toggle both unavailable", switchInput)
        switchInput!!.click()
        device.waitForIdle()
        enterSingleEditText(device, FALLBACK_FUTURE_DATE_INPUT)
    }

    /** Traces across a TracingCanvas identified by its contentDescription until Check enables. */
    fun traceGlyph(
        device: UiDevice,
        traceDesc: String,
    ) {
        val canvas = waitDesc(device, traceDesc)
        val bounds = canvas.visibleBounds
        val padX = bounds.width() / 5
        val padY = bounds.height() / 5
        // Horizontal and vertical strokes well inside the canvas (away from system back-gesture edges).
        device.swipe(bounds.left + padX, bounds.centerY(), bounds.right - padX, bounds.centerY(), 25)
        device.waitForIdle()
        device.swipe(bounds.centerX(), bounds.top + padY, bounds.centerX(), bounds.bottom - padY, 25)
        device.waitForIdle()
    }
}
