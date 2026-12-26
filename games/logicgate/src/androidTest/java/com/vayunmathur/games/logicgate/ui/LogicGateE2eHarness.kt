package com.vayunmathur.games.logicgate.ui

import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Point
import android.graphics.Rect
import android.os.Build
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import com.vayunmathur.games.logicgate.data.ProgressStore
import com.vayunmathur.games.logicgate.ui.canvas.Camera
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException
import java.util.regex.Pattern
import kotlin.math.roundToInt
import androidx.compose.ui.geometry.Rect as ComposeRect

/**
 * Shared deterministic UiAutomator harness for `:games:logicgate` on-device E2E tests.
 *
 * Uses UiDevice polling rather than Espresso/compose-test rules because Espresso idle-sync
 * reflects on hidden InputManager APIs removed on current Android releases.
 */
internal object LogicGateE2eHarness {
    const val TIMEOUT_MS = 15_000L
    const val SHORT_TIMEOUT_MS = 3_000L
    const val GATE_TIMEOUT_MS = 5_000L
    const val EFFECT_TIMEOUT_MS = 10_000L
    const val POLL_MS = 200L
    const val DRAG_STEPS = 20

    const val TAGLINE = "Start with NAND. End with a computer."
    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
    const val COMPUTER_TAB = "Computer"
    const val SANDBOX_TAB = "Sandbox"
    const val SANDBOX_TAGLINE = "Build custom chips and reuse them anywhere."
    const val SANDBOX_EMPTY = "No components yet."
    const val SANDBOX_STATUS = "Sandbox · tap inputs to flip"
    const val NEW_COMPONENT = "New component"
    const val FIRST_LEVEL = "NOT"
    const val SECOND_LEVEL = "AND"
    const val START_BUILDING = "Start building"
    const val SHOW_HINT = "Show hint"
    const val ADD_TO_BOARD = "Add to board"
    const val DONE = "Done"
    const val DELETE = "Delete"
    const val DELETE_COMPONENT = "Delete component"
    const val UNDO_DESC = "Undo"
    const val REDO_DESC = "Redo"
    const val BACK_DESC = "Back"
    const val BADGES_DESC = "Badges"
    const val FIT_BOARD_DESC = "Fit circuit to view"
    const val LEVEL_BRIEF_DESC = "Level brief"
    const val COMPONENT_SETTINGS_DESC = "Component settings"
    const val CLEAR_SELECTION_DESC = "Clear selection"
    const val BOARD_DESC_PREFIX = "Circuit board"
    const val PREV_TEST_DESC = "Previous test case"
    const val NEXT_TEST_DESC = "Next test case"
    const val BACK_TO_LIVE = "Back to live"
    const val PROBE_HINT = "Tap a row to probe wires."
    const val LIVE_HINT = "Tap board inputs to flip."
    const val EDIT_TEXT_CLASS = "android.widget.EditText"

    private val COST_PATTERN: Pattern =
        Pattern.compile("(?:.*\\D)?(\\d+) NAND(?:\\D.*)?", Pattern.DOTALL)

    private val PERSISTED_DATASTORE_KEYS =
        listOf(
            "logicgate2_circuits",
            "logicgate2_components",
            "logicgate2_briefs_seen",
            "achievements_unlocked",
            "achievement_progress_lg2_first_circuit",
            "achievement_progress_lg2_basics",
            "achievement_progress_lg2_routing",
            "achievement_progress_lg2_arith",
            "achievement_progress_lg2_memory",
            "achievement_progress_lg2_computer",
            "achievement_progress_lg2_three_stars_10",
        )

    fun packageName(): String = InstrumentationRegistry.getInstrumentation().targetContext.packageName

