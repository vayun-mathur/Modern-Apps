package com.vayunmathur.games.sudoku.ui

import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.games.sudoku.data.BoardSize
import com.vayunmathur.games.sudoku.data.Difficulty
import com.vayunmathur.games.sudoku.data.GameConfig
import com.vayunmathur.games.sudoku.data.SudokuDataStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import java.io.IOException

/** Parsed snapshot of one cell from the live Sudoku grid accessibility tree. */
internal data class CellSnapshot(
    val row: Int,
    val col: Int,
    val value: String,
    val desc: String,
) {
    val isEmpty: Boolean get() = value == EMPTY_VALUE
    val positionPrefix: String get() = "Row $row, column $col"

    fun isPeerOf(
        other: CellSnapshot,
        size: BoardSize,
    ): Boolean {
        if (row == other.row && col == other.col) return false
        val sameRow = row == other.row
        val sameCol = col == other.col
        val sameBox =
            (row - 1) / size.boxRows == (other.row - 1) / size.boxRows &&
                (col - 1) / size.boxCols == (other.col - 1) / size.boxCols
        return sameRow || sameCol || sameBox
    }
}

/**
 * Shared UiAutomator + accessibility-tree harness for `:games:sudoku` E2E tests.
 *
 * Uses UiDevice polling rather than compose-test: Compose's Espresso idle-sync reflects on hidden
 * InputManager APIs removed on current Android releases.
 */
internal object SudokuE2eHarness {
    const val CONTENT_TIMEOUT_MS = 15_000L
    const val SHORT_TIMEOUT_MS = 5_000L
    const val GATE_TIMEOUT_MS = 5_000L
    const val POLL_MS = 200L

    const val APP_NAME = "Sudoku"
    const val NEW_GAME_BUTTON = "New Game"
    const val CONTINUE_BUTTON = "Continue"
    const val BOARD_SIZE_LABEL = "Board size"
    const val DIFFICULTY_LABEL = "Difficulty"
    const val STATISTICS_LABEL = "Statistics"
    const val WON_LABEL = "won"
    const val SIZE_SIX_LABEL = "6x6"
    const val SIZE_NINE_LABEL = "9x9"
    const val SIZE_TWELVE_LABEL = "12x12"
    const val DIFFICULTY_EASY_LABEL = "Easy"
    const val DIFFICULTY_MEDIUM_LABEL = "Medium"
    const val DIFFICULTY_HARD_LABEL = "Hard"
    const val DIFFICULTY_EXPERT_LABEL = "Expert"
    const val ANSWER_MODE_LABEL = "Answer mode"
    const val HIGHLIGHT_MISTAKES_LABEL = "Highlight mistakes"
    const val NOTES_BUTTON = "Notes"
    const val ERASE_BUTTON = "Erase"
    const val UNDO_BUTTON = "Undo"
    const val HINT_BUTTON = "Hint"
    const val GIVE_UP_BUTTON = "Give Up"
    const val CANCEL_BUTTON = "Cancel"
    const val GIVE_UP_DIALOG_TITLE = "Give up this puzzle?"
    const val GIVE_UP_DIALOG_MESSAGE = "This counts as a loss."
    const val OUT_OF_LIVES_TITLE = "Out of lives"
    const val OUT_OF_LIVES_MESSAGE = "Three wrong digits ended this puzzle."
    const val TRY_AGAIN_BUTTON = "Try Again"
    const val CONGRATULATIONS_TITLE = "Congratulations!"
    const val PLAY_AGAIN_BUTTON = "Play Again"
    const val VIEW_BOARD_BUTTON = "View Board"
    const val SHOW_RESULT_BUTTON = "Show Result"
    const val BACK_LABEL = "Back"
    const val BADGES_DESC = "Badges"
    const val GAME_CENTER_TITLE = "Game Center"
    const val CELL_FIRST_PREFIX = "Row 1, column 1"
    const val CELL_DESC_PREFIX = "Row "
    const val EMPTY_SUFFIX = ", empty"
    const val GIVEN_STATE = "given"
    const val ENTERED_STATE = "entered"
    const val INCORRECT_STATE = "incorrect"
    const val CONFLICT_STATE = "repeated in row, column or box"
    const val NOTES_STATE = "notes"
    const val HINTS_PREFIX = "Hints: "
    const val TIME_PREFIX = "Time: "
    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

