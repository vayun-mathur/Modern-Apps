package com.vayunmathur.games.nonogram.ui

import android.app.Activity
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.games.nonogram.data.DAILY_SIZE
import com.vayunmathur.games.nonogram.data.GameMode
import com.vayunmathur.games.nonogram.data.MarkMode
import com.vayunmathur.games.nonogram.data.NonogramDataStore
import com.vayunmathur.games.nonogram.data.NonogramGameState
import com.vayunmathur.games.nonogram.data.NonogramPuzzle
import com.vayunmathur.games.nonogram.data.STARTING_HEARTS
import com.vayunmathur.games.nonogram.data.StoredBoard
import com.vayunmathur.games.nonogram.data.sizeForLevel
import com.vayunmathur.games.nonogram.domain.NonogramClues
import com.vayunmathur.games.nonogram.domain.NonogramDifficulty
import com.vayunmathur.games.nonogram.domain.NonogramGenerator
import com.vayunmathur.games.nonogram.domain.nonogramDifficultyForLevel
import com.vayunmathur.games.nonogram.platform.NonogramViewModel
import com.vayunmathur.library.util.DailyChallengeStore
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.work.DailyPuzzleReminder
import com.vayunmathur.library.work.DailyReminderSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import java.io.IOException

/**
 * Shared deterministic harness for `:games:nonogram` on-device E2E tests.
 *
 * Uses UiDevice + live AccessibilityNodeInfo inspection rather than Compose's Espresso idle-sync
 * (which reflects on removed hidden InputManager APIs on current Android releases). Runs inside
 * the app's instrumentation process so tests can reset DataStore cleanly between cases and derive
 * deterministic solutions via [NonogramGenerator] using the exact same seeds as [NonogramViewModel].
 */
internal object NonogramE2eHarness {
    const val CONTENT_TIMEOUT_MS = 20_000L
    const val SHORT_TIMEOUT_MS = 5_000L
    const val GATE_TIMEOUT_MS = 3_000L
    private const val POLL_MS = 150L

    /** Matches [NonogramViewModel]'s private daily seed offset. */
    private const val DAILY_SEED_OFFSET = 1_100_000_000L

    // Board & chrome text markers
    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
    const val MODE_LEVELS_LABEL = "Levels"
    const val MODE_DAILY_LABEL = "Daily"
    const val LEVEL_TITLE_PREFIX = "Level "
    const val MARK_MODE_FILL = "Fill"
    const val MARK_MODE_CROSS = "Cross"
    const val HINT_FILL = "Tap or drag to fill; hold to cross"
    const val HINT_CROSS = "Tap or drag to cross; hold to fill"
    const val UNDO_LABEL = "Undo"
    const val RESTART_LABEL = "Restart"
    const val CANCEL_LABEL = "Cancel"
    const val SAVE_LABEL = "Save"
    const val DONE_LABEL = "Done"
    const val SOLVED_LABEL = "Solved!"
    const val NEXT_LEVEL_LABEL = "Next Level"
    const val DAILY_COME_BACK_LABEL = "Come back tomorrow for a new puzzle."
    const val OUT_OF_HEARTS_LABEL = "Out of hearts!"
    const val TRY_AGAIN_LABEL = "Try Again"
    const val RESTART_DIALOG_TITLE = "Restart puzzle?"
    const val RESTART_DIALOG_MESSAGE = "Clears all marks on this board."
    const val REMINDER_TITLE = "Daily reminder"
    const val REMINDERS_SECTION_LABEL = "Reminders"
    const val DAILY_REMINDER_SWITCH_LABEL = "Daily puzzle reminder"
    const val REMINDER_TIME_LABEL = "Reminder time"
    const val DEFAULT_REMINDER_TIME = "20:00"
    const val BADGES_CD = "Badges"
    const val GAME_CENTER_TITLE = "Game Center"
    const val BACK_CD = "Back"
    const val ACHIEVEMENT_UNLOCKED_LABEL = "Achievement Unlocked!"

    // Spoken cell & clue state descriptions
    const val BLANK_STATE = "Blank"
    const val FILLED_STATE = "Filled"
    const val CROSSED_STATE = "Crossed out"
    const val REVEALED_STATE = "Empty, revealed by a mistake"
    const val CLUE_COMPLETED_STATE = "Completed"

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    private val DEFAULT_STORE_RESET_KEYS =
        listOf(
            "${NonogramViewModel.DAILY_KEY_PREFIX}_last_completed_day",
            "${NonogramViewModel.DAILY_KEY_PREFIX}_current_streak",
            "${NonogramViewModel.DAILY_KEY_PREFIX}_best_streak",
            "achievements_unlocked",
            "achievement_progress_puzzles_10",
            "achievement_progress_puzzles_50",
            "achievement_progress_daily_streak_7",
            "achievement_progress_daily_streak_30",
        )

