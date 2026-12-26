package com.vayunmathur.games.wordmaker.ui

import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Point
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.games.wordmaker.data.Difficulty
import com.vayunmathur.games.wordmaker.data.GameMode
import com.vayunmathur.games.wordmaker.data.LevelDataStore
import com.vayunmathur.games.wordmaker.data.WheelSpacing
import com.vayunmathur.games.wordmaker.platform.WordMakerViewModel
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException

/**
 * Shared deterministic E2E harness for Word Maker instrumentation tests.
 *
 * Uses UiDevice + AccessibilityNodeInfo polling (never Espresso/ComposeTestRule,
 * whose idle-sync reflects on hidden InputManager APIs absent on current Android releases).
 */
internal object WordMakerE2eHarness {
    const val CONTENT_TIMEOUT_MS = 15_000L
    const val SHORT_TIMEOUT_MS = 5_000L
    const val GATE_TIMEOUT_MS = 5_000L
    const val POLL_MS = 250L
    const val SWIPE_SEGMENT_STEPS = 24

    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
    const val SHUFFLE_DESC = "Shuffle"
    const val HINT_DESC = "Hint"
    const val BONUS_WORDS_DESC = "Bonus Words"
    const val SUBMIT_DESC = "Submit"
    const val BACKSPACE_DESC = "Backspace"
    const val SETTINGS_DESC = "Settings"
    const val BADGES_DESC = "Badges"
    const val BACK_DESC = "Back"
    const val LETTER_PREFIX = "Letter "
    const val LETTER_SELECTED_STATE = "Selected"

    const val LEVEL_1_TITLE = "Level 1"
    const val LEVEL_2_TITLE = "Level 2"
    const val MODE_CASUAL = "Casual"
    const val MODE_COMPETITIVE = "Competitive"
    const val MODE_DAILY = "Daily"

    const val DIFFICULTY_HEADING = "Difficulty"
    const val DIFFICULTY_EASY = "Easy"
    const val DIFFICULTY_MEDIUM = "Medium"
    const val DIFFICULTY_HARD = "Hard"
    const val START_BUTTON = "Start"
    const val NEXT_LEVEL_BUTTON = "Next Level"
    const val SCORE_PREFIX = "Score:"

    const val DAILY_CHALLENGE_TITLE = "Daily Challenge"
    const val GAME_CENTER_TITLE = "Game Center"
    const val SETTINGS_TITLE = "Settings"

    const val HINT_DIALOG_TITLE = "Use a hint?"
    const val YES_BUTTON = "Yes"
    const val NO_BUTTON = "No"
    const val CLOSE_BUTTON = "Close"
    const val SAVE_BUTTON = "Save"
    const val CANCEL_BUTTON = "Cancel"
    const val ACHIEVEMENT_UNLOCKED_TITLE = "Achievement Unlocked!"

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    private val ACHIEVEMENT_IDS =
        listOf(
            "level_1_done",
            "manual_levels_done",
            "bonus_hunter",
            "level_50",
            "level_100",
            "level_500",
            "long_word",
            "first_daily",
            "daily_streak_7",
            "daily_streak_30",
        )

    /** Resets persisted Word Maker state in-process so every test starts cleanly on Casual Level 1. */
    fun resetAppState(context: Context) {
        runBlocking {
            val levelStore = LevelDataStore(context)
            levelStore.saveLevel(1)
            levelStore.setGameMode(GameMode.CASUAL)
            levelStore.setDifficulty(Difficulty.MEDIUM)
            levelStore.setTapToSpell(false)
            levelStore.setWheelSpacing(WheelSpacing.DEFAULT)
            levelStore.addToCompetitiveScore(-1_000_000)
            levelStore.ensureDailyDay(LevelDataStore.NO_DAY)

            val defaultStore = DataStoreUtils.getInstance(context)
            val prefix = WordMakerViewModel.DAILY_KEY_PREFIX
            val keysToClear =
                buildList {
                    add("${prefix}_last_completed_day")
                    add("${prefix}_current_streak")
                    add("${prefix}_best_streak")
                    add("${prefix}_reminder_enabled")
                    add("${prefix}_reminder_minutes")
                    add("achievements_unlocked")
                    for (id in ACHIEVEMENT_IDS) {
                        add("achievement_progress_$id")
                    }
                }
            defaultStore.removeKeys(keysToClear)
        }
    }

