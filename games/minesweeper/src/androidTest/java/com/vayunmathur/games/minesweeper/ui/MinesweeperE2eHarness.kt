package com.vayunmathur.games.minesweeper.ui

import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.edit
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.games.minesweeper.data.InProgressField
import com.vayunmathur.games.minesweeper.data.MinesweeperStatsRepository
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import java.io.IOException
import java.util.regex.Pattern

/**
 * Shared UiAutomator harness for Minesweeper on-device E2E tests.
 *
 * Uses UiDevice polling rather than compose-test rules because Compose's Espresso
 * idle-sync reflects on hidden InputManager APIs absent on current Android releases.
 */
internal object MinesweeperE2eHarness {
    const val CONTENT_TIMEOUT_MS = 15_000L
    const val GATE_TIMEOUT_MS = 5_000L
    const val EFFECT_TIMEOUT_MS = 10_000L
    const val SHORT_WAIT_MS = 1_500L
    const val POLL_MS = 200L
    private const val DIALOG_PARENT_DEPTH = 10

    const val APP_NAME = "Minesweeper"
    const val NEW_GAME_BUTTON = "New Game"
    const val CONTINUE_BUTTON = "Continue"
    const val BACK_BUTTON = "Back"
    const val CANCEL_BUTTON = "Cancel"
    const val STATS_HEADING = "Statistics"
    const val NEW_FIELD_TITLE = "New Field"
    const val FIELD_SIZE_LABEL = "Field size"
    const val MINES_LABEL = "Mines"
    const val SIZE_SMALL = "Small"
    const val SIZE_MEDIUM = "Medium"
    const val SIZE_LARGE = "Large"
    const val DIFF_EASY = "Easy"
    const val DIFF_MEDIUM = "Medium"
    const val DIFF_HARD = "Hard"
    const val DIFF_EXPERT = "Expert"
    const val DIG_BUTTON = "Dig"
    const val FLAG_BUTTON = "Flag"
    const val GIVE_UP_BUTTON = "Give Up"
    const val CONFIRM_NEW_FIELD_TITLE = "Start a new field?"
    const val CONFIRM_NEW_FIELD_MESSAGE = "Your current field will be discarded."
    const val CONFIRM_GIVE_UP_TITLE = "Give up this field?"
    const val CONFIRM_GIVE_UP_MESSAGE = "This counts as a loss."
    const val HINT_DIG_MODE = "Tap to open, long press to flag"
    const val HINT_FLAG_MODE = "First tap opens; tap to flag, long press to open"
    const val BOOM_TITLE = "Boom!"
    const val CLEARED_TITLE = "Field Cleared!"
    const val GAME_TIME_LABEL = "Time"
    const val PLAY_AGAIN_BUTTON = "Play Again"
    const val VIEW_BOARD_BUTTON = "View Board"
    const val SHOW_RESULT_BUTTON = "Show Result"
    const val GAME_CENTER_ICON_DESC = "Badges"
    const val GAME_CENTER_TITLE = "Game Center"
    const val FIRST_CELL_COVERED = "Row 1, column 1, Covered"
    const val CELL_DESC_PREFIX = "Row "
    const val COVERED_SUFFIX = ", Covered"
    const val FLAGGED_SUFFIX = ", Flagged"
    const val EMPTY_SUFFIX = ", Empty"
    const val ELAPSED_PREFIX = "Elapsed time:"
    private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

    private val CELL_PATTERN: Pattern = Pattern.compile("^Row (\\d+), column (\\d+), (.+)$")
    private val COUNT_PATTERN: Pattern = Pattern.compile("^(\\d+) mines? nearby$")

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    data class Session(
        val device: UiDevice,
        val targetContext: Context,
        val packageName: String,
    )

    data class ParsedCell(
        val row: Int,
        val col: Int,
        val state: String,
        val node: UiObject2,
    ) {
        val positionPrefix: String get() = "Row $row, column $col"
        val isCovered: Boolean get() = state == "Covered"
        val isFlagged: Boolean get() = state == "Flagged"
        val adjacentMines: Int?
            get() {
                val m = COUNT_PATTERN.matcher(state)
                return if (m.matches()) m.group(1)?.toInt() else null
            }
    }

    fun clearPersistedState(context: Context) {
        context.getSharedPreferences(MinesweeperStatsRepository.PREFS_NAME, Context.MODE_PRIVATE).edit(commit = true) {
            clear()
        }
        context.getSharedPreferences(InProgressField.PREFS_NAME, Context.MODE_PRIVATE).edit(commit = true) {
            clear()
        }
    }

