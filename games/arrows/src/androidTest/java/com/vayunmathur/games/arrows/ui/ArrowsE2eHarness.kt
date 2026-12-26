package com.vayunmathur.games.arrows.ui

import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.games.arrows.MainActivity
import com.vayunmathur.games.arrows.data.ArrowPiece
import com.vayunmathur.games.arrows.data.ArrowsDataStore
import com.vayunmathur.games.arrows.data.ArrowsGameState
import com.vayunmathur.games.arrows.data.ArrowsPuzzle
import com.vayunmathur.games.arrows.data.DAILY_ARROWS
import com.vayunmathur.games.arrows.data.DAILY_BOARD
import com.vayunmathur.games.arrows.data.DAILY_MIRRORS
import com.vayunmathur.games.arrows.data.Direction
import com.vayunmathur.games.arrows.data.GameMode
import com.vayunmathur.games.arrows.data.STARTING_HEARTS
import com.vayunmathur.games.arrows.data.arrowCountForLevel
import com.vayunmathur.games.arrows.data.boardSizeForLevel
import com.vayunmathur.games.arrows.data.mirrorCountForLevel
import com.vayunmathur.games.arrows.domain.ArrowsAnalysis
import com.vayunmathur.games.arrows.domain.ArrowsGenerator
import com.vayunmathur.games.arrows.domain.ArrowsRules
import com.vayunmathur.games.arrows.platform.ArrowsViewModel
import com.vayunmathur.library.util.DailyChallengeStore
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.work.DailyPuzzleReminder
import com.vayunmathur.library.work.DailyReminderSettings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException

/**
 * Shared UIAutomator harness for `:games:arrows` instrumented E2E tests.
 *
 * Uses [UiDevice] polling rather than Compose Espresso rules because Espresso idle-sync reflects
 * on hidden `InputManager` APIs absent on current Android releases. Deterministically mirrors
 * [ArrowsViewModel]'s seeded puzzle generation so tests can target exact clearable and blocked
 * arrows by their TalkBack content descriptions.
 */
internal object ArrowsE2eHarness {
    const val CONTENT_TIMEOUT_MS = 15_000L
    const val GATE_TIMEOUT_MS = 5_000L
    const val EFFECT_TIMEOUT_MS = 10_000L
    const val SHORT_TIMEOUT_MS = 2_000L
    private const val POLL_MS = 150L
    private const val DAILY_SEED_OFFSET = 1_300_000_000L
    private const val MAX_ACHIEVEMENT_BANNERS = 5

    const val MODE_LEVELS_LABEL = "Levels"
    const val MODE_DAILY_LABEL = "Daily"
    const val LEVEL_TITLE_PREFIX = "Level "
    const val RESTART_BUTTON = "Restart"
    const val RESTART_CONFIRM_TITLE = "Restart this board?"
    const val RESTART_CONFIRM_MESSAGE = "Your progress on this board will be lost."
    const val CANCEL_BUTTON = "Cancel"
    const val NEXT_LEVEL_BUTTON = "Next Level"
    const val TRY_AGAIN_BUTTON = "Try Again"
    const val BOARD_CLEARED = "Board Cleared!"
    const val OUT_OF_HEARTS = "Out of hearts!"
    const val DAILY_COME_BACK_TOMORROW = "Come back tomorrow for a new board."
    const val HOW_TO_PLAY = "Tap an arrow to send it off the board"
    const val REDIRECTOR_HINT = "Redirectors turn passing arrows."
    const val GOT_IT_BUTTON = "Got it"
    const val HEART_HINT_PREFIX = "Blocked — lose"
    const val ARROW_DESC_PREFIX = "Arrow pointing"
    const val REDIRECTOR_DESC = "Redirector"
    const val HEARTS_DESC_FRAGMENT = "heart"
    const val SETTINGS_DESC = "Settings"
    const val BADGES_DESC = "Badges"
    const val BACK_DESC = "Back"
    const val SETTINGS_TITLE = "Settings"
    const val GAME_CENTER_TITLE = "Game Center"
    const val SHOW_ROUTES_LABEL = "Show blocked routes"
    const val SHOW_ROUTES_DESC = "Trace a blocked arrow's path."
    const val REMINDERS_SECTION = "Reminders"
    const val DAILY_REMINDER_LABEL = "Daily puzzle reminder"
    const val DAILY_REMINDER_HINT = "Remind if you haven't played today"
    const val REMINDER_TIME_LABEL = "Reminder time"
    const val DEFAULT_REMINDER_TIME = "20:00"
    const val SAVE_BUTTON = "Save"
    const val ACHIEVEMENT_UNLOCKED_TITLE = "Achievement Unlocked!"
    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    private val ACHIEVEMENT_IDS =
        listOf(
            "first_board",
            "flawless",
            "first_block",
            "through_the_looking_glass",
            "first_daily",
            "boards_10",
            "boards_50",
            "daily_streak_7",
            "daily_streak_30",
        )