    private const val DIALOG_PARENT_DEPTH = 8
    private const val STATS_PREFS_NAME = "sudoku_stats"
    private val CELL_REGEX = Regex("^Row (\\d+), column (\\d+), (.+)$")
    private val REMAINING_REGEX = Regex("^(\\d+) remaining$")
    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    data class Env(
        val instrumentation: Instrumentation,
        val device: UiDevice,
        val targetContext: Context,
        val packageName: String,
    )

    fun launchFreshHome(): Env {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName

        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        finishRunningActivities(instrumentation)
        resetAppState(targetContext.applicationContext)
        startLauncherActivity(targetContext, packageName, clearTask = true)

        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "sudoku home never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(NEW_GAME_BUTTON)), CONTENT_TIMEOUT_MS),
        )
        return Env(instrumentation, device, targetContext, packageName)
    }

    fun relaunchCleanTaskPreservingData(env: Env) {
        finishRunningActivities(env.instrumentation)
        startLauncherActivity(env.targetContext, env.packageName, clearTask = true)
        assertNotNull(
            "sudoku home never appeared after relaunch",
            env.device.wait(Until.findObject(By.text(NEW_GAME_BUTTON)), CONTENT_TIMEOUT_MS),
        )
    }

    fun resumeExistingTask(env: Env) {
        val intent = env.targetContext.packageManager.getLaunchIntentForPackage(env.packageName)
        assertNotNull("no launcher intent for ${env.packageName}", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        env.targetContext.startActivity(intent)
    }

    /**
     * Leaves the app for the launcher. On fresh headless AVDs (`user_setup_complete=0`)
     * `UiDevice.pressHome()` can be ignored, so fall back to `ACTION_MAIN`/`CATEGORY_HOME`.
     */
    fun goHome(env: Env) {
        env.device.pressHome()
        if (pollUntil(1_500L) { env.device.currentPackageName != env.packageName }) return
        val homeIntent =
            Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        env.targetContext.startActivity(homeIntent)
    }

    fun clearA11yCache(instrumentation: Instrumentation = InstrumentationRegistry.getInstrumentation()) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.clearCache()
        }
    }

    /**
     * Material3 `Button`/`OutlinedButton`/`IconButton` puts `enabled=false` on the clickable
     * ancestor container, not the inner `TextView` or `contentDescription` child.
     */
    fun isControlEnabled(node: UiObject2): Boolean {
        var current: UiObject2? = node
        while (current != null) {
            if (!current.isEnabled) return false
            if (current.isClickable) return true
            current = current.parent
        }
        return node.isEnabled
    }

    fun selectBoardSize(
        device: UiDevice,
        sizeLabel: String,
    ) {
        val target =
            pollForValue(CONTENT_TIMEOUT_MS) {
                // Size labels also appear in the statistics cards below; the segmented button is topmost.
                device.findObjects(By.text(sizeLabel)).minByOrNull { it.visibleBounds.top }
            }
        assertNotNull("$sizeLabel board size option never appeared", target)
        target!!.click()
    }

    fun selectDifficulty(
        device: UiDevice,
        difficultyLabel: String,
    ) {
        val target = device.wait(Until.findObject(By.text(difficultyLabel)), CONTENT_TIMEOUT_MS)
        assertNotNull("$difficultyLabel difficulty option never appeared", target)
        target!!.click()
    }

    fun startNewGame(
        device: UiDevice,
        sizeLabel: String? = null,
        difficultyLabel: String? = null,
    ) {
        if (sizeLabel != null) selectBoardSize(device, sizeLabel)
        if (difficultyLabel != null) selectDifficulty(device, difficultyLabel)
        val newGame = waitOrScrollFor(device, By.text(NEW_GAME_BUTTON))
        assertNotNull("New Game button never appeared on sudoku home", newGame)
        newGame!!.click()
        assertNotNull(
            "sudoku board never appeared after starting a puzzle",
            device.wait(Until.findObject(By.descContains(CELL_FIRST_PREFIX)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "erase button never appeared on the sudoku board",
            waitOrScrollFor(device, By.text(ERASE_BUTTON)),
        )
    }

    fun waitOrScrollFor(
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        pollForValue(SHORT_TIMEOUT_MS) { device.findObject(selector) }?.let { return it }
        val w = device.displayWidth
        val h = device.displayHeight
        device.swipe(w / 2, (h * 0.78f).toInt(), w / 2, (h * 0.25f).toInt(), 12)
        return pollForValue(timeoutMs) { device.findObject(selector) }
    }

    fun waitOrScrollUpFor(
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        pollForValue(SHORT_TIMEOUT_MS) { device.findObject(selector) }?.let { return it }
        val w = device.displayWidth
        val h = device.displayHeight
        device.swipe(w / 2, (h * 0.25f).toInt(), w / 2, (h * 0.78f).toInt(), 12)
        return pollForValue(timeoutMs) { device.findObject(selector) }
    }

    fun clickDialogButton(
        device: UiDevice,
        dialogTitle: String,
        buttonText: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val title = device.wait(Until.findObject(By.text(dialogTitle)), timeoutMs)
        assertNotNull("dialog $dialogTitle never appeared", title)
        var node = title!!.parent
        repeat(DIALOG_PARENT_DEPTH) {
            val current = node ?: throw AssertionError("button $buttonText not inside $dialogTitle dialog")
            val match = findTextInTree(current, buttonText)
            if (match != null) {
                match.click()
                return
            }
            node = current.parent
        }
        throw AssertionError("button $buttonText not inside $dialogTitle dialog")
    }

    fun parseCells(device: UiDevice): List<CellSnapshot> =
        device.findObjects(By.descStartsWith(CELL_DESC_PREFIX)).mapNotNull { obj ->
            val desc = obj.contentDescription ?: return@mapNotNull null
            val match = CELL_REGEX.matchEntire(desc) ?: return@mapNotNull null
            CellSnapshot(
                row = match.groupValues[1].toInt(),
                col = match.groupValues[2].toInt(),
                value = match.groupValues[3],
                desc = desc,
            )
        }

    fun findConflictingPeerPair(
        env: Env,
        size: BoardSize,
        requireEnabledKey: Boolean = false,
    ): Pair<CellSnapshot, CellSnapshot>? {
        val cells = parseCells(env.device)
        val givens =
            cells.filter {
                !it.isEmpty &&
                    stateOf(env.instrumentation, it.positionPrefix)?.contains(GIVEN_STATE) == true
            }
        val empties = cells.filter { it.isEmpty }
        for (given in givens) {
            if (requireEnabledKey) {
                val key = env.device.findObject(By.desc("Enter ${given.value}"))
                if (key == null || !isControlEnabled(key)) continue
            }
            val peerEmpty = empties.firstOrNull { given.isPeerOf(it, size) }
            if (peerEmpty != null) return given to peerEmpty
        }
        return null
    }

    fun findTwoEmptyPeers(
        device: UiDevice,
        size: BoardSize,
    ): Pair<CellSnapshot, CellSnapshot>? {
        val empties = parseCells(device).filter { it.isEmpty }
        for (i in empties.indices) {
            for (j in i + 1 until empties.size) {
                if (empties[i].isPeerOf(empties[j], size)) {
                    return empties[i] to empties[j]
                }
            }
        }
        return null
    }

    fun remainingCountForDigit(
        instrumentation: Instrumentation,
        symbol: String,
    ): Int? {
        val state = stateOf(instrumentation, "Enter $symbol") ?: return null
        val match = REMAINING_REGEX.matchEntire(state) ?: return null
        return match.groupValues[1].toIntOrNull()
    }

    /**
     * Reads the accessibility `stateDescription` of the node whose `contentDescription` starts
     * with [descPrefix]. `UiObject2` does not expose `stateDescription`.
     */
    fun stateOf(
        instrumentation: Instrumentation,
        descPrefix: String,
    ): String? =
        findAccessibilityNode(instrumentation) { node ->
            node.contentDescription?.toString()?.startsWith(descPrefix) == true
        }?.stateDescription?.toString()

    @Suppress("DEPRECATION")
    fun isSelectedByDescPrefix(
        instrumentation: Instrumentation,
        descPrefix: String,
    ): Boolean {
        val node =
            findAccessibilityNode(instrumentation) { node ->
                node.contentDescription?.toString()?.startsWith(descPrefix) == true
            } ?: return false
        // Compose maps SemanticsProperties.Selected on Role.Button nodes to checkable+checked.
        return node.isSelected || (node.isCheckable && node.isChecked)
    }

    @Suppress("DEPRECATION")
    fun isCheckedByTextContains(
        instrumentation: Instrumentation,
        textFragment: String,
    ): Boolean? {
        val textNode =
            findAccessibilityNode(instrumentation) { node ->
                node.text?.toString()?.contains(textFragment) == true
            } ?: return null
        var current: AccessibilityNodeInfo? = textNode
        while (current != null) {
            if (current.isCheckable) return current.isChecked
            current = current.parent
        }
        // Fallback: checkable sibling inside the same clickable/container parent (e.g. Switch row).
        val container = textNode.parent
        if (container != null) {
            val checkableChild = findInSubtree(container) { it.isCheckable }
            if (checkableChild != null) return checkableChild.isChecked
        }
        return null
    }

    fun findStatsCardText(
        instrumentation: Instrumentation,
        sizeLabel: String,
    ): String? {
        clearA11yCache(instrumentation)
        val root = instrumentation.uiAutomation.rootInActiveWindow ?: return null
        var bestText: String? = null
        var bestDepth = -1
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(root to 0)
        while (queue.isNotEmpty()) {
            val (node, depth) = queue.removeFirst()
            val combined = collectSubtreeText(node)
            if (combined.contains(sizeLabel) && combined.contains(WON_LABEL)) {
                if (depth > bestDepth) {
                    bestDepth = depth
                    bestText = combined
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it to depth + 1) }
            }
        }
        return bestText
    }

    fun pollUntil(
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

    fun <T> pollForValue(
        timeoutMs: Long,
        supplier: () -> T?,
    ): T? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            clearA11yCache()
            supplier()?.let { return it }
            Thread.sleep(POLL_MS)
        }
        clearA11yCache()
        return supplier()
    }

    private fun findAccessibilityNode(
        instrumentation: Instrumentation,
        predicate: (AccessibilityNodeInfo) -> Boolean,
    ): AccessibilityNodeInfo? {
        clearA11yCache(instrumentation)
        val root = instrumentation.uiAutomation.rootInActiveWindow ?: return null
        return findInSubtree(root, predicate)
    }

    private fun findInSubtree(
        root: AccessibilityNodeInfo,
        predicate: (AccessibilityNodeInfo) -> Boolean,
    ): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (predicate(node)) return node
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun collectSubtreeText(root: AccessibilityNodeInfo): String {
        val parts = mutableListOf<String>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            node.text
                ?.toString()
                ?.takeIf { it.isNotBlank() }
                ?.let { parts += it }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return parts.joinToString(" ")
    }

    private fun findTextInTree(
        root: UiObject2,
        text: String,
    ): UiObject2? {
        val queue = ArrayDeque<UiObject2>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.text == text) return node
            queue.addAll(node.children)
        }
        return null
    }

    private fun finishRunningActivities(instrumentation: Instrumentation) {
        val activeStages =
            listOf(Stage.CREATED, Stage.STARTED, Stage.RESUMED, Stage.PAUSED, Stage.STOPPED)
        instrumentation.runOnMainSync {
            val monitor = ActivityLifecycleMonitorRegistry.getInstance()
            for (stage in activeStages) {
                for (activity in monitor.getActivitiesInStage(stage)) {
                    if (!activity.isFinishing) activity.finish()
                }
            }
        }
        pollUntil(SHORT_TIMEOUT_MS) {
            var remaining = 0
            instrumentation.runOnMainSync {
                val monitor = ActivityLifecycleMonitorRegistry.getInstance()
                remaining = activeStages.sumOf { monitor.getActivitiesInStage(it).size }
            }
            remaining == 0
        }
    }

    private fun resetAppState(appContext: Context) {
        runBlocking {
            val store = SudokuDataStore(appContext)
            store.setAnswerMode(false)
            store.setHighlightMistakes(true)
            for (size in BoardSize.entries) {
                for (difficulty in Difficulty.entries) {
                    store.clearInProgress(GameConfig(size, difficulty).variant)
                }
            }
        }
        appContext
            .getSharedPreferences(STATS_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    private fun startLauncherActivity(
        targetContext: Context,
        packageName: String,
        clearTask: Boolean,
    ) {
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        val flags =
            if (clearTask) {
                Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK
            } else {
                Intent.FLAG_ACTIVITY_NEW_TASK
            }
        intent!!.addFlags(flags)
        targetContext.startActivity(intent)
    }

    private fun grantAllRequestedPermissions(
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
                // Not a headlessly grantable permission: nothing to do.
            } catch (ignored: IOException) {
                // Shell pipe failed: the content assertions below report it.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
                // Appop missing on this release: the gate assertion reports it.
            } catch (ignored: IOException) {
                // Shell pipe failed: the gate assertion below reports it.
            }
        }
    }
}

private const val EMPTY_VALUE = "empty"