    fun launchFresh(clearState: Boolean = true): Session {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName

        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        if (clearState) {
            clearPersistedState(targetContext)
        }

        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)

        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "minesweeper home never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(NEW_GAME_BUTTON)), CONTENT_TIMEOUT_MS),
        )
        return Session(device = device, targetContext = targetContext, packageName = packageName)
    }

    fun openConfigDialog(device: UiDevice) {
        val newGame = device.wait(Until.findObject(By.text(NEW_GAME_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("New Game button never appeared on home", newGame)
        newGame!!.click()
        assertNotNull(
            "New Field config dialog never appeared",
            device.wait(Until.findObject(By.text(NEW_FIELD_TITLE)), CONTENT_TIMEOUT_MS),
        )
    }

    /**
     * Selects a field size segment in the open New Field dialog.
     *
     * Both Field size and Mines have a "Medium" option; sorting matches by vertical position
     * selects the upper (Field size) segment deterministically.
     */
    fun selectDialogSize(
        device: UiDevice,
        sizeLabel: String,
    ) {
        val matches = findAllTextsInDialog(device, NEW_FIELD_TITLE, sizeLabel)
        val target =
            matches.minByOrNull { it.visibleBounds.top }
                ?: throw AssertionError("size segment '$sizeLabel' not found inside $NEW_FIELD_TITLE dialog")
        target.click()
    }

    /**
     * Selects a mine-density segment in the open New Field dialog.
     *
     * Both Field size and Mines have a "Medium" option; sorting matches by vertical position
     * selects the lower (Mines) segment deterministically.
     */
    fun selectDialogDifficulty(
        device: UiDevice,
        difficultyLabel: String,
    ) {
        val matches = findAllTextsInDialog(device, NEW_FIELD_TITLE, difficultyLabel)
        val target =
            matches.maxByOrNull { it.visibleBounds.top }
                ?: throw AssertionError(
                    "difficulty segment '$difficultyLabel' not found inside $NEW_FIELD_TITLE dialog",
                )
        target.click()
    }

    fun startFieldFromHome(
        device: UiDevice,
        sizeLabel: String,
        difficultyLabel: String,
    ) {
        openConfigDialog(device)
        selectDialogSize(device, sizeLabel)
        selectDialogDifficulty(device, difficultyLabel)
        clickDialogButton(device, NEW_FIELD_TITLE, NEW_GAME_BUTTON)
        assertNotNull(
            "board never appeared after starting $sizeLabel/$difficultyLabel",
            device.wait(Until.findObject(By.text(DIG_BUTTON)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "first covered cell never appeared on $sizeLabel/$difficultyLabel board",
            device.wait(Until.findObject(By.desc(FIRST_CELL_COVERED)), CONTENT_TIMEOUT_MS),
        )
    }

    fun clickDialogButton(
        device: UiDevice,
        dialogTitle: String,
        buttonText: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val matches = findAllTextsInDialog(device, dialogTitle, buttonText, timeoutMs)
        val target =
            matches.lastOrNull()
                ?: throw AssertionError("button '$buttonText' not found inside '$dialogTitle' dialog")
        target.click()
    }

    fun findAllTextsInDialog(
        device: UiDevice,
        dialogTitle: String,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): List<UiObject2> {
        val title = device.wait(Until.findObject(By.text(dialogTitle)), timeoutMs)
        assertNotNull("dialog '$dialogTitle' never appeared", title)
        var root = title!!
        repeat(DIALOG_PARENT_DEPTH) {
            val parent = root.parent ?: return@repeat
            root = parent
            val found = collectTextsInTree(root, text)
            if (found.isNotEmpty() && !(text == SIZE_MEDIUM && found.size < 2 && dialogTitle == NEW_FIELD_TITLE)) {
                // Keep climbing once more if looking for Medium in New Field so both rows are captured.
                return found
            }
        }
        return collectTextsInTree(root, text)
    }

    private fun collectTextsInTree(
        root: UiObject2,
        text: String,
    ): List<UiObject2> {
        val results = mutableListOf<UiObject2>()
        val queue = ArrayDeque<UiObject2>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.text == text) results.add(node)
            queue.addAll(node.children)
        }
        return results
    }

    fun clearCache() {
        runCatching { InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache() }
    }

    fun waitObject(
        device: UiDevice,
        selector: androidx.test.uiautomator.BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            clearCache()
            device.findObject(selector)?.let { return it }
            Thread.sleep(POLL_MS)
        }
        clearCache()
        return device.findObject(selector)
    }

    fun parseCells(device: UiDevice): List<ParsedCell> {
        clearCache()
        return device.findObjects(By.descStartsWith(CELL_DESC_PREFIX)).mapNotNull { node ->
            val desc = node.contentDescription ?: return@mapNotNull null
            val matcher = CELL_PATTERN.matcher(desc)
            if (!matcher.matches()) return@mapNotNull null
            ParsedCell(
                row = matcher.group(1)!!.toInt(),
                col = matcher.group(2)!!.toInt(),
                state = matcher.group(3)!!,
                node = node,
            )
        }
    }

    fun coveredCount(device: UiDevice): Int {
        clearCache()
        return device.findObjects(By.descContains(COVERED_SUFFIX)).size
    }

    fun cellByPosition(
        device: UiDevice,
        row: Int,
        col: Int,
    ): UiObject2? {
        clearCache()
        return device.findObject(By.descStartsWith("Row $row, column $col, "))
    }

    fun elapsedTimeDescription(device: UiDevice): String? {
        clearCache()
        return device.findObject(By.descStartsWith(ELAPSED_PREFIX))?.contentDescription
    }

    fun isResultOverlayVisible(device: UiDevice): Boolean {
        clearCache()
        return device.findObject(By.text(BOOM_TITLE)) != null || device.findObject(By.text(CLEARED_TITLE)) != null
    }

    fun pollUntil(
        timeoutMs: Long,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            clearCache()
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        clearCache()
        return condition()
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
                // Not a headlessly grantable permission.
            } catch (ignored: IOException) {
                // Shell pipe failed; content assertions below report any gate.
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
}