    fun resetAppState(targetContext: Context) {
        runBlocking {
            val dataStore = ArrowsDataStore(targetContext)
            dataStore.clearAll()
            dataStore.setGameMode(GameMode.CASUAL)
            dataStore.saveLevel(1)
            dataStore.resetBoard(daily = true)
            dataStore.setShowRoutes(true)

            val reminder = DailyReminderSettings(targetContext, ArrowsViewModel.DAILY_KEY_PREFIX)
            reminder.setEnabled(false)
            reminder.setMinutesOfDay(DailyPuzzleReminder.DEFAULT_MINUTES_OF_DAY)

            val prefix = ArrowsViewModel.DAILY_KEY_PREFIX
            val keysToClear =
                buildList {
                    add("${prefix}_last_completed_day")
                    add("${prefix}_current_streak")
                    add("${prefix}_best_streak")
                    add("achievements_unlocked")
                    for (id in ACHIEVEMENT_IDS) {
                        add("achievement_progress_$id")
                    }
                }
            DataStoreUtils.getInstance(targetContext).removeKeys(keysToClear)
        }
    }

    fun seedCasualLevel(
        targetContext: Context,
        level: Int,
    ) {
        runBlocking {
            val dataStore = ArrowsDataStore(targetContext)
            dataStore.setGameMode(GameMode.CASUAL)
            dataStore.saveLevel(level)
        }
    }

    fun launchMain(
        device: UiDevice,
        targetContext: Context,
        uiAutomation: UiAutomation,
        resetState: Boolean = true,
        expectTitlePrefix: String = LEVEL_TITLE_PREFIX,
    ): String {
        val packageName = targetContext.packageName
        grantAllRequestedPermissions(uiAutomation, targetContext.packageManager, packageName)
        if (resetState) resetAppState(targetContext)

        val intent =
            requireNotNull(targetContext.packageManager.getLaunchIntentForPackage(packageName)) {
                "no launcher intent for $packageName"
            }
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)

        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "arrows title '$expectTitlePrefix' never appeared; app may have crashed on launch",
            device.wait(Until.findObject(By.textStartsWith(expectTitlePrefix)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "no arrow cells appeared; the board did not finish generating",
            device.wait(Until.findObject(By.descContains(ARROW_DESC_PREFIX)), CONTENT_TIMEOUT_MS),
        )
        return packageName
    }

