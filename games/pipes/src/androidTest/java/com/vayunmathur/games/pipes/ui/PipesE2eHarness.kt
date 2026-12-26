package com.vayunmathur.games.pipes.ui

import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.games.pipes.data.PipesPrefs
import com.vayunmathur.games.pipes.data.ProgressRepository
import com.vayunmathur.games.pipes.platform.PipesViewModel
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.work.DailyPuzzleReminder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import java.io.IOException
import java.util.regex.Pattern
import kotlin.math.abs

/**
 * Shared deterministic harness for `:games:pipes` instrumentation E2E tests.
 *
 * Uses UiDevice + UiAutomation input injection rather than Compose's Espresso
 * rule (whose idle-sync reflects on hidden InputManager APIs removed in current
 * Android releases). All fixtures and solution paths are fixed constants matching
 * the bundled pack assets.
 */
internal object PipesE2eHarness {
    const val CONTENT_TIMEOUT_MS = 15_000L
    const val GATE_TIMEOUT_MS = 3_000L
    const val EFFECT_TIMEOUT_MS = 10_000L
    const val ABSENT_TIMEOUT_MS = 1_500L
    const val POLL_MS = 200L

    const val PACK_SELECT_TITLE = "Pack Select"
    const val LEVEL_SELECT_TITLE = "Level Select"
    const val DAILY_CHALLENGE_TITLE = "Daily Challenge"
    const val SETTINGS_TITLE = "Settings"
    const val GAME_CENTER_TITLE = "Game Center"

    const val PACK_5X5 = "5×5"
    const val PACK_6X6 = "6×6"
    const val PACK_BRIDGES = "Bridges"
    const val PACK_PORTALS = "Portals"

    const val BOARD_LEVEL = "Level"
    const val BOARD_MOVES = "Moves"
    const val BOARD_UNDO = "Undo"
    const val BOARD_RESTART = "Restart"
    const val BOARD_NEXT_LEVEL = "Next Level"
    const val BOARD_BACK_TO_PACKS = "Back to packs"
    const val BOARD_COMPLETED = "Completed"
    const val BOARD_FILL_HINT = "Fill every cell to finish."

    const val RESTART_DIALOG_TITLE = "Restart level?"
    const val RESTART_DIALOG_MESSAGE = "Clear your progress on this level."
    const val CANCEL_LABEL = "Cancel"
    const val SAVE_LABEL = "Save"

    const val SETTINGS_DESC = "Settings"
    const val BADGES_DESC = "Badges"
    const val BACK_DESC = "Back"
    const val FORWARD_DESC = "Forward"

    const val COLORBLIND_LABEL = "Colorblind mode"
    const val COLORBLIND_DESC = "Label each flow with a letter (A–Z)"
    const val REMINDERS_SECTION = "Reminders"
    const val DAILY_REMINDER_LABEL = "Daily puzzle reminder"
    const val REMINDER_TIME_LABEL = "Reminder time"
    const val DEFAULT_REMINDER_TIME = "20:00"

    const val CELL_DESC_PREFIX = "Row "
    const val BOARD_SUMMARY_PREFIX = "Board, "
    const val DOT_MARK = ", dot "
    const val PIPE_MARK = ", pipe "
    const val EMPTY_MARK = ", empty"
    const val BRIDGE_MARK = ", bridge"
    const val PORTAL_MARK = ", portal"

    const val KEY_REMINDER_ENABLED = "${PipesViewModel.DAILY_KEY_PREFIX}_reminder_enabled"
    const val KEY_REMINDER_MINUTES = "${PipesViewModel.DAILY_KEY_PREFIX}_reminder_minutes"

    /**
     * Unique optimal 3-move solution for bundled `5×5_001` (0-based row, col).
     * Endpoints: A=(0,1)-(4,4), B=(0,2)-(2,2), C=(0,4)-(1,2). Covers all 25 cells.
     */
    val PACK_5X5_L1_PATH_A: List<Pair<Int, Int>> =
        listOf(
            0 to 1,
            0 to 0,
            1 to 0,
            2 to 0,
            3 to 0,
            4 to 0,
            4 to 1,
            4 to 2,
            4 to 3,
            4 to 4,
        )

