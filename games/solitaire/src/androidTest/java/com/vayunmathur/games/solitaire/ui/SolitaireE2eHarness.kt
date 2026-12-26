package com.vayunmathur.games.solitaire.ui

import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.games.solitaire.data.GameMode
import com.vayunmathur.games.solitaire.data.SolitairePrefs
import com.vayunmathur.games.solitaire.data.SolitaireProgressCodec
import com.vayunmathur.games.solitaire.data.SolitaireStatsRepository
import com.vayunmathur.games.solitaire.data.SolitaireUiState
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException

/** Shared UiDevice launch, seeding, dialog, and polling helpers for Solitaire E2E tests. */
internal object SolitaireE2eHarness {
    const val CONTENT_TIMEOUT_MS = 15_000L
    const val SHORT_TIMEOUT_MS = 5_000L
    const val GATE_TIMEOUT_MS = 5_000L
    const val POLL_MS = 200L
    const val DRAG_STEPS = 24
    private const val DIALOG_PARENT_DEPTH = 10
    private const val CARD_PARENT_DEPTH = 4
    private const val STATS_PREFS_NAME = "solitaire_stats"

    const val APP_TITLE = "Solitaire"
    const val NEW_GAME_BUTTON = "New Game"
    const val CONTINUE_BUTTON = "Continue"
    const val SELECT_MODE_TITLE = "Select Mode"
    const val KLONDIKE_MODE = "Klondike"
    const val SPIDER_MODE = "Spider"
    const val FREECELL_MODE = "FreeCell"
    const val PYRAMID_MODE = "Pyramid"
    const val DRAW_ONE_LABEL = "Draw 1"
    const val DRAW_THREE_LABEL = "Draw 3"
    const val STOCK_PASSES_HEADING = "Stock passes"
    const val PASSES_UNLIMITED_DESC = "Unlimited passes"
    const val PASSES_ONE_DESC = "1 pass"
    const val PASSES_TWO_DESC = "2 passes"
    const val PASSES_THREE_DESC = "3 passes"
    const val EASY_LABEL = "Easy"
    const val MEDIUM_LABEL = "Medium"
    const val HARD_LABEL = "Hard"
    const val ORIGINAL_LABEL = "Original"
    const val RELAXED_LABEL = "Relaxed"
    const val UNDO_BUTTON = "Undo"
    const val GIVE_UP_BUTTON = "Give Up"
    const val CONFIRM_GIVE_UP_TITLE = "Give up this game?"
    const val CONFIRM_GIVE_UP_MESSAGE = "Counts as a loss."
    const val CANCEL_BUTTON = "Cancel"
    const val BACK_BUTTON = "Back"
    const val AUTO_COMPLETE_BUTTON = "Auto Complete"
    const val SKIP_BUTTON = "Skip"
    const val CONGRATULATIONS_TITLE = "Congratulations!"
    const val VIEW_BOARD_BUTTON = "View Board"
    const val SHOW_RESULT_BUTTON = "Show Result"
    const val FOUR_COLOR_DECK_TITLE = "4-color deck"
    const val GAME_CENTER_BADGES_DESC = "Badges"
    const val GAME_CENTER_TITLE = "Game Center"
    const val EMPTY_WASTE_DESC = "Empty waste pile"
    const val EMPTY_STOCK_DESC = "Empty stock"
    const val STOCK_PREFIX = "Stock, "
    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

    private val ACTIVE_STAGES =
        listOf(
            Stage.PRE_ON_CREATE,
            Stage.CREATED,
            Stage.STARTED,
            Stage.RESUMED,
            Stage.PAUSED,
            Stage.STOPPED,
        )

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

    fun launchHome(clearPrefs: Boolean = true): Session {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName

        finishActiveActivities(instrumentation)
        if (clearPrefs) clearAllPrefs(targetContext)
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)