    fun clearA11yCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
        }
    }

    /**
     * Material3 `Button`/`IconButton` puts `enabled=false` on the clickable/Button container,
     * not necessarily on an inner `TextView` or outer semantics wrapper.
     */
    fun isControlEnabled(node: UiObject2): Boolean {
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

    fun findObjectFresh(
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            clearA11yCache()
            device.findObject(selector)?.let { return it }
            Thread.sleep(POLL_MS)
        }
        clearA11yCache()
        return device.findObject(selector)
    }

    fun waitGoneFresh(
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ): Boolean = waitUntil(timeoutMs) { device.findObject(selector) == null }

    fun density(): Float {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        return ctx.resources.displayMetrics.density
    }

    /**
     * Grants requested permissions, finishes any active activity, wipes all persisted Logic Gate
     * state, and launches `MainActivity` fresh onto the level map.
     */
    fun launchClean(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val pkg = targetContext.packageName

        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, pkg)
        finishRunningActivitiesAndReset(targetContext)

        val intent = targetContext.packageManager.getLaunchIntentForPackage(pkg)
        assertNotNull("no launcher intent for $pkg", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)

        assertNull(
            "permission gate is showing; grants did not clear it",
            findObjectFresh(device, By.text(PERMISSION_GATE_TITLE), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "level map never appeared; the app may have crashed on launch",
            findObjectFresh(device, By.text(TAGLINE), TIMEOUT_MS),
        )
        return device
    }

    /** Opens level 1 ("NOT") from the Progression screen and optionally dismisses the first-visit brief. */
    fun openNotLevel(
        device: UiDevice,
        dismissBrief: Boolean = true,
    ) {
        clickText(device, FIRST_LEVEL)
        if (dismissBrief) {
            findObjectFresh(device, By.text(START_BUILDING), SHORT_TIMEOUT_MS)?.click()
            waitGoneFresh(device, By.text(START_BUILDING), SHORT_TIMEOUT_MS)
        }
        waitDesc(device, UNDO_DESC)
        waitDescContains(device, BOARD_DESC_PREFIX)
    }

    /** Switches bottom navigation to [tabLabel] ("Computer" or "Sandbox"). */
    fun switchToTab(
        device: UiDevice,
        tabLabel: String,
    ) {
        val found = waitUntil(TIMEOUT_MS) { device.findObjects(By.text(tabLabel)).isNotEmpty() }
        assertTrue("bottom tab \"$tabLabel\" never appeared", found)
        val target = device.findObjects(By.text(tabLabel)).maxByOrNull { it.visibleBounds.centerY() }
        assertNotNull("no visible bottom tab \"$tabLabel\"", target)
        target!!.click()
        device.waitForIdle()
    }

    /** Creates a new Sandbox component and optionally dismisses the auto-opened ComponentSheet. */
    fun createSandboxComponent(
        device: UiDevice,
        dismissSettingsSheet: Boolean = true,
    ) {
        clickText(device, NEW_COMPONENT)
        scrollSheetToText(device, DONE)
        if (dismissSettingsSheet) {
            clickText(device, DONE)
            waitGoneFresh(device, By.text(DONE), SHORT_TIMEOUT_MS)
            waitDesc(device, UNDO_DESC)
            waitTextContains(device, SANDBOX_STATUS)
        }
    }

    /** Selects a tray group tab (e.g. "Pins", "Basics", or a custom group name). */
    fun selectTrayTab(
        device: UiDevice,
        tabName: String,
    ) {
        clickText(device, tabName)
    }

    /** Opens a chip card's `ChipInfoSheet` from the tray, optionally filtering by bus badge ("4-bit"/"8-bit"). */
    fun openChipInfoSheet(
        device: UiDevice,
        chipName: String,
        busBadge: String? = null,
    ) {
        val card = findTrayCard(device, chipName, busBadge)
        card.click()
        waitText(device, ADD_TO_BOARD)
    }

    /** Places a chip onto the board via `ChipInfoSheet` -> "Add to board". */
    fun placeChipViaSheet(
        device: UiDevice,
        chipName: String,
        busBadge: String? = null,
    ) {
        openChipInfoSheet(device, chipName, busBadge)
        clickText(device, ADD_TO_BOARD)
        waitGoneFresh(device, By.text(ADD_TO_BOARD), SHORT_TIMEOUT_MS)
        device.waitForIdle()
    }

    /** Finds a tray chip card matching [chipName] and optional [busBadge] ("4-bit", "8-bit", or null for 1-bit). */
    fun findTrayCard(
        device: UiDevice,
        chipName: String,
        busBadge: String? = null,
    ): UiObject2 {
        val prefix = "$chipName, costs"
        var matched: UiObject2? = null
        val ok =
            waitUntil(TIMEOUT_MS) {
                val cards = device.findObjects(By.descStartsWith(prefix)).map { it.parent ?: it }
                matched =
                    if (busBadge != null) {
                        cards.firstOrNull { it.hasObject(By.text(busBadge)) }
                    } else {
                        cards.firstOrNull { !it.hasObject(By.text("4-bit")) && !it.hasObject(By.text("8-bit")) }
                            ?: cards.firstOrNull()
                    }
                matched != null
            }
        assertTrue("chip tray card \"$chipName\" (badge=$busBadge) never appeared", ok)
        return matched!!
    }

    fun cost(n: Int): BySelector = By.text(Pattern.compile("(.*\\D)?$n NAND(\\D.*)?", Pattern.DOTALL))

    fun costShown(device: UiDevice): Int {
        val label = findObjectFresh(device, By.text(COST_PATTERN), TIMEOUT_MS)
        assertNotNull("no cost readout in the editor panel", label)
        val match = COST_PATTERN.matcher(label!!.text)
        return if (match.matches()) match.group(1)!!.toInt() else error("unreadable cost: ${label.text}")
    }

    fun waitCost(
        device: UiDevice,
        expected: Int,
        message: String = "cost never reached $expected NAND",
    ) {
        assertNotNull(message, findObjectFresh(device, cost(expected), EFFECT_TIMEOUT_MS))
    }

    fun boardNode(device: UiDevice): UiObject2 = waitDescContains(device, BOARD_DESC_PREFIX)

    fun boardDescription(device: UiDevice): String? {
        clearA11yCache()
        return device.findObject(By.descContains(BOARD_DESC_PREFIX))?.contentDescription
    }

    fun waitBoardDescContains(
        device: UiDevice,
        snippet: String,
        message: String = "board description never contained \"$snippet\"",
    ) {
        val ok = waitUntil(EFFECT_TIMEOUT_MS) { boardDescription(device)?.contains(snippet) == true }
        assertTrue("$message (actual=${boardDescription(device)})", ok)
    }

    fun waitText(
        device: UiDevice,
        text: String,
    ): UiObject2 {
        val obj = findObjectFresh(device, By.text(text), TIMEOUT_MS)
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    fun waitTextContains(
        device: UiDevice,
        snippet: String,
    ): UiObject2 {
        val obj = findObjectFresh(device, By.textContains(snippet), TIMEOUT_MS)
        assertNotNull("never appeared (contains): $snippet", obj)
        return obj!!
    }

    fun waitDesc(
        device: UiDevice,
        desc: String,
    ): UiObject2 {
        val selector = if (desc == BACK_DESC) By.pkg(packageName()).desc(desc) else By.desc(desc)
        val obj = findObjectFresh(device, selector, TIMEOUT_MS)
        assertNotNull("never appeared (desc): $desc", obj)
        return obj!!
    }

    fun waitDescStartsWith(
        device: UiDevice,
        prefix: String,
    ): UiObject2 {
        val obj = findObjectFresh(device, By.descStartsWith(prefix), TIMEOUT_MS)
        assertNotNull("never appeared (descStartsWith): $prefix", obj)
        return obj!!
    }

    fun waitDescContains(
        device: UiDevice,
        snippet: String,
    ): UiObject2 {
        val obj = findObjectFresh(device, By.descContains(snippet), TIMEOUT_MS)
        assertNotNull("never appeared (descContains): $snippet", obj)
        return obj!!
    }

    fun clickText(
        device: UiDevice,
        text: String,
    ) {
        waitText(device, text).click()
        device.waitForIdle()
    }

    fun clickDesc(
        device: UiDevice,
        desc: String,
    ) {
        waitDesc(device, desc).click()
        device.waitForIdle()
    }

    private val IME_PKG_PATTERN: Pattern = Pattern.compile(".*(inputmethod|keyboard|ime).*", Pattern.CASE_INSENSITIVE)

    fun hideKeyboard(device: UiDevice) {
        clearA11yCache()
        if (device.findObject(By.pkg(IME_PKG_PATTERN)) != null) {
            device.pressBack()
            waitUntil(SHORT_TIMEOUT_MS) { device.findObject(By.pkg(IME_PKG_PATTERN)) == null }
        }
    }

    /** Ensures [text] inside a bottom sheet is visible by scrolling the sheet upward if needed. */
    fun scrollSheetToText(
        device: UiDevice,
        text: String,
        maxSwipes: Int = 5,
    ): UiObject2 {
        hideKeyboard(device)
        findObjectFresh(device, By.text(text), SHORT_TIMEOUT_MS)?.let { return it }
        val w = device.displayWidth
        val h = device.displayHeight
        repeat(maxSwipes) {
            device.swipe(w / 2, (h * 0.82f).roundToInt(), w / 2, (h * 0.35f).roundToInt(), 15)
            findObjectFresh(device, By.text(text), 1_500L)?.let { return it }
        }
        return waitText(device, text)
    }

    /** Scrolls a vertical list downward until [text] is visible. */
    fun scrollListToText(
        device: UiDevice,
        text: String,
        maxSwipes: Int = 10,
    ): UiObject2 {
        clearA11yCache()
        device.findObject(By.text(text))?.let { return it }
        val w = device.displayWidth
        val h = device.displayHeight
        repeat(maxSwipes) {
            device.swipe(w / 2, (h * 0.78f).roundToInt(), w / 2, (h * 0.25f).roundToInt(), 18)
            findObjectFresh(device, By.text(text), 1_000L)?.let { return it }
        }
        return waitText(device, text)
    }

    /** Returns visible `EditText` nodes sorted top-to-bottom. */
    fun sortedEditTexts(device: UiDevice): List<UiObject2> {
        val ok = waitUntil(TIMEOUT_MS) { device.findObjects(By.clazz(EDIT_TEXT_CLASS)).isNotEmpty() }
        assertTrue("no EditText field appeared", ok)
        clearA11yCache()
        return device.findObjects(By.clazz(EDIT_TEXT_CLASS)).sortedBy { it.visibleBounds.top }
    }

    fun visibleTexts(device: UiDevice): List<String> {
        clearA11yCache()
        return device.findObjects(By.pkg(packageName())).mapNotNull { it.text }.filter { it.isNotBlank() }
    }

    fun waitUntil(
        timeoutMs: Long,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            clearA11yCache()
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        clearA11yCache()
        return condition()
    }

    /**
     * Exact screen-pixel geometry for Level 1 (`NOT`) fitted on an empty board, derived from the
     * same `Camera.fit` + `GateGeometry` constants used by `CircuitCanvas`.
     */
    class NotBoardGeometry(
        boardBounds: Rect,
        density: Float,
    ) {
        private val originX = boardBounds.left.toFloat()
        private val originY = boardBounds.top.toFloat()
        private val camera =
            Camera.fit(
                bounds = ComposeRect(0f, 0f, 464f, 48f),
                viewport = Size(boardBounds.width().toFloat(), boardBounds.height().toFloat()),
                padding = 40f * density,
                minScale = 0.3f * density,
                maxScale = 1.4f * density,
            )

        private fun screen(
            worldX: Float,
            worldY: Float,
        ): Point {
            val s = camera.toScreen(Offset(worldX, worldY))
            return Point((originX + s.x).roundToInt(), (originY + s.y).roundToInt())
        }

        val inputBody: Point get() = screen(32f, 24f)
        val inputOutPin: Point get() = screen(64f, 24f)
        val nandBody: Point get() = screen(236f, 21f)
        val nandIn0Pin: Point get() = screen(196f, 7f)
        val nandIn1Pin: Point get() = screen(196f, 35f)
        val nandOutPin: Point get() = screen(276f, 21f)
        val outputInPin: Point get() = screen(400f, 24f)
        val inputToNandIn0Mid: Point get() = screen(130f, 15.5f)
        val nandOutToOutputMid: Point get() = screen(338f, 22.5f)

        fun drag(
            device: UiDevice,
            from: Point,
            to: Point,
        ) {
            device.drag(from.x, from.y, to.x, to.y, DRAG_STEPS)
            device.waitForIdle()
        }
    }

    private fun finishRunningActivitiesAndReset(context: Context) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val monitor = ActivityLifecycleMonitorRegistry.getInstance()
            val stages = listOf(Stage.RESUMED, Stage.PAUSED, Stage.STOPPED, Stage.STARTED, Stage.CREATED)
            for (stage in stages) {
                for (activity in monitor.getActivitiesInStage(stage).toList()) {
                    if (!activity.isFinishing) activity.finish()
                }
            }
        }
        waitUntil(SHORT_TIMEOUT_MS) {
            var anyActive = false
            instrumentation.runOnMainSync {
                val monitor = ActivityLifecycleMonitorRegistry.getInstance()
                anyActive =
                    monitor.getActivitiesInStage(Stage.RESUMED).isNotEmpty() ||
                    monitor.getActivitiesInStage(Stage.STARTED).isNotEmpty()
            }
            !anyActive
        }
        Thread.sleep(250L)
        context
            .getSharedPreferences(ProgressStore.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        runBlocking {
            DataStoreUtils.getInstance(context).removeKeys(PERSISTED_DATASTORE_KEYS)
        }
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
                // Not a headlessly grantable permission: nothing to do.
            } catch (_: IOException) {
                // Shell pipe failed: content assertions report any blocking gate.
            }
        }
    }
}