    val PACK_5X5_L1_PATH_B: List<Pair<Int, Int>> =
        listOf(
            0 to 2,
            0 to 3,
            1 to 3,
            2 to 3,
            2 to 2,
        )

    val PACK_5X5_L1_PATH_C: List<Pair<Int, Int>> =
        listOf(
            0 to 4,
            1 to 4,
            2 to 4,
            3 to 4,
            3 to 3,
            3 to 2,
            3 to 1,
            2 to 1,
            1 to 1,
            1 to 2,
        )

    /**
     * Six straight-line paths for bundled `Bridges_001` (bridge at (2, 2)):
     * connects all 6 colour pairs across the bridge while leaving 8 cells empty
     * (17/25 filled), deterministically triggering `fill_every_cell_hint`.
     */
    val BRIDGES_L1_CONNECT_ALL_PATHS: List<List<Pair<Int, Int>>> =
        listOf(
            listOf(0 to 2, 1 to 2, 2 to 2, 3 to 2, 4 to 2),
            listOf(2 to 0, 2 to 1, 2 to 2, 2 to 3, 2 to 4),
            listOf(0 to 0, 0 to 1),
            listOf(0 to 4, 0 to 3),
            listOf(4 to 0, 4 to 1),
            listOf(4 to 4, 4 to 3),
        )

    /**
     * Portal-crossing stroke for bundled `Portals_001` (gap at col 2, portal
     * `(0,1) <-> (0,3)`): connects color 0 across the gap while leaving cells empty.
     */
    val PORTALS_L1_JUMP_PATH: List<Pair<Int, Int>> =
        listOf(
            0 to 0,
            0 to 1,
            0 to 3,
            0 to 4,
            1 to 4,
            2 to 4,
            3 to 4,
            4 to 4,
        )

    private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
    private const val STEPS_PER_SEGMENT = 4
    private const val STEP_DELAY_MS = 16L
    private const val SWIPE_SCROLL_STEPS = 20
    private const val REMINDER_NOTIFICATION_ID = 5102
    private const val DEFAULT_REMINDER_HOUR = 20
    private const val DEFAULT_REMINDER_MINUTE = 0

    private val CELL_PATTERN: Pattern = Pattern.compile("Row (\\d+), column (\\d+)")
    private val NUMBER_PATTERN: Pattern = Pattern.compile("^\\d+$")
    private val NEIGHBOUR_OFFSETS = listOf(0 to 1, 1 to 0, 0 to -1, -1 to 0)

    private val SHARED_PREF_NAMES =
        listOf(
            "level_stats",
            "daily_stats",
            ProgressRepository.PREFS_NAME,
        )

    private val ALL_DATASTORE_KEYS =
        listOf(
            PipesPrefs.KEY_COLORBLIND,
            KEY_REMINDER_ENABLED,
            KEY_REMINDER_MINUTES,
            "${PipesViewModel.DAILY_KEY_PREFIX}_last_completed_day",
            "${PipesViewModel.DAILY_KEY_PREFIX}_current_streak",
            "${PipesViewModel.DAILY_KEY_PREFIX}_best_streak",
            "achievements_unlocked",
            "achievement_progress_first_flow",
            "achievement_progress_first_level",
            "achievement_progress_optimal_win",
            "achievement_progress_level_50",
            "achievement_progress_pipes_1000",
            "achievement_progress_all_5x5",
            "achievement_progress_first_daily",
            "achievement_progress_daily_streak_7",
            "achievement_progress_daily_streak_30",
        )

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    /** Clears all persisted stats, progress, settings, reminders, and achievements. */
    fun resetAppState(context: Context) {
        for (name in SHARED_PREF_NAMES) {
            context
                .getSharedPreferences(name, Context.MODE_PRIVATE)
                .edit()
                .clear()
                .commit()
        }
        runCatching {
            DailyPuzzleReminder.update(
                context = context,
                keyPrefix = PipesViewModel.DAILY_KEY_PREFIX,
                notificationId = REMINDER_NOTIFICATION_ID,
                enabled = false,
                hour = DEFAULT_REMINDER_HOUR,
                minute = DEFAULT_REMINDER_MINUTE,
            )
        }
        runBlocking {
            DataStoreUtils.getInstance(context).removeKeys(ALL_DATASTORE_KEYS)
        }
    }