        startMainActivity(targetContext, packageName)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "solitaire home never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(NEW_GAME_BUTTON)), CONTENT_TIMEOUT_MS),
        )
        return Session(device, targetContext, packageName)
    }

    fun launchSeededGame(
        state: SolitaireUiState,
        recordPlayedInStats: Boolean = true,
    ): Session {
        val mode = requireNotNull(state.gameMode) { "seeded state must carry a gameMode" }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName

        finishActiveActivities(instrumentation)
        clearAllPrefs(targetContext)
        seedInProgress(targetContext, state, recordPlayedInStats)
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)

        startMainActivity(targetContext, packageName)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        val continueButton = device.wait(Until.findObject(By.text(CONTINUE_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("Continue button never appeared for seeded $mode game", continueButton)
        continueButton!!.click()
        assertNotNull(
            "$mode board never appeared after tapping Continue",
            device.wait(Until.findObject(By.text(GIVE_UP_BUTTON)), CONTENT_TIMEOUT_MS),
        )
        return Session(device, targetContext, packageName)
    }

    fun clearAllPrefs(context: Context) {
        context
            .getSharedPreferences(SolitairePrefs.SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        context
            .getSharedPreferences(SolitairePrefs.PROGRESS_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        context
            .getSharedPreferences(STATS_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    fun seedInProgress(
        context: Context,
        state: SolitaireUiState,
        recordPlayedInStats: Boolean = true,
    ) {
        val mode = requireNotNull(state.gameMode) { "seeded state must carry a gameMode" }
        val encoded = SolitaireProgressCodec.encode(state)
        assertNotNull(
            "fixture failed SolitaireProgressCodec.decode / SolitaireDeckValidation for $mode",
            SolitaireProgressCodec.decode(encoded, mode),
        )
        val committed =
            context
                .getSharedPreferences(SolitairePrefs.PROGRESS_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(mode.name, encoded)
                .putString(SolitairePrefs.LAST_ACTIVE_MODE_KEY, mode.name)
                .commit()
        assertTrue("failed to commit seeded in-progress snapshot for $mode", committed)
        if (recordPlayedInStats) {
            val variant =
                when (mode) {
                    GameMode.KLONDIKE -> state.klondike?.variant
                    GameMode.SPIDER -> state.spider?.variant
                    GameMode.FREECELL -> state.freeCell?.variant
                    GameMode.PYRAMID -> state.pyramid?.variant
                }.orEmpty()
            SolitaireStatsRepository(context).recordGamePlayed(mode, variant)
        }
    }

    fun openModePicker(device: UiDevice) {
        val newGame = device.wait(Until.findObject(By.text(NEW_GAME_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("New Game button not found on Home", newGame)
        newGame!!.click()
        assertNotNull(
            "Select Mode dialog never appeared",
            device.wait(Until.findObject(By.text(SELECT_MODE_TITLE)), CONTENT_TIMEOUT_MS),
        )
    }

    /**
     * Clicks [buttonText] inside the dialog anchored by [anchorText].
     *
     * Searches every window/node matching [anchorText] so a home stat card behind the dialog scrim
     * can never shadow the dialog subtree.
     */
    fun clickDialogButton(
        device: UiDevice,
        anchorText: String,
        buttonText: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val clicked =
            pollUntil(timeoutMs) {
                val anchors = device.findObjects(By.text(anchorText))
                for (anchor in anchors) {
                    val match = findInAncestors(anchor) { it.text == buttonText }
                    if (match != null) {
                        match.click()
                        return@pollUntil true
                    }
                }
                false
            }
        assertTrue("button '$buttonText' not found inside dialog anchored by '$anchorText'", clicked)
    }

    fun clickDialogDesc(
        device: UiDevice,
        anchorText: String,
        contentDescription: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val clicked =
            pollUntil(timeoutMs) {
                val anchors = device.findObjects(By.text(anchorText))
                for (anchor in anchors) {
                    val match = findInAncestors(anchor) { it.contentDescription == contentDescription }
                    if (match != null) {
                        match.click()
                        return@pollUntil true
                    }
                }
                false
            }
        assertTrue("node desc '$contentDescription' not found inside dialog anchored by '$anchorText'", clicked)
    }

    fun findToggleNode(
        device: UiDevice,
        label: String,
    ): UiObject2? {
        val textNode = device.findObject(By.text(label)) ?: return null
        var current: UiObject2? = textNode
        repeat(CARD_PARENT_DEPTH) {
            val candidate = current ?: return@repeat
            if (candidate.isCheckable) return candidate
            current = candidate.parent
        }
        return textNode
    }

    fun assertModeCardShowsRatio(
        device: UiDevice,
        modeName: String,
        expectedRatio: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val matched =
            pollUntil(timeoutMs) {
                val headers = device.findObjects(By.text(modeName))
                headers.any { header ->
                    var current: UiObject2? = header.parent
                    repeat(CARD_PARENT_DEPTH) {
                        val container = current ?: return@repeat
                        if (findNodeInTree(container) { it.text == expectedRatio } != null) return@any true
                        current = container.parent
                    }
                    false
                }
            }
        assertTrue("Home stat card '$modeName' never displayed ratio '$expectedRatio'", matched)
    }

    fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
        }
    }

    fun waitFind(
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            val found =
                try {
                    device.findObject(selector)
                } catch (_: StaleObjectException) {
                    null
                }
            if (found != null) return found
            SystemClock.sleep(POLL_MS)
        }
        clearAccessibilityCache()
        return try {
            device.findObject(selector)
        } catch (_: StaleObjectException) {
            null
        }
    }

    fun isNodeSelected(node: UiObject2?): Boolean {
        var current: UiObject2? = node ?: return false
        while (current != null) {
            if (current.isSelected || (current.isCheckable && current.isChecked)) return true
            if (current.isClickable) return false
            current = current.parent
        }
        return false
    }

    fun pollUntil(
        timeoutMs: Long,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            val satisfied =
                try {
                    condition()
                } catch (_: StaleObjectException) {
                    false
                }
            if (satisfied) return true
            SystemClock.sleep(POLL_MS)
        }
        clearAccessibilityCache()
        return try {
            condition()
        } catch (_: StaleObjectException) {
            false
        }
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

    private fun finishActiveActivities(instrumentation: android.app.Instrumentation) {
        instrumentation.runOnMainSync {
            val monitor = ActivityLifecycleMonitorRegistry.getInstance()
            ACTIVE_STAGES
                .flatMap { monitor.getActivitiesInStage(it) }
                .forEach { activity -> if (!activity.isFinishing) activity.finish() }
        }
        pollUntil(SHORT_TIMEOUT_MS) {
            var remaining = 0
            instrumentation.runOnMainSync {
                val monitor = ActivityLifecycleMonitorRegistry.getInstance()
                remaining = ACTIVE_STAGES.sumOf { monitor.getActivitiesInStage(it).size }
            }
            remaining == 0
        }
    }

    private fun findInAncestors(
        anchor: UiObject2,
        predicate: (UiObject2) -> Boolean,
    ): UiObject2? {
        var node: UiObject2? = anchor.parent
        repeat(DIALOG_PARENT_DEPTH) {
            val current = node ?: return null
            val match = findNodeInTree(current, predicate)
            if (match != null) return match
            node = current.parent
        }
        return null
    }

    private fun findNodeInTree(
        root: UiObject2,
        predicate: (UiObject2) -> Boolean,
    ): UiObject2? {
        val queue = ArrayDeque<UiObject2>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (predicate(node)) return node
            queue.addAll(node.children)
        }
        return null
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
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
    }
}