    /** Resets persisted state, grants permissions, launches MainActivity, and waits for Casual Level 1. */
    fun launchFreshOnLevel1(): E2eSession {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName

        resetAppState(targetContext)
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        startMainActivity(targetContext, packageName)
        assertNoPermissionGate(device)
        waitForCasualLevel1(device)
        return E2eSession(instrumentation, device, targetContext, packageName)
    }

    /** Relaunches MainActivity without clearing DataStore to verify persisted state. */
    fun relaunchPreservingState(session: E2eSession) {
        startMainActivity(session.targetContext, session.packageName)
        assertNoPermissionGate(session.device)
    }

    fun startMainActivity(
        targetContext: Context,
        packageName: String,
    ) {
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
    }

    fun assertNoPermissionGate(device: UiDevice) {
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
    }

    fun waitForCasualLevel1(device: UiDevice) {
        assertNotNull(
            "wordmaker board never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.desc(SHUFFLE_DESC)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Level 1 header never appeared",
            device.wait(Until.findObject(By.text(LEVEL_1_TITLE)), CONTENT_TIMEOUT_MS),
        )
        for (letter in listOf("A", "C", "T")) {
            assertNotNull(
                "wheel tile Letter $letter never appeared on Level 1",
                device.wait(Until.findObject(By.desc("$LETTER_PREFIX$letter")), CONTENT_TIMEOUT_MS),
            )
        }
    }

    /** Swipes continuously through the live wheel tile centres spelling [word]. */
    fun swipeWord(
        device: UiDevice,
        word: String,
    ) {
        val usedByChar = mutableMapOf<Char, Int>()
        val points =
            word.map { ch ->
                val desc = "$LETTER_PREFIX$ch"
                assertNotNull(
                    "wheel tile $desc not found before swiping $word",
                    device.wait(Until.findObject(By.desc(desc)), CONTENT_TIMEOUT_MS),
                )
                val matches = device.findObjects(By.desc(desc))
                val idx = usedByChar.getOrDefault(ch, 0)
                usedByChar[ch] = idx + 1
                assertTrue("not enough $desc tiles for $word", idx < matches.size)
                val bounds = matches[idx].visibleBounds
                Point(bounds.centerX(), bounds.centerY())
            }
        device.swipe(points.toTypedArray(), SWIPE_SEGMENT_STEPS)
    }