    /** Resets persisted state, grants requested permissions, and cold-launches Pipes. */
    fun launchFreshApp(
        device: UiDevice,
        instrumentation: Instrumentation,
    ): String {
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        resetAppState(targetContext)
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)

        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)

        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "pipes pack list never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(PACK_SELECT_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "first pack 5x5 never loaded",
            device.wait(Until.findObject(By.text(PACK_5X5)), CONTENT_TIMEOUT_MS),
        )
        return packageName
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
            } catch (ignored: SecurityException) {
                // Not a headlessly grantable permission.
            } catch (ignored: IOException) {
                // Shell pipe failed; subsequent assertions report any ungranted gate.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
                // Appop missing on this release.
            } catch (ignored: IOException) {
                // Shell pipe failed.
            }
        }
    }

    /** Scrolls down the current vertical list until a node with exact [text] is safely clickable. */
    fun scrollToText(
        device: UiDevice,
        text: String,
        maxSwipes: Int = 12,
    ): UiObject2? {
        val height = device.displayHeight
        val width = device.displayWidth
        val minY = (height * 0.10f).toInt()
        val maxY = (height * 0.88f).toInt()
        for (attempt in 0..maxSwipes) {
            val found = device.findObject(By.text(text))
            if (found != null) {
                val cy = found.visibleBounds.centerY()
                if (cy in minY..maxY) return found
            }
            if (attempt == maxSwipes) break
            device.swipe(
                width / 2,
                (height * 0.78f).toInt(),
                width / 2,
                (height * 0.28f).toInt(),
                SWIPE_SCROLL_STEPS,
            )
            Thread.sleep(POLL_MS)
        }
        return device.findObject(By.text(text))
    }

    /** Opens a pack by exact title from `Pack Select` and waits for `Level Select`. */
    fun openPack(
        device: UiDevice,
        packName: String,
    ) {
        val pack = scrollToText(device, packName)
        assertNotNull("pack '$packName' never appeared in Pack Select", pack)
        pack!!.click()
        assertNotNull(
            "Level Select never appeared after tapping '$packName'",
            waitObject(device, By.text(LEVEL_SELECT_TITLE), CONTENT_TIMEOUT_MS),
        )
        device.waitForIdle(500L)
    }

    /** Opens 1-based [levelNumber] from `Level Select` and waits for the board cells. */
    fun openLevel(
        device: UiDevice,
        levelNumber: Int,
    ) {
        val pattern = Pattern.compile("^Level $levelNumber(, .*)?$")
        val tile = waitObject(device, By.desc(pattern), CONTENT_TIMEOUT_MS)
        assertNotNull("level $levelNumber tile never appeared in Level Select", tile)
        // Re-fetch after transition settles so the click hits the final laid-out tile bounds.
        Thread.sleep(300L)
        InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
        (device.findObject(By.desc(pattern)) ?: tile)!!.click()
        assertNotNull(
            "pipes board cells never appeared after opening level $levelNumber",
            waitObject(device, By.descStartsWith(CELL_DESC_PREFIX), CONTENT_TIMEOUT_MS),
        )
    }

    /** Polls for [selector] while clearing Android 16's UiAutomation node cache on each tick. */
    fun waitObject(
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val uiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            uiAutomation.clearCache()
            val found =
                try {
                    device.findObject(selector)
                } catch (_: StaleObjectException) {
                    null
                }
            if (found != null) return found
            Thread.sleep(POLL_MS)
        }
        uiAutomation.clearCache()
        return try {
            device.findObject(selector)
        } catch (_: StaleObjectException) {
            null
        }
    }

    /** Dismisses any top-of-screen AchievementNotification toast overlapping the TopAppBar. */
    fun dismissAchievementToasts(device: UiDevice) {
        val uiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation
        repeat(8) {
            uiAutomation.clearCache()
            val toast = device.findObject(By.text("Achievement Unlocked!")) ?: return
            try {
                toast.click()
            } catch (_: StaleObjectException) {
                // Toast already exited.
            }
            Thread.sleep(450L)
        }
    }

    /** Dismisses any overlapping achievement toast and clicks the TopAppBar Back button. */
    fun clickTopBarBack(device: UiDevice) {
        dismissAchievementToasts(device)
        val back =
            waitUntil(CONTENT_TIMEOUT_MS) {
                findTopBarBackButton(device) != null
            }
        assertNotNull("TopAppBar Back button missing", if (back) findTopBarBackButton(device) else null)
        findTopBarBackButton(device)!!.click()
    }

    /** Reads the board-level TalkBack summary ("Board, R by C. Pairs connected: ..."). */
    fun boardSummary(device: UiDevice): String? =
        device.findObject(By.descStartsWith(BOARD_SUMMARY_PREFIX))?.contentDescription

    /** Returns every TalkBack board-cell node currently on screen. */
    fun cells(device: UiDevice): List<UiObject2> = device.findObjects(By.descStartsWith(CELL_DESC_PREFIX))

    /** Finds the TalkBack board-cell node at 0-based ([row], [col]). */
    fun cellAt(
        device: UiDevice,
        row: Int,
        col: Int,
    ): UiObject2? {
        val prefix = "Row ${row + 1}, column ${col + 1},"
        return device.findObject(By.descStartsWith(prefix))
    }

    /** Parses 0-based (row, col) from a board cell's contentDescription. */
    fun rowCol0Based(desc: String): Pair<Int, Int> {
        val match = CELL_PATTERN.matcher(desc)
        check(match.find()) { "unreadable cell description: $desc" }
        return (match.group(1)!!.toInt() - 1) to (match.group(2)!!.toInt() - 1)
    }

    /** Finds any dot cell on the current board paired with an orthogonally adjacent empty cell. */
    fun findDotWithEmptyNeighbour(device: UiDevice): Pair<UiObject2, UiObject2>? {
        val all = cells(device)
        val byPos = all.associateBy { rowCol0Based(it.contentDescription!!) }
        for (node in all) {
            val desc = node.contentDescription ?: continue
            if (!desc.contains(DOT_MARK)) continue
            val (r, c) = rowCol0Based(desc)
            for ((dr, dc) in NEIGHBOUR_OFFSETS) {
                val neighbour = byPos[(r + dr) to (c + dc)] ?: continue
                if (neighbour.contentDescription?.contains(EMPTY_MARK) == true) {
                    return node to neighbour
                }
            }
        }
        return null
    }

    /** Performs a single tap on the center of 0-based cell ([row], [col]). */
    fun tapCell(
        device: UiDevice,
        row: Int,
        col: Int,
    ) {
        val cell = cellAt(device, row, col)
        assertNotNull("cell ($row, $col) not found on board", cell)
        val bounds = cell!!.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
    }

    /**
     * Injects one continuous touchscreen drag passing through the exact centers of
     * every 0-based cell in [path]. Handles arbitrary multi-turn paths in one move.
     */
    fun drawStroke(
        device: UiDevice,
        uiAutomation: UiAutomation,
        path: List<Pair<Int, Int>>,
    ) {
        check(path.size >= 2) { "stroke needs at least 2 cells, got $path" }
        val points =
            path.map { (r, c) ->
                val node = cellAt(device, r, c)
                assertNotNull("cell ($r, $c) not found while building stroke", node)
                val b = node!!.visibleBounds
                b.centerX().toFloat() to b.centerY().toFloat()
            }
        val downTime = SystemClock.uptimeMillis()
        val first = points.first()
        injectTouch(uiAutomation, downTime, downTime, MotionEvent.ACTION_DOWN, first.first, first.second)
        for (i in 0 until points.lastIndex) {
            val (x0, y0) = points[i]
            val (x1, y1) = points[i + 1]
            for (step in 1..STEPS_PER_SEGMENT) {
                Thread.sleep(STEP_DELAY_MS)
                val t = step.toFloat() / STEPS_PER_SEGMENT
                val x = x0 + (x1 - x0) * t
                val y = y0 + (y1 - y0) * t
                injectTouch(uiAutomation, downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, x, y)
            }
        }
        Thread.sleep(STEP_DELAY_MS)
        injectTouch(
            uiAutomation,
            downTime,
            SystemClock.uptimeMillis(),
            MotionEvent.ACTION_UP,
            points.last().first,
            points.last().second,
        )
    }

    private fun injectTouch(
        uiAutomation: UiAutomation,
        downTime: Long,
        eventTime: Long,
        action: Int,
        x: Float,
        y: Float,
    ) {
        val event = MotionEvent.obtain(downTime, eventTime, action, x, y, 0)
        try {
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            uiAutomation.injectInputEvent(event, true)
        } finally {
            event.recycle()
        }
    }

    /**
     * Checks enabled state on the control's clickable ancestor container (or [node] itself),
     * because Material3 Button/IconButton exposes `enabled=false` on the clickable wrapper
     * rather than the inner TextView or contentDescription child.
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

    /**
     * Reads the numeric value directly underneath a `GameInfoBox` title ("Level" or "Moves"),
     * keeping the two side-by-side boxes strictly separated by horizontal geometry.
     */
    fun readInfoBoxNumber(
        device: UiDevice,
        title: String,
    ): String? {
        repeat(3) {
            try {
                val titleNode = device.findObject(By.text(title)) ?: return null
                val tb = titleNode.visibleBounds
                val maxDx = device.displayWidth / 4
                val maxDy = device.displayHeight / 6
                return device
                    .findObjects(By.text(NUMBER_PATTERN))
                    .mapNotNull { node ->
                        try {
                            val nb = node.visibleBounds
                            val text = node.text ?: return@mapNotNull null
                            val dy = nb.top - tb.bottom
                            if (abs(nb.centerX() - tb.centerX()) <= maxDx && dy in -12..maxDy) {
                                (abs(nb.centerX() - tb.centerX()) + abs(nb.top - tb.bottom)) to text
                            } else {
                                null
                            }
                        } catch (_: StaleObjectException) {
                            null
                        }
                    }.minByOrNull { it.first }
                    ?.second
            } catch (_: StaleObjectException) {
                InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
                Thread.sleep(50L)
            }
        }
        return null
    }

    /** Topmost `Back` icon button on screen (the TopAppBar navigation icon). */
    fun findTopBarBackButton(device: UiDevice): UiObject2? {
        val pkg = InstrumentationRegistry.getInstrumentation().targetContext.packageName
        return device.findObjects(By.pkg(pkg).desc(BACK_DESC)).minByOrNull { it.visibleBounds.top }
    }

    /** `LevelPickerBox`'s previous-level arrow, aligned horizontally with `Forward`. */
    fun findPrevLevelButton(device: UiDevice): UiObject2? {
        val pkg = InstrumentationRegistry.getInstrumentation().targetContext.packageName
        val forward = device.findObject(By.pkg(pkg).desc(FORWARD_DESC)) ?: return null
        val fb = forward.visibleBounds
        return device
            .findObjects(By.pkg(pkg).desc(BACK_DESC))
            .filter { it.visibleBounds.left < fb.left }
            .minByOrNull { abs(it.visibleBounds.centerY() - fb.centerY()) }
    }

    /** `LevelPickerBox`'s next-level arrow (`Forward`). */
    fun findNextLevelButton(device: UiDevice): UiObject2? {
        val pkg = InstrumentationRegistry.getInstrumentation().targetContext.packageName
        return device.findObject(By.pkg(pkg).desc(FORWARD_DESC))
    }

    /** Finds the confirm `Restart` button inside `RestartConfirmDialog` (same row as `Cancel`). */
    fun findDialogConfirmRestart(device: UiDevice): UiObject2? {
        val cancel = device.findObject(By.text(CANCEL_LABEL)) ?: return null
        val cancelCy = cancel.visibleBounds.centerY()
        return device
            .findObjects(By.text(BOARD_RESTART))
            .minByOrNull { abs(it.visibleBounds.centerY() - cancelCy) }
    }

    /** Reads a boolean key synchronously from the app's DataStore. */
    fun readDataStoreBoolean(
        context: Context,
        key: String,
        default: Boolean = false,
    ): Boolean = runBlocking { DataStoreUtils.getInstance(context).snapshot().getBoolean(key, default) }

    fun waitUntil(
        timeoutMs: Long,
        condition: () -> Boolean,
    ): Boolean {
        val uiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            uiAutomation.clearCache()
            val met =
                try {
                    condition()
                } catch (_: StaleObjectException) {
                    false
                }
            if (met) return true
            Thread.sleep(POLL_MS)
        }
        uiAutomation.clearCache()
        return try {
            condition()
        } catch (_: StaleObjectException) {
            false
        }
    }
}
