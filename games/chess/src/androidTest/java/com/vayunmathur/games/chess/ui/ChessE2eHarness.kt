package com.vayunmathur.games.chess.ui

import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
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
import com.vayunmathur.games.chess.MainActivity
import com.vayunmathur.games.chess.data.Board
import com.vayunmathur.games.chess.data.LichessTokenStore
import com.vayunmathur.games.chess.data.PieceColor
import com.vayunmathur.games.chess.data.Puzzle
import com.vayunmathur.games.chess.data.PuzzleMove
import com.vayunmathur.games.chess.data.opposite
import com.vayunmathur.games.chess.data.parseUciMove
import com.vayunmathur.games.chess.util.ChessProgressCodec
import com.vayunmathur.games.chess.util.ChessUiState
import com.vayunmathur.games.chess.util.ChessViewModel
import com.vayunmathur.games.chess.util.GameMode
import com.vayunmathur.games.chess.util.PuzzleDifficulty
import com.vayunmathur.games.chess.util.PuzzleProgressCodec
import com.vayunmathur.games.chess.util.PuzzleStatus
import com.vayunmathur.games.chess.util.PuzzleUiState
import com.vayunmathur.games.chess.util.PuzzleViewModel
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException

/**
 * Shared UiAutomator E2E harness for `:games:chess`.
 *
 * Uses UiDevice polling instead of `createComposeRule`: Compose's Espresso idle-sync reflects on
 * hidden `InputManager` APIs absent on current Android releases, crashing on-device Compose-rule
 * tests before line 1.
 */