    fun launchApplicationPreferences(
        device: UiDevice,
        targetContext: Context,
        uiAutomation: UiAutomation,
    ): String {
        val packageName = targetContext.packageName
        grantAllRequestedPermissions(uiAutomation, targetContext.packageManager, packageName)
        resetAppState(targetContext)

        val intent =
            Intent(Intent.ACTION_APPLICATION_PREFERENCES).apply {
                setClass(targetContext, MainActivity::class.java)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        targetContext.startActivity(intent)

        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        return packageName
    }

    fun casualPuzzleFor(level: Int): ArrowsPuzzle {
        val (cols, rows) = boardSizeForLevel(level)
        return requireNotNull(
            ArrowsGenerator.generateSeeded(
                cols = cols,
                rows = rows,
                targetPieces = arrowCountForLevel(level),
                mirrorCount = mirrorCountForLevel(level),
                seed = level.toLong(),
                difficulty = ArrowsAnalysis.difficultyForLevel(level),
            ),
        ) { "failed to generate deterministic casual puzzle for level $level" }
    }

    fun dailyPuzzleFor(targetContext: Context): ArrowsPuzzle {
        val day = DailyChallengeStore(targetContext, ArrowsViewModel.DAILY_KEY_PREFIX).todayEpochDay()
        val (cols, rows) = DAILY_BOARD
        return requireNotNull(
            ArrowsGenerator.generateSeeded(
                cols = cols,
                rows = rows,
                targetPieces = DAILY_ARROWS,
                mirrorCount = DAILY_MIRRORS,
                seed = DAILY_SEED_OFFSET + day,
            ),
        ) { "failed to generate deterministic daily puzzle for day $day" }
    }

    fun freshState(
        puzzle: ArrowsPuzzle,
        level: Int = 1,
        mode: GameMode = GameMode.CASUAL,
    ): ArrowsGameState =
        ArrowsGameState(
            puzzle = puzzle,
            removed = emptySet(),
            hearts = STARTING_HEARTS,
            level = level,
            mode = mode,
        )

    fun arrowDescription(
        piece: ArrowPiece,
        cols: Int,
    ): String {
        val dir =
            when (piece.direction) {
                Direction.UP -> "up"
                Direction.DOWN -> "down"
                Direction.LEFT -> "left"
                Direction.RIGHT -> "right"
            }
        val row = piece.head / cols + 1
        val col = piece.head % cols + 1
        return "Arrow pointing $dir at row $row, column $col"
    }

    fun arrowDescriptions(device: UiDevice): List<String> =
        device.findObjects(By.descContains(ARROW_DESC_PREFIX)).mapNotNull {
            try {
                it.contentDescription
            } catch (_: StaleObjectException) {
                null
            }
        }

    fun redirectorCount(device: UiDevice): Int = device.findObjects(By.desc(REDIRECTOR_DESC)).size

    fun heartsDescription(device: UiDevice): String? =
        try {
            device.findObject(By.descContains(HEARTS_DESC_FRAGMENT))?.contentDescription
        } catch (_: StaleObjectException) {
            null
        }

    fun dismissAchievementBanners(device: UiDevice) {
        repeat(MAX_ACHIEVEMENT_BANNERS) {
            val banner = device.findObject(By.textContains(ACHIEVEMENT_UNLOCKED_TITLE)) ?: return
            try {
                banner.click()
            } catch (_: StaleObjectException) {
                // Banner exited on its own between find and click.
            }
            waitUntil(SHORT_TIMEOUT_MS) {
                device.findObject(By.textContains(ACHIEVEMENT_UNLOCKED_TITLE)) == null
            }
        }
    }

    fun openModeChooser(
        device: UiDevice,
        currentTitlePrefix: String,
    ) {
        val deadline = System.currentTimeMillis() + CONTENT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            dismissAchievementBanners(device)
            if (device.findObject(By.text(MODE_LEVELS_LABEL)) != null) return
            val chooser = device.wait(Until.findObject(By.textStartsWith(currentTitlePrefix)), SHORT_TIMEOUT_MS)
            if (chooser != null) {
                try {
                    chooser.click()
                } catch (_: StaleObjectException) {
                    continue
                }
                if (waitUntil(SHORT_TIMEOUT_MS) {
                        device.findObject(By.text(MODE_LEVELS_LABEL)) != null ||
                            device.findObject(By.textContains(ACHIEVEMENT_UNLOCKED_TITLE)) != null
                    } &&
                    device.findObject(By.text(MODE_LEVELS_LABEL)) != null
                ) {
                    return
                }
            }
        }
        assertNotNull(
            "mode menu never opened",
            device.wait(Until.findObject(By.text(MODE_LEVELS_LABEL)), SHORT_TIMEOUT_MS),
        )
    }

    fun selectMode(
        device: UiDevice,
        currentTitlePrefix: String,
        targetMenuLabel: String,
    ) {
        openModeChooser(device, currentTitlePrefix)
        val option =
            requireNotNull(device.wait(Until.findObject(By.text(targetMenuLabel)), CONTENT_TIMEOUT_MS)) {
                "mode option '$targetMenuLabel' never appeared in menu"
            }
        option.click()
    }