    fun cellDesc(
        size: Int,
        index: Int,
    ): String = "Row ${index / size + 1}, column ${index % size + 1}"

    fun heartsDesc(remaining: Int): String = if (remaining == 1) "1 heart left" else "$remaining hearts left"

    fun dayStreakText(days: Int): String = "$days day streak"

    fun puzzleForLevel(level: Int): NonogramPuzzle =
        requireNotNull(
            NonogramGenerator.generateSeeded(
                size = sizeForLevel(level),
                seed = level.toLong(),
                rounds = NonogramGenerator.DEFAULT_ROUNDS,
                difficulty = nonogramDifficultyForLevel(level),
            ),
        ) { "Expected deterministic puzzle for level $level" }

    fun puzzleForDaily(day: Long): NonogramPuzzle =
        requireNotNull(
            NonogramGenerator.generateSeeded(
                size = DAILY_SIZE,
                seed = DAILY_SEED_OFFSET + day,
                rounds = NonogramGenerator.DEFAULT_ROUNDS,
                difficulty = NonogramDifficulty.STANDARD,
            ),
        ) { "Expected deterministic daily puzzle for day $day" }

    /**
     * Indices that start in [BLANK_STATE] on a fresh [puzzle] (excluding zero-clue auto-crosses).
     */
    fun initialBlankIndices(
        puzzle: NonogramPuzzle,
        mode: GameMode,
        level: Int,
    ): Set<Int> {
        val fresh =
            NonogramGameState(
                puzzle = puzzle,
                filled = emptySet(),
                crossed = emptySet(),
                revealedBlanks = emptySet(),
                hearts = STARTING_HEARTS,
                mode = mode,
                level = level,
            )
        val autoCrossed = NonogramClues.autoCrossedCells(fresh)
        return (0 until puzzle.size * puzzle.size).filterTo(mutableSetOf()) { it !in autoCrossed }
    }

    /** Finishes all live activities in the instrumentation process so old ViewModels stop collecting DataStore. */
    fun finishAllActivities(instrumentation: Instrumentation) {
        val activities = mutableListOf<Activity>()
        instrumentation.runOnMainSync {
            val monitor = ActivityLifecycleMonitorRegistry.getInstance()
            for (stage in listOf(Stage.RESUMED, Stage.PAUSED, Stage.STOPPED, Stage.STARTED, Stage.CREATED)) {
                activities.addAll(monitor.getActivitiesInStage(stage))
            }
            for (activity in activities.distinct()) {
                if (!activity.isFinishing) {
                    activity.finish()
                }
            }
        }
        instrumentation.waitForIdleSync()
    }