internal class ChessTestSession(
    val instrumentation: Instrumentation,
    val device: UiDevice,
    val targetContext: Context,
    val packageName: String,
) {
    fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.clearCache()
        }
    }

    private fun waitFind(
        selector: BySelector,
        timeoutMs: Long,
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

    fun waitText(
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitFind(By.text(text), timeoutMs)
        assertNotNull(
            "Expected text '$text' to appear within ${timeoutMs}ms (visible=${visibleTexts()})",
            obj,
        )
        return obj!!
    }

    private fun visibleTexts(): List<String> =
        try {
            clearAccessibilityCache()
            device
                .findObjects(By.pkg(packageName))
                .mapNotNull {
                    try {
                        it.text
                    } catch (_: StaleObjectException) {
                        null
                    }
                }.filter { it.isNotBlank() }
                .take(25)
        } catch (_: StaleObjectException) {
            emptyList()
        }

    fun waitTextContains(
        substring: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitFind(By.textContains(substring), timeoutMs)
        assertNotNull("Expected text containing '$substring' within ${timeoutMs}ms", obj)
        return obj!!
    }

    fun waitDesc(
        desc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitFind(By.desc(desc), timeoutMs)
        assertNotNull("Expected contentDescription '$desc' within ${timeoutMs}ms", obj)
        return obj!!
    }

    fun waitDescContains(
        substring: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitFind(By.descContains(substring), timeoutMs)
        assertNotNull("Expected contentDescription containing '$substring' within ${timeoutMs}ms", obj)
        return obj!!
    }

    fun tapText(
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        waitText(text, timeoutMs).click()
    }

    fun tapDesc(
        desc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        waitDesc(desc, timeoutMs).click()
    }

    fun move(
        fromDesc: String,
        toDesc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        tapDesc(fromDesc, timeoutMs)
        tapDesc(toDesc, timeoutMs)
    }

    fun waitUntil(
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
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

    /**
     * Checks enabled state on [node] and its clickable ancestor container because
     * Material3 Button/IconButton puts `enabled = false` on the outer clickable node.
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

    fun waitGone(
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        assertTrue(
            "Expected node matching $selector to disappear within ${timeoutMs}ms",
            waitUntil(timeoutMs) { device.findObject(selector) == null },
        )
    }

    /** Clicks [buttonText] inside the dialog titled [dialogTitle], avoiding scrim matches. */
    fun clickDialogButton(
        dialogTitle: String,
        buttonText: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val title = waitText(dialogTitle, timeoutMs)
        var node: UiObject2? = title.parent
        repeat(DIALOG_PARENT_DEPTH) {
            val current = node ?: throw AssertionError("Button '$buttonText' not in dialog '$dialogTitle'")
            val match = findTextInSubtree(current, buttonText)
            if (match != null) {
                match.click()
                return
            }
            node = current.parent
        }
        throw AssertionError("Button '$buttonText' not found inside dialog '$dialogTitle'")
    }

    fun scrollUntilText(
        text: String,
        maxSwipes: Int = 10,
    ): UiObject2 {
        val safeTop = device.displayHeight / 6
        val safeBottom = (device.displayHeight * 3) / 4
        clearAccessibilityCache()
        device.findObject(By.text(text))?.takeIf { it.visibleBounds.centerY() in safeTop..safeBottom }?.let {
            return it
        }
        val cx = device.displayWidth / 2
        val startY = (device.displayHeight * 2) / 3
        val endY = device.displayHeight / 3
        repeat(maxSwipes) {
            device.swipe(cx, startY, cx, endY, SCROLL_SWIPE_STEPS)
            SystemClock.sleep(450L)
            val found = waitFind(By.text(text), SHORT_TIMEOUT_MS)
            if (found != null) {
                val cy = found.visibleBounds.centerY()
                if (cy in safeTop..safeBottom) return waitText(text)
                if (cy < safeTop) {
                    device.swipe(cx, endY, cx, startY, SCROLL_SWIPE_STEPS)
                    SystemClock.sleep(450L)
                    return waitText(text)
                }
            }
        }
        return waitText(text)
    }

    fun stateOf(exactDesc: String): String? {
        var node: AccessibilityNodeInfo? = findAccessibilityNode(exactDesc) ?: return null
        while (node != null) {
            node.stateDescription
                ?.toString()
                ?.takeIf { it.isNotEmpty() }
                ?.let { return it }
            if (node.isClickable) return null
            node = node.parent
        }
        return null
    }

    fun isSelected(exactDesc: String): Boolean {
        var node: AccessibilityNodeInfo? = findAccessibilityNode(exactDesc) ?: return false
        while (node != null) {
            if (node.isSelected || (node.isCheckable && node.isChecked)) return true
            if (node.isClickable) return false
            node = node.parent
        }
        return false
    }

    fun startLocalTwoPlayerGame() {
        tapText(NEW_GAME_BUTTON)
        tapText(TWO_PLAYER_LABEL)
        waitDesc("e2, White Pawn")
    }

    fun resumedMainActivity(): MainActivity {
        var found: MainActivity? = null
        assertTrue(
            "MainActivity was not resumed",
            waitUntil(CONTENT_TIMEOUT_MS) {
                instrumentation.runOnMainSync {
                    found =
                        ActivityLifecycleMonitorRegistry
                            .getInstance()
                            .getActivitiesInStage(Stage.RESUMED)
                            .filterIsInstance<MainActivity>()
                            .firstOrNull()
                }
                found != null
            },
        )
        return found!!
    }

    private fun findAccessibilityNode(exactDesc: String): AccessibilityNodeInfo? {
        clearAccessibilityCache()
        val root = instrumentation.uiAutomation.rootInActiveWindow ?: return null
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.contentDescription?.toString() == exactDesc) return node
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun findTextInSubtree(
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

    companion object {
        const val CONTENT_TIMEOUT_MS = 15_000L
        const val SHORT_TIMEOUT_MS = 1_500L
        const val GATE_TIMEOUT_MS = 5_000L
        const val OFFLINE_TAB_LABEL = "Offline Play"
        const val ONLINE_TAB_LABEL = "Online Play"
        const val PUZZLES_TAB_LABEL = "Puzzles"
        const val LEARN_TAB_LABEL = "Learn"
        const val NEW_GAME_BUTTON = "New Game"
        const val TWO_PLAYER_LABEL = "2-Player Local"
        const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private const val POLL_MS = 150L
        private const val DIALOG_PARENT_DEPTH = 8
        private const val SCROLL_SWIPE_STEPS = 40
    }
}

internal object ChessE2eHarness {
    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    private val LEARN_STAGE_COUNTS =
        mapOf(
            "rook" to 6,
            "bishop" to 6,
            "queen" to 5,
            "king" to 3,
            "knight" to 6,
            "pawn" to 8,
            "capture" to 5,
            "protection" to 8,
            "combat" to 5,
            "check1" to 7,
            "outOfCheck" to 7,
            "checkmate1" to 7,
            "setup" to 7,
            "castling" to 9,
            "enpassant" to 4,
            "stalemate" to 5,
            "value" to 5,
            "check2" to 7,
        )

    fun launch(
        clearState: Boolean = true,
        preLaunchSeed: (suspend (Context) -> Unit)? = null,
    ): ChessTestSession {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName

        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        finishExistingActivities(instrumentation)

        runBlocking {
            if (clearState) clearPersistedState(targetContext)
            preLaunchSeed?.invoke(targetContext)
        }

        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)

        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(
                Until.findObject(By.text(ChessTestSession.PERMISSION_GATE_TITLE)),
                ChessTestSession.GATE_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "offline tab never appeared; the app may have crashed on launch",
            device.wait(
                Until.findObject(By.text(ChessTestSession.OFFLINE_TAB_LABEL)),
                ChessTestSession.CONTENT_TIMEOUT_MS,
            ),
        )
        return ChessTestSession(instrumentation, device, targetContext, packageName)
    }

    suspend fun clearPersistedState(context: Context) {
        val store = DataStoreUtils.getInstance(context)
        val keys =
            buildList {
                add(ChessViewModel.IN_PROGRESS_KEY)
                add(PuzzleViewModel.IN_PROGRESS_KEY)
                add("chess_wins_count")
                for ((stageKey, count) in LEARN_STAGE_COUNTS) {
                    for (i in 0 until count) add("learn_${stageKey}_${i}_stars")
                }
            }
        store.removeKeys(keys)
        LichessTokenStore(context).clear()
    }

    /** Seeds a deterministic mid-solve puzzle that [PuzzleViewModel.ensurePuzzle] restores. */
    suspend fun seedPuzzle(
        context: Context,
        startFen: String,
        solutionUcis: List<String>,
        solutionIndex: Int = 1,
        rating: Int = 1050,
        difficulty: PuzzleDifficulty = PuzzleDifficulty.EASY,
    ) {
        val startBoard = Board.fromFen(startFen)
        val solution =
            solutionUcis.map { uci ->
                val (from, to, promo) = requireNotNull(parseUciMove(uci)) { "Invalid UCI: $uci" }
                PuzzleMove(from, to, promo)
            }
        var board = startBoard
        for (move in solution.subList(0, solutionIndex)) {
            check(board.isValidMove(move.from, move.to)) { "Illegal setup move in fixture: $move" }
            board = board.movePiece(move.from, move.to, move.promotion)
        }
        val opponentColor = requireNotNull(startBoard.pieces[solution[0].from.row][solution[0].from.col]?.color)
        val playerColor = opponentColor.opposite
        val state =
            PuzzleUiState(
                puzzle = Puzzle(rating = rating, board = startBoard, solution = solution),
                board = board,
                isBoardFlipped = playerColor == PieceColor.BLACK,
                playerColor = playerColor,
                rating = rating,
                solutionIndex = solutionIndex,
                status = PuzzleStatus.Solving,
                difficulty = difficulty,
            )
        val encoded = PuzzleProgressCodec.encode(state)
        checkNotNull(PuzzleProgressCodec.decode(encoded)) { "Seeded puzzle failed codec round-trip" }
        DataStoreUtils.getInstance(context).setString(PuzzleViewModel.IN_PROGRESS_KEY, encoded)
    }

    /** Seeds a deterministic in-progress local game that [ChessViewModel.restoreInProgress] restores. */
    suspend fun seedLocalGame(
        context: Context,
        uciMoves: List<String>,
        gameMode: GameMode = GameMode.TwoPlayer,
    ) {
        var board = Board.initialState
        var turn = PieceColor.WHITE
        for (uci in uciMoves) {
            val (from, to, promo) = requireNotNull(parseUciMove(uci)) { "Invalid UCI: $uci" }
            check(board.isValidMove(from, to)) { "Illegal move $uci in fixture" }
            board = board.movePiece(from, to, promo)
            turn = turn.opposite
        }
        val isFlipped = gameMode is GameMode.VsAI && gameMode.playerColor == PieceColor.BLACK
        val encoded =
            ChessProgressCodec.encode(
                ChessUiState(board = board, gameMode = gameMode, turn = turn, isBoardFlipped = isFlipped),
            )
        checkNotNull(ChessProgressCodec.decode(encoded)) { "Seeded local game failed codec round-trip" }
        DataStoreUtils.getInstance(context).setString(ChessViewModel.IN_PROGRESS_KEY, encoded)
    }

    private fun finishExistingActivities(instrumentation: Instrumentation) {
        var hadActivity = false
        instrumentation.runOnMainSync {
            val monitor = ActivityLifecycleMonitorRegistry.getInstance()
            val stages = listOf(Stage.RESUMED, Stage.PAUSED, Stage.STOPPED)
            for (stage in stages) {
                for (activity in monitor.getActivitiesInStage(stage)) {
                    hadActivity = true
                    if (!activity.isFinishing) activity.finish()
                }
            }
        }
        if (hadActivity) {
            // Let ON_PAUSE / ViewModel.onCleared cancel pending debounced DataStore writes.
            SystemClock.sleep(400L)
        }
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