    fun clickTopBarAction(
        device: UiDevice,
        contentDesc: String,
        expected: BySelector? = null,
    ) {
        val clickableAction = By.clickable(true).hasDescendant(By.desc(contentDesc))
        if (expected == null) {
            dismissAchievementBanners(device)
            val node =
                device.wait(Until.findObject(clickableAction), CONTENT_TIMEOUT_MS)
                    ?: device.wait(Until.findObject(By.desc(contentDesc)), CONTENT_TIMEOUT_MS)
            requireNotNull(node) { "top-bar action '$contentDesc' never appeared" }.click()
            return
        }
        val deadline = System.currentTimeMillis() + CONTENT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            dismissAchievementBanners(device)
            if (device.findObject(expected) != null) return
            val node =
                device.wait(Until.findObject(clickableAction), SHORT_TIMEOUT_MS)
                    ?: device.findObject(By.desc(contentDesc))
            if (node != null) {
                try {
                    node.click()
                } catch (_: StaleObjectException) {
                    continue
                }
                waitUntil(SHORT_TIMEOUT_MS) {
                    device.findObject(expected) != null ||
                        device.findObject(By.textContains(ACHIEVEMENT_UNLOCKED_TITLE)) != null
                }
                if (device.findObject(expected) != null) return
            }
        }
    }

    fun findSwitchRow(
        device: UiDevice,
        title: String,
    ): UiObject2 {
        val found =
            device.wait(Until.findObject(By.checkable(true).textContains(title)), CONTENT_TIMEOUT_MS)
                ?: device.findObject(By.checkable(true).hasDescendant(By.textContains(title)))
                ?: device.findObject(By.textContains(title))?.let { textNode ->
                    if (textNode.isCheckable) textNode else textNode.parent?.takeIf { it.isCheckable } ?: textNode
                }
        return requireNotNull(found) { "switch row '$title' never appeared" }
    }

    fun tapArrowAndWaitCleared(
        device: UiDevice,
        piece: ArrowPiece,
        cols: Int,
    ) {
        val desc = arrowDescription(piece, cols)
        dismissAchievementBanners(device)
        val arrow =
            requireNotNull(device.wait(Until.findObject(By.desc(desc)), CONTENT_TIMEOUT_MS)) {
                "expected arrow '$desc' not found on board; visible=${arrowDescriptions(device)}"
            }
        arrow.click()
        val removed =
            waitUntil(EFFECT_TIMEOUT_MS) {
                device.findObject(By.desc(desc)) == null
            }
        assertTrue("tapping clearable arrow '$desc' did not remove it from the board", removed)
    }

    fun tapBlockedArrowAndWaitHeartLoss(
        device: UiDevice,
        piece: ArrowPiece,
        cols: Int,
        expectedHeartsDesc: String,
    ) {
        val desc = arrowDescription(piece, cols)
        val deadline = System.currentTimeMillis() + EFFECT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            dismissAchievementBanners(device)
            if (heartsDescription(device) == expectedHeartsDesc) return
            device.findObject(By.desc(desc))?.click()
            if (waitUntil(1_200L) { heartsDescription(device) == expectedHeartsDesc }) return
        }
        assertTrue(
            "tapping blocked arrow '$desc' did not reach '$expectedHeartsDesc'; " +
                "hearts=${heartsDescription(device)}",
            heartsDescription(device) == expectedHeartsDesc,
        )
    }

    fun solveBoard(
        device: UiDevice,
        puzzle: ArrowsPuzzle,
    ) {
        val order = requireNotNull(ArrowsRules.solve(puzzle)) { "puzzle is not solvable" }
        val byId = puzzle.pieces.associateBy { it.id }
        for (id in order) {
            val piece = requireNotNull(byId[id]) { "missing piece $id" }
            tapArrowAndWaitCleared(device, piece, puzzle.cols)
        }
    }

    fun findTextOrScroll(
        device: UiDevice,
        text: String,
        maxScrolls: Int = 4,
    ): UiObject2? {
        device.wait(Until.findObject(By.text(text)), SHORT_TIMEOUT_MS)?.let { return it }
        val w = device.displayWidth
        val h = device.displayHeight
        repeat(maxScrolls) {
            device.swipe(w / 2, (h * 3) / 4, w / 2, h / 4, 15)
            device.wait(Until.findObject(By.text(text)), SHORT_TIMEOUT_MS)?.let { return it }
        }
        return null
    }

    fun waitUntil(
        timeoutMs: Long,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val matched =
                try {
                    condition()
                } catch (_: StaleObjectException) {
                    false
                }
            if (matched) return true
            Thread.sleep(POLL_MS)
        }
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
            } catch (ignored: SecurityException) {
                // Not a headlessly grantable permission: nothing to do.
            } catch (ignored: IOException) {
                // Shell pipe failed: content assertions report any unmet gate.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
                // Appop missing on this release: gate assertion reports it.
            } catch (ignored: IOException) {
                // Shell pipe failed: gate assertion reports it.
            }
        }
    }
}
