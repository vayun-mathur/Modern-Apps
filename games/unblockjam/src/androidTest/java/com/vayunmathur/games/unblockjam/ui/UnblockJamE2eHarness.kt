package com.vayunmathur.games.unblockjam.ui

import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.view.ViewConfiguration
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.games.unblockjam.platform.UnblockJamViewModel
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.work.DailyPuzzleReminder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException
import java.util.regex.Pattern
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sign

/**
 * Shared UiDevice harness for Unblock Jam instrumentation E2E tests.
 *
 * Uses UiDevice polling rather than compose-test rules because Compose's
 * Espresso idle-sync reflects on hidden InputManager APIs absent on current
 * Android releases.
 */
internal object UnblockJamE2eHarness {
    const val CONTENT_TIMEOUT_MS = 15_000L
    const val DAILY_GENERATION_TIMEOUT_MS = 30_000L
    const val GATE_TIMEOUT_MS = 3_000L
    const val EFFECT_TIMEOUT_MS = 5_000L
    const val SHORT_ABSENCE_MS = 1_500L
    private const val POLL_MS = 200L
    private const val SWIPE_STEPS = 20
    private const val SCROLL_STEPS = 16
    private const val MAX_SCROLL_ATTEMPTS = 8
    private const val SCREEN_EDGE_MARGIN_PX = 4
    private const val DEFAULT_REMINDER_HOUR = 20
    private const val DEFAULT_REMINDER_MINUTE = 0
    private const val REMINDER_NOTIFICATION_ID = 5103

    const val PACK_SELECT_TITLE = "Pack Select"
    const val LEVEL_SELECT_TITLE = "Puzzle Select"
    const val DAILY_CHALLENGE_TITLE = "Daily Challenge"
    const val GAME_CENTER_TITLE = "Game Center"
    const val DAILY_REMINDER_TITLE = "Daily reminder"
    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

    const val ORIGINAL_PACK_NAME = "Original Pack"
    const val WALLS_I_PACK_NAME = "Walls I"
    const val WALLS_II_PACK_NAME = "Walls II"
    const val WALLS_III_PACK_NAME = "Walls III"
    const val LARGE_PACK_NAME = "Large Pack"
    const val LARGER_PACK_NAME = "Larger Pack"
    const val LARGEST_PACK_NAME = "Largest Pack"

    const val BOARD_PUZZLE = "Puzzle"
    const val BOARD_MOVES = "Moves"
    const val BOARD_UNDO = "Undo"
    const val BOARD_RESTART = "Restart"
    const val BOARD_NEXT_PUZZLE = "Next Puzzle"
    const val BOARD_COMPLETED = "Completed"

    const val RESTART_DIALOG_TITLE = "Restart this puzzle?"
    const val RESTART_DIALOG_MESSAGE = "Your moves on this puzzle will be lost."
    const val DIALOG_CANCEL = "Cancel"
    const val DIALOG_DONE = "Done"
    const val DIALOG_SAVE = "Save"

    const val DESC_BACK = "Back"
    const val DESC_FORWARD = "Forward"
    const val DESC_BADGES = "Badges"
    const val DESC_EXIT = "Exit"
    const val AT_ROW_MARK = ", at row "
    const val TARGET_PREFIX = "Target block,"
    const val WALL_MARK = "Wall,"
    const val ACHIEVEMENT_UNLOCKED = "Achievement Unlocked!"

    const val REMINDERS_SECTION = "Reminders"
    const val SETTING_DAILY_REMINDER = "Daily puzzle reminder"
    const val SETTING_DAILY_REMINDER_HINT = "Remind if you haven't played today"
    const val SETTING_REMINDER_TIME = "Reminder time"
    const val DEFAULT_REMINDER_TIME_TEXT = "20:00"

    private val BLOCK_PATTERN: Pattern =
        Pattern.compile(", (\\d+) by (\\d+), at row (\\d+), column (\\d+)")

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    private val ACHIEVEMENT_IDS =
        listOf(
            "first_level",
            "all_levels_pack_0",
            "all_wall_packs",
            "all_size_packs",
            "moves_1000",
            "optimal_win",
            "undo_master",
            "level_50",
            "first_daily",
            "daily_streak_7",
            "daily_streak_30",
        )

    data class Session(
        val device: UiDevice,
        val targetContext: Context,
        val packageName: String,
    )

    /**
     * Clears persisted game state (in-progress boards, pack/daily stats,
     * achievements, daily streak, and reminder settings), grants runtime
     * permissions, and cold-launches the app onto Pack Select.
     */
    fun launchCleanApp(): Session {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName

        resetAppState(targetContext)
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        startMainActivity(targetContext, packageName)
        assertPackSelectReady(device)
        return Session(device, targetContext, packageName)
    }