    /**
     * Resets persisted app state to a deterministic starting point before launching [MainActivity].
     */
    fun resetAppState(
        context: Context,
        level: Int = 1,
        mode: GameMode = GameMode.CASUAL,
        markMode: MarkMode = MarkMode.FILL,
        reminderEnabled: Boolean = false,
        reminderMinutesOfDay: Long = DailyPuzzleReminder.DEFAULT_MINUTES_OF_DAY,
        casualBoard: StoredBoard? = null,
        dailyBoard: StoredBoard? = null,
    ) {
        val dataStore = NonogramDataStore(context)
        val dailyStore = DailyChallengeStore(context, NonogramViewModel.DAILY_KEY_PREFIX)
        val reminderSettings = DailyReminderSettings(context, NonogramViewModel.DAILY_KEY_PREFIX)
        val today = dailyStore.todayEpochDay()

        runBlocking(Dispatchers.IO) {
            dataStore.saveLevel(level)
            if (casualBoard != null) {
                dataStore.saveBoard(casualBoard, daily = false, level = level, day = today)
            }
            dataStore.ensureDailyDay(today)
            dataStore.saveBoard(dailyBoard ?: StoredBoard(), daily = true, level = level, day = today)
            dataStore.setGameMode(mode)
            dataStore.setMarkMode(markMode)

            reminderSettings.setEnabled(reminderEnabled)
            reminderSettings.setMinutesOfDay(reminderMinutesOfDay)

            DataStoreUtils.getInstance(context).removeKeys(DEFAULT_STORE_RESET_KEYS)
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
            } catch (ignored: SecurityException) {
                // Not a headlessly grantable permission.
            } catch (ignored: IOException) {
                // Shell pipe failed; downstream content assertions report any missing grant.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
                // Appop unavailable on this release.
            } catch (ignored: IOException) {
                // Shell pipe failed.
            }
        }
    }

    /** Launches Nonogram cleanly with granted permissions and asserts no permission gate blocks it. */
    fun launchApp(
        instrumentation: Instrumentation,
        device: UiDevice,
    ): String {
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)

        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)

        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        return packageName
    }

    fun clearAccessibilityCache(instrumentation: Instrumentation) {
        runCatching { instrumentation.uiAutomation.clearCache() }
    }

    fun waitForObject(
        instrumentation: Instrumentation,
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            clearAccessibilityCache(instrumentation)
            val found =
                try {
                    device.findObject(selector)
                } catch (_: StaleObjectException) {
                    null
                }
            if (found != null) return found
            if (SystemClock.uptimeMillis() >= deadline) return null
            SystemClock.sleep(POLL_MS)
        }
    }

    fun pollUntil(
        timeoutMs: Long,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return true
            SystemClock.sleep(POLL_MS)
        }
        return condition()
    }

    /** All accessible window roots, prioritizing the active window first. */
    private fun allWindowRoots(instrumentation: Instrumentation): List<AccessibilityNodeInfo> {
        clearAccessibilityCache(instrumentation)
        val roots = mutableListOf<AccessibilityNodeInfo>()
        instrumentation.uiAutomation.rootInActiveWindow?.let { roots.add(it) }
        for (window in instrumentation.uiAutomation.windows) {
            val root = window.root ?: continue
            if (roots.none { it == root }) {
                roots.add(root)
            }
        }
        return roots
    }

    private fun walkNodes(
        root: AccessibilityNodeInfo,
        visitor: (AccessibilityNodeInfo) -> Boolean,
    ): Boolean {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (visitor(node)) return true
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return false
    }

    fun stateOfExactDesc(
        instrumentation: Instrumentation,
        exactDesc: String,
    ): String? {
        for (root in allWindowRoots(instrumentation)) {
            var found: String? = null
            val matched =
                walkNodes(root) { node ->
                    if (node.contentDescription?.toString() == exactDesc) {
                        found = node.stateDescription?.toString()
                        true
                    } else {
                        false
                    }
                }
            if (matched) return found
        }
        return null
    }

    fun hasExactDesc(
        instrumentation: Instrumentation,
        exactDesc: String,
    ): Boolean {
        for (root in allWindowRoots(instrumentation)) {
            val matched =
                walkNodes(root) { node ->
                    node.contentDescription?.toString() == exactDesc
                }
            if (matched) return true
        }
        return false
    }

    fun hasExactText(
        instrumentation: Instrumentation,
        exactText: String,
    ): Boolean {
        for (root in allWindowRoots(instrumentation)) {
            val matched =
                walkNodes(root) { node ->
                    node.text?.toString() == exactText
                }
            if (matched) return true
        }
        return false
    }

    /** Returns the [AccessibilityNodeInfo.isEnabled] state of the button/control labelled [exactText]. */
    fun isButtonEnabled(
        instrumentation: Instrumentation,
        exactText: String,
    ): Boolean? {
        for (root in allWindowRoots(instrumentation)) {
            var enabled: Boolean? = null
            val matched =
                walkNodes(root) { node ->
                    if (node.text?.toString() == exactText) {
                        var current: AccessibilityNodeInfo? = node
                        var effectiveEnabled = node.isEnabled
                        while (current != null && !current.isClickable) {
                            effectiveEnabled = effectiveEnabled && current.isEnabled
                            current = current.parent
                        }
                        if (current != null) {
                            effectiveEnabled = effectiveEnabled && current.isEnabled
                        }
                        enabled = effectiveEnabled
                        true
                    } else {
                        false
                    }
                }
            if (matched) return enabled
        }
        return null
    }

    /**
     * Returns whether the segment/item labelled [exactText] is selected/checked.
     * Material 3 `SegmentedButton` uses `Role.RadioButton`, which surfaces selection as
     * `isCheckable && isChecked` rather than `isSelected` on Android `AccessibilityNodeInfo`.
     */
    fun isSegmentSelected(
        instrumentation: Instrumentation,
        exactText: String,
    ): Boolean? {
        for (root in allWindowRoots(instrumentation)) {
            var selected: Boolean? = null
            val matched =
                walkNodes(root) { node ->
                    if (node.text?.toString() == exactText) {
                        var current: AccessibilityNodeInfo? = node
                        while (current != null) {
                            val active = current.isSelected || (current.isCheckable && current.isChecked)
                            if (active) {
                                selected = true
                                return@walkNodes true
                            }
                            if (current.isClickable || current.isCheckable) {
                                selected = false
                                return@walkNodes true
                            }
                            current = current.parent
                        }
                        selected = node.isSelected || (node.isCheckable && node.isChecked)
                        true
                    } else {
                        false
                    }
                }
            if (matched) return selected
        }
        return null
    }

    /** Returns [AccessibilityNodeInfo.isChecked] for a toggleable switch row containing [label]. */
    fun isSwitchChecked(
        instrumentation: Instrumentation,
        label: String,
    ): Boolean? {
        for (root in allWindowRoots(instrumentation)) {
            var checked: Boolean? = null
            val matched =
                walkNodes(root) { node ->
                    val text = node.text?.toString()
                    if (text != null && (text == label || text.contains(label))) {
                        var current: AccessibilityNodeInfo? = node
                        while (current != null) {
                            if (current.isCheckable) {
                                checked = current.isChecked
                                return@walkNodes true
                            }
                            current = current.parent
                        }
                    }
                    false
                }
            if (matched) return checked
        }
        return null
    }

    /** Returns the stateDescription of every clue digit belonging to 1-based [row1Based]. */
    fun clueStatesForRow(
        instrumentation: Instrumentation,
        row1Based: Int,
    ): List<String?> {
        val prefix = "Row $row1Based clue: "
        val states = mutableListOf<String?>()
        for (root in allWindowRoots(instrumentation)) {
            walkNodes(root) { node ->
                val desc = node.contentDescription?.toString()
                if (desc != null && desc.startsWith(prefix)) {
                    states.add(node.stateDescription?.toString())
                }
                false
            }
        }
        return states
    }

    /**
     * Finds the window containing [windowMarkerText] (e.g., an AlertDialog title or DropdownMenu item)
     * and clicks the exact [buttonText] node inside THAT window, avoiding collisions with identically
     * named buttons underneath in the activity window.
     */
    fun clickButtonInWindowContaining(
        instrumentation: Instrumentation,
        device: UiDevice,
        windowMarkerText: String,
        buttonText: String,
    ): Boolean {
        for (root in allWindowRoots(instrumentation)) {
            val hasMarker =
                walkNodes(root) { node ->
                    node.text?.toString() == windowMarkerText
                }
            if (!hasMarker) continue
            val rect = Rect()
            val foundButton =
                walkNodes(root) { node ->
                    if (node.text?.toString() == buttonText) {
                        node.getBoundsInScreen(rect)
                        !rect.isEmpty
                    } else {
                        false
                    }
                }
            if (foundButton) {
                return device.click(rect.centerX(), rect.centerY())
            }
        }
        return false
    }

    fun clickCell(
        device: UiDevice,
        exactDesc: String,
    ) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val cell = waitForObject(inst, device, By.desc(exactDesc), CONTENT_TIMEOUT_MS)
        assertNotNull("cell '$exactDesc' not found", cell)
        cell!!.click()
    }

    fun longClickCell(
        device: UiDevice,
        exactDesc: String,
    ) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val cell = waitForObject(inst, device, By.desc(exactDesc), CONTENT_TIMEOUT_MS)
        assertNotNull("cell '$exactDesc' not found for long click", cell)
        cell!!.longClick()
    }

    fun dragBetweenCells(
        device: UiDevice,
        fromDesc: String,
        toDesc: String,
        steps: Int = 12,
    ) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val start = waitForObject(inst, device, By.desc(fromDesc), CONTENT_TIMEOUT_MS)
        val end = waitForObject(inst, device, By.desc(toDesc), CONTENT_TIMEOUT_MS)
        assertNotNull("start cell '$fromDesc' not found", start)
        assertNotNull("end cell '$toDesc' not found", end)
        val startCenter = start!!.visibleCenter
        val endCenter = end!!.visibleCenter
        // Use swipe (immediate drag) rather than UiDevice.drag, which holds a long-press
        // before moving and would trigger BoardGestures' long-press alternate-mark path.
        device.swipe(startCenter.x, startCenter.y, endCenter.x, endCenter.y, steps)
    }

    /** Dismisses any floating achievement unlock banners so top-bar actions remain unobstructed. */
    fun dismissAchievementToastsIfPresent(
        instrumentation: Instrumentation,
        device: UiDevice,
    ) {
        repeat(4) {
            val toast = device.wait(Until.findObject(By.text(ACHIEVEMENT_UNLOCKED_LABEL)), 600L) ?: return
            toast.click()
            pollUntil(SHORT_TIMEOUT_MS) { !hasExactText(instrumentation, ACHIEVEMENT_UNLOCKED_LABEL) }
        }
    }
}