    /** Taps each letter of [word] in Tap-to-Spell mode and taps Submit. */
    fun tapWordAndSubmit(
        device: UiDevice,
        word: String,
    ) {
        val usedByChar = mutableMapOf<Char, Int>()
        for (ch in word) {
            val desc = "$LETTER_PREFIX$ch"
            assertNotNull(
                "wheel tile $desc not found before tapping $word",
                device.wait(Until.findObject(By.desc(desc)), CONTENT_TIMEOUT_MS),
            )
            val matches = device.findObjects(By.desc(desc))
            val idx = usedByChar.getOrDefault(ch, 0)
            usedByChar[ch] = idx + 1
            assertTrue("not enough $desc tiles for $word", idx < matches.size)
            matches[idx].click()
        }
        val submit = device.wait(Until.findObject(By.desc(SUBMIT_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("Submit button never appeared in Tap-to-Spell mode", submit)
        submit!!.click()
    }

    /** Opens the top-bar mode chooser matching [currentLabel] (exact or prefix) and picks [targetMode]. */
    fun selectMode(
        device: UiDevice,
        currentLabel: String,
        targetMode: String,
        prefixMatch: Boolean = false,
    ) {
        val selector = if (prefixMatch) By.textStartsWith(currentLabel) else By.text(currentLabel)
        val chooser = device.wait(Until.findObject(selector), CONTENT_TIMEOUT_MS)
        assertNotNull("mode chooser '$currentLabel' never appeared", chooser)
        chooser!!.click()
        val option = device.wait(Until.findObject(By.text(targetMode)), CONTENT_TIMEOUT_MS)
        assertNotNull("mode option '$targetMode' never appeared in chooser menu", option)
        option!!.click()
    }

    /** Dismisses an Achievement Unlocked toast if currently overlaid at the top of the screen. */
    fun dismissAchievementToastIfShown(device: UiDevice) {
        val toast = device.findObject(By.text(ACHIEVEMENT_UNLOCKED_TITLE))
        if (toast != null) {
            toast.click()
            pollUntil(SHORT_TIMEOUT_MS) { device.findObject(By.text(ACHIEVEMENT_UNLOCKED_TITLE)) == null }
        }
    }

    /** Counts filled crossword board cells for [letters], excluding letter-wheel tiles. */
    fun filledBoardCellCount(
        device: UiDevice,
        letters: List<String>,
    ): Int {
        clearA11yCache()
        return letters.sumOf { letter ->
            device.findObjects(By.text(letter)).count { !isWheelTileText(it) }
        }
    }

    /** Finds a filled clickable crossword board cell showing [letter] (not a wheel tile). */
    fun findClickableBoardCell(
        device: UiDevice,
        letter: String,
    ): UiObject2? {
        clearA11yCache()
        return device.findObjects(By.text(letter)).firstNotNullOfOrNull { node ->
            when {
                isWheelTileText(node) -> null
                node.isClickable -> node
                else -> node.parent?.takeIf { it.isClickable }
            }
        }
    }

    private fun isWheelTileText(node: UiObject2): Boolean =
        node.contentDescription?.startsWith(LETTER_PREFIX) == true ||
            node.parent?.contentDescription?.startsWith(LETTER_PREFIX) == true

    /**
     * Checks enabled state on a Material3 button/icon-button control, walking up to its
     * clickable container (which carries `enabled=false` while inner icon/text nodes stay enabled).
     */
    fun isControlEnabled(node: UiObject2?): Boolean {
        var cur = node ?: return false
        repeat(4) {
            if (!cur.isEnabled) return false
            if (cur.isClickable) return true
            cur = cur.parent ?: return true
        }
        return true
    }

    /** Captures current centre coordinates of wheel tiles for [letters]. */
    fun wheelTileCenters(
        device: UiDevice,
        letters: List<String>,
    ): Map<String, Point> =
        letters.associateWith { letter ->
            val tile = device.wait(Until.findObject(By.desc("$LETTER_PREFIX$letter")), CONTENT_TIMEOUT_MS)
            assertNotNull("wheel tile Letter $letter missing", tile)
            val bounds = tile!!.visibleBounds
            Point(bounds.centerX(), bounds.centerY())
        }

    /** Checks whether any AccessibilityNodeInfo in the active window has exact [contentDescription]. */
    fun hasContentDescription(
        instrumentation: Instrumentation,
        exact: String,
    ): Boolean = findA11yNode(instrumentation) { it.contentDescription?.toString() == exact } != null

    /** Checks whether any AccessibilityNodeInfo has a contentDescription containing [substring]. */
    fun hasContentDescriptionContaining(
        instrumentation: Instrumentation,
        substring: String,
    ): Boolean =
        findA11yNode(instrumentation) { node ->
            node.contentDescription?.toString()?.contains(substring) == true
        } != null

    /** Reads the TalkBack stateDescription for the node with exact [contentDesc] or its container. */
    fun stateDescriptionOf(
        instrumentation: Instrumentation,
        contentDesc: String,
    ): String? {
        var cur =
            findA11yNode(instrumentation) { node ->
                node.contentDescription?.toString() == contentDesc
            } ?: return null
        repeat(4) {
            val state = cur.stateDescription?.toString()
            if (state != null) return state
            cur = cur.parent ?: return null
        }
        return null
    }

    /** Reads the checked state of a SettingsSwitchRow identified by its visible [rowTitle]. */
    fun isSwitchChecked(
        instrumentation: Instrumentation,
        rowTitle: String,
    ): Boolean? {
        val node = findA11yNode(instrumentation) { it.text?.toString() == rowTitle } ?: return null
        var cursor: AccessibilityNodeInfo? = node
        repeat(4) {
            val current = cursor ?: return null
            if (current.isCheckable) return current.isChecked
            cursor = current.parent
        }
        return null
    }

    private fun findA11yNode(
        instrumentation: Instrumentation,
        predicate: (AccessibilityNodeInfo) -> Boolean,
    ): AccessibilityNodeInfo? {
        clearA11yCache(instrumentation.uiAutomation)
        val root = instrumentation.uiAutomation.rootInActiveWindow ?: return null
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

    fun clearA11yCache(uiAutomation: UiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            uiAutomation.clearCache()
        }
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
                // Shell pipe failed; downstream content assertions report any ungranted gate.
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

internal data class E2eSession(
    val instrumentation: Instrumentation,
    val device: UiDevice,
    val targetContext: Context,
    val packageName: String,
)