    /**
     * Relaunches the main activity in a fresh task without clearing persisted
     * preferences or DataStore, verifying state survives restart.
     */
    fun relaunchPreservingState(session: Session) {
        startMainActivity(session.targetContext, session.packageName)
        assertPackSelectReady(session.device)
    }

    fun resetAppState(context: Context) {
        context
            .getSharedPreferences("in_progress_boards", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        context
            .getSharedPreferences("level_stats", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        context
            .getSharedPreferences("daily_stats", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        val prefix = UnblockJamViewModel.DAILY_KEY_PREFIX
        val dataStoreKeys =
            buildList {
                add("${prefix}_last_completed_day")
                add("${prefix}_current_streak")
                add("${prefix}_best_streak")
                add("${prefix}_reminder_enabled")
                add("${prefix}_reminder_minutes")
                add("achievements_unlocked")
                ACHIEVEMENT_IDS.forEach { add("achievement_progress_$it") }
            }
        runBlocking {
            DataStoreUtils.getInstance(context).removeKeys(dataStoreKeys)
        }
        DailyPuzzleReminder.update(
            context = context,
            keyPrefix = prefix,
            notificationId = REMINDER_NOTIFICATION_ID,
            enabled = false,
            hour = DEFAULT_REMINDER_HOUR,
            minute = DEFAULT_REMINDER_MINUTE,
        )
    }

    private fun startMainActivity(
        targetContext: Context,
        packageName: String,
    ) {
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
    }

    private fun assertPackSelectReady(device: UiDevice) {
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "unblockjam pack list never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(PACK_SELECT_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "shipped packs never finished loading on Pack Select",
            device.wait(Until.findObject(By.text(ORIGINAL_PACK_NAME)), CONTENT_TIMEOUT_MS),
        )
    }

    fun openPack(
        device: UiDevice,
        packName: String,
    ) {
        val pack = scrollToFindText(device, packName)
        assertNotNull("pack '$packName' never appeared on Pack Select", pack)
        pack!!.click()
        assertNotNull(
            "puzzle grid never appeared after opening '$packName'",
            device.wait(Until.findObject(By.text(LEVEL_SELECT_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "first puzzle tile never appeared in '$packName'",
            device.wait(Until.findObject(By.text("1")), CONTENT_TIMEOUT_MS),
        )
    }

    fun openLevel(
        device: UiDevice,
        levelNumber: Int,
    ) {
        val tile = scrollToFindText(device, "$levelNumber")
        assertNotNull("puzzle tile '$levelNumber' never appeared on Puzzle Select", tile)
        tile!!.click()
        assertNotNull(
            "board never appeared after opening puzzle $levelNumber",
            device.wait(Until.findObject(By.descContains(AT_ROW_MARK)), CONTENT_TIMEOUT_MS),
        )
    }

    fun openDailySelector(device: UiDevice) {
        val card = device.wait(Until.findObject(By.text(DAILY_CHALLENGE_TITLE)), CONTENT_TIMEOUT_MS)
        assertNotNull("Daily Challenge card never appeared on Pack Select", card)
        card!!.click()
        assertNotNull(
            "daily level grid never finished generating",
            device.wait(Until.findObject(By.text("1")), DAILY_GENERATION_TIMEOUT_MS),
        )
    }

    fun scrollToFindText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        device.wait(Until.findObject(By.text(text)), timeoutMs / 3)?.let { return it }
        repeat(MAX_SCROLL_ATTEMPTS) {
            scrollDown(device)
            device.findObject(By.text(text))?.let { return it }
        }
        return device.wait(Until.findObject(By.text(text)), SHORT_ABSENCE_MS)
    }

    fun scrollDown(device: UiDevice) {
        val centerX = device.displayWidth / 2
        val startY = (device.displayHeight * 3) / 4
        val endY = device.displayHeight / 4
        device.swipe(centerX, startY, centerX, endY, SCROLL_STEPS)
    }

    fun blocks(device: UiDevice): List<UiObject2> {
        clearAccessibilityCache()
        return device.findObjects(By.descContains(AT_ROW_MARK))
    }

    fun blockDescriptions(device: UiDevice): List<String> = blocks(device).mapNotNull { it.contentDescription }

    fun findBlock(
        device: UiDevice,
        exactDescription: String,
    ): UiObject2? {
        clearAccessibilityCache()
        return device.findObject(By.desc(exactDescription))
    }

    /**
     * Slides [block] by ([deltaCols], [deltaRows]) cells, compensating for
     * Android's touch slop so the drag commits to the exact target cell.
     */
    fun swipeBlockByCells(
        session: Session,
        block: UiObject2,
        deltaCols: Int,
        deltaRows: Int,
    ) {
        val desc = requireNotNull(block.contentDescription) { "block has no contentDescription" }
        val match = BLOCK_PATTERN.matcher(desc)
        assertTrue("unreadable block description: $desc", match.find())
        val widthCells = match.group(1)!!.toInt().coerceAtLeast(1)
        val heightCells = match.group(2)!!.toInt().coerceAtLeast(1)
        val bounds = block.visibleBounds
        val cellWidthPx = bounds.width() / widthCells
        val cellHeightPx = bounds.height() / heightCells
        val slopPx = ViewConfiguration.get(session.targetContext).scaledTouchSlop

        val dx = deltaCols * cellWidthPx + deltaCols.sign * slopPx
        val dy = deltaRows * cellHeightPx + deltaRows.sign * slopPx
        val startX = bounds.centerX()
        val startY = bounds.centerY()
        val endX = (startX + dx).coerceIn(SCREEN_EDGE_MARGIN_PX, session.device.displayWidth - SCREEN_EDGE_MARGIN_PX)
        val endY = (startY + dy).coerceIn(SCREEN_EDGE_MARGIN_PX, session.device.displayHeight - SCREEN_EDGE_MARGIN_PX)
        session.device.swipe(startX, startY, endX, endY, SWIPE_STEPS)
    }

    /** Slides the target block all the way across the exit lane to win the puzzle. */
    fun swipeTargetToExit(device: UiDevice) {
        val target = device.wait(Until.findObject(By.descStartsWith(TARGET_PREFIX)), CONTENT_TIMEOUT_MS)
        assertNotNull("target block not found on board", target)
        val exitLane = device.wait(Until.findObject(By.desc(DESC_EXIT)), CONTENT_TIMEOUT_MS)
        assertNotNull("exit lane not found on board", exitLane)

        val targetBounds = target!!.visibleBounds
        val exitBounds = exitLane!!.visibleBounds
        val endX = exitBounds.right.coerceAtMost(device.displayWidth - SCREEN_EDGE_MARGIN_PX)
        device.swipe(targetBounds.centerX(), targetBounds.centerY(), endX, targetBounds.centerY(), SWIPE_STEPS)
    }

    /**
     * Tries every movable (non-wall) block on the current board in both
     * directions along its long axis until one actually changes the board.
     */
    fun slideAnyMovableBlock(session: Session): Boolean {
        val device = session.device
        val beforeDescs = blockDescriptions(device)
        val beforeMoves = readMoveCount(device)
        for (block in blocks(device)) {
            val desc = block.contentDescription ?: continue
            if (desc.startsWith(WALL_MARK)) continue
            val match = BLOCK_PATTERN.matcher(desc)
            if (!match.find()) continue
            val width = match.group(1)!!.toInt()
            val height = match.group(2)!!.toInt()
            val directions = if (width >= height) listOf(1 to 0, -1 to 0) else listOf(0 to 1, 0 to -1)
            for ((dc, dr) in directions) {
                val fresh = findBlock(device, desc) ?: continue
                swipeBlockByCells(session, fresh, dc, dr)
                val moved =
                    waitUntil(EFFECT_TIMEOUT_MS) {
                        blockDescriptions(device) != beforeDescs || readMoveCount(device) != beforeMoves
                    }
                if (moved) return true
            }
        }
        return false
    }

    /** Solves Original Pack Puzzle 1 in the optimal 2 moves. */
    fun solveOriginalPackPuzzle1(session: Session) {
        val device = session.device
        val blocker = findBlock(device, "Block, 1 by 2, at row 1, column 3")
        assertNotNull("expected vertical blocker at row 1, column 3 on Original Pack puzzle 1", blocker)
        swipeBlockByCells(session, blocker!!, deltaCols = 0, deltaRows = 2)
        assertTrue(
            "vertical blocker did not slide down to row 3, column 3",
            waitUntil(EFFECT_TIMEOUT_MS) {
                findBlock(device, "Block, 1 by 2, at row 3, column 3") != null
            },
        )
        swipeTargetToExit(device)
        assertNotNull(
            "win announcement never appeared after sliding target out the exit",
            device.wait(Until.findObject(By.text("Puzzle solved in 2 moves")), CONTENT_TIMEOUT_MS),
        )
    }

    /** Reads the integer readout directly under the "Puzzle" info-box title. */
    fun readPuzzleNumber(device: UiDevice): Int? = readCounterUnderTitle(device, BOARD_PUZZLE)

    /** Reads the integer readout directly under the "Moves" info-box title. */
    fun readMoveCount(device: UiDevice): Int? = readCounterUnderTitle(device, BOARD_MOVES)

    private fun readCounterUnderTitle(
        device: UiDevice,
        titleText: String,
    ): Int? {
        clearAccessibilityCache()
        return try {
            val title = device.findObject(By.text(titleText)) ?: return null
            val titleBounds = title.visibleBounds
            val candidates =
                device
                    .findObjects(By.pkg(device.currentPackageName))
                    .mapNotNull { obj ->
                        try {
                            val number = obj.text?.trim()?.toIntOrNull() ?: return@mapNotNull null
                            val bounds = obj.visibleBounds
                            if (bounds.top < titleBounds.bottom - 4) return@mapNotNull null
                            val dist =
                                hypot(
                                    (bounds.centerX() - titleBounds.centerX()).toDouble(),
                                    (bounds.top - titleBounds.bottom).toDouble(),
                                )
                            number to dist
                        } catch (_: StaleObjectException) {
                            null
                        }
                    }
            candidates.minByOrNull { it.second }?.first
        } catch (_: StaleObjectException) {
            null
        }
    }

    /** TopAppBar back button (highest "Back" button in the app package). */
    fun topBarBackButton(device: UiDevice): UiObject2? {
        clearAccessibilityCache()
        return device
            .findObjects(By.pkg(device.currentPackageName).desc(DESC_BACK))
            .minByOrNull { it.visibleBounds.top }
    }

    /** LevelPickerBox previous-level arrow ("Back" aligned vertically with "Forward"). */
    fun previousLevelButton(device: UiDevice): UiObject2? {
        clearAccessibilityCache()
        val pkg = device.currentPackageName
        val forward = device.findObject(By.pkg(pkg).desc(DESC_FORWARD)) ?: return null
        val forwardY = forward.visibleBounds.centerY()
        val backs = device.findObjects(By.pkg(pkg).desc(DESC_BACK))
        return backs
            .filter { abs(it.visibleBounds.centerY() - forwardY) <= forward.visibleBounds.height() }
            .minByOrNull { abs(it.visibleBounds.centerY() - forwardY) }
    }

    /** LevelPickerBox next-level arrow. */
    fun nextLevelButton(device: UiDevice): UiObject2? {
        clearAccessibilityCache()
        return device.findObject(By.pkg(device.currentPackageName).desc(DESC_FORWARD))
    }

    /**
     * Checks enabled state on the control itself and its clickable ancestor container,
     * because Material3 Button/IconButton puts `enabled = false` on the outer clickable node.
     */
    fun isControlEnabled(node: UiObject2?): Boolean {
        var current: UiObject2? = node ?: return false
        while (current != null) {
            if (!current.isEnabled) return false
            if (current.isClickable) return true
            current = current.parent
        }
        return true
    }

    /** Checks enabled state of a button identified by its visible text label. */
    fun isButtonTextEnabled(
        device: UiDevice,
        text: String,
    ): Boolean {
        clearAccessibilityCache()
        return isControlEnabled(device.findObject(By.text(text)))
    }

    fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
        }
    }

    /**
     * Finds the Restart confirm button inside the open Restart confirmation
     * dialog (aligned on the same button row as Cancel, disambiguated from the
     * board's Restart button underneath).
     */
    fun dialogConfirmRestartButton(device: UiDevice): UiObject2? {
        val cancel = device.wait(Until.findObject(By.text(DIALOG_CANCEL)), CONTENT_TIMEOUT_MS) ?: return null
        val cancelY = cancel.visibleBounds.centerY()
        return device
            .findObjects(By.text(BOARD_RESTART))
            .minByOrNull { abs(it.visibleBounds.centerY() - cancelY) }
    }

    /** Dismisses any top-of-screen achievement toast so top-bar controls remain unobstructed. */
    fun dismissAchievementToastsIfPresent(device: UiDevice) {
        repeat(3) {
            val toast = device.findObject(By.text(ACHIEVEMENT_UNLOCKED)) ?: return
            toast.click()
            waitUntil(SHORT_ABSENCE_MS) { device.findObject(By.text(ACHIEVEMENT_UNLOCKED)) == null }
        }
    }

    fun waitUntil(
        timeoutMs: Long,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            clearAccessibilityCache()
            val satisfied =
                try {
                    condition()
                } catch (_: StaleObjectException) {
                    false
                }
            if (satisfied) return true
            Thread.sleep(POLL_MS)
        }
        clearAccessibilityCache()
        return try {
            condition()
        } catch (_: StaleObjectException) {
            false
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
                // Not a headlessly grantable permission.
            } catch (_: IOException) {
                // Shell pipe failed; downstream content assertions surface any missing grant.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (_: SecurityException) {
                // Appop absent on this platform release.
            } catch (_: IOException) {
                // Shell pipe failed; downstream content assertions surface any missing grant.
            }
        }
    }
}
