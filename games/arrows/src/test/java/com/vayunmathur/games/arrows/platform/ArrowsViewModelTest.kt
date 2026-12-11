package com.vayunmathur.games.arrows.platform

import android.app.Application
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.vayunmathur.games.arrows.data.ArrowsDataStore
import com.vayunmathur.games.arrows.data.DAILY_ARROWS
import com.vayunmathur.games.arrows.data.DAILY_BOARD
import com.vayunmathur.games.arrows.data.DAILY_MIRRORS
import com.vayunmathur.games.arrows.data.GameMode
import com.vayunmathur.games.arrows.domain.ArrowsGenerator
import com.vayunmathur.games.arrows.domain.ArrowsRules
import com.vayunmathur.library.util.DailyChallengeStore
import com.vayunmathur.testsupport.awaitWithMainIdle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A single-VM flow test: several live ViewModels would all share the one DataStore and react to
 * each other's writes, so the scenarios run in sequence on one instance instead of one VM per test.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ArrowsViewModelTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    // Main is installed once for the whole class and never reset between
    // methods: ViewModels created here are never cleared, so their
    // viewModelScope coroutines keep reading Dispatchers.Main after a
    // method ends. A per-method setMain/resetMain races those readers
    // ("Dispatchers.Main is used concurrently with setting it") and the
    // failed reset then cascades into the following methods. The
    // Robolectric sandbox is per-class, so leaving Main installed for
    // the class's lifetime leaks nothing into other test classes.
    @BeforeTest fun setUp() {
        synchronized(Companion) {
            if (!mainInstalled) {
                Dispatchers.setMain(Dispatchers.Unconfined)
                mainInstalled = true
            }
        }
    }

    private companion object {
        var mainInstalled = false
    }

    // Every ViewModel this method creates, cleared at teardown. A
    // ViewModel built directly (not via a store) is never cleared, so
    // its viewModelScope collectors keep reacting to the shared
    // settings DataStore for the rest of the JVM's life: a stale VM
    // regenerates a board on every later level edit and can land a
    // queued store write (e.g. markHeartHintSeen from a blocked tap)
    // in the middle of a later method that reads the store expecting
    // the state it just sampled. Under CI's 5-CPU contention those
    // late writes and regenerations are what starved the wall-clock
    // awaits below past 30s and poisoned the next method's board
    // (a timed-out method also skips its own restore-to-level-1).
    // Clearing cancels viewModelScope, which is the whole leak.
    private val vmStore = ViewModelStore()
    private var vmKeys = 0

    private fun tracked(vm: ArrowsViewModel): ArrowsViewModel {
        vmStore.put("vm-${vmKeys++}", vm)
        return vm
    }

    @AfterTest fun tearDown() {
        vmStore.clear()
    }

    /**
     * runBlocking with a deadline, so a wedged store fails the test instead of hanging the whole
     * run (and the shared build slot) forever.
     */
    private fun <T> blocking(block: suspend CoroutineScope.() -> T): T = runBlocking { withTimeout(30_000) { block() } }

    // Step-bounded pumped wait (shared DeterministicAwait), not a
    // wall-clock deadline: under CI contention a 30s
    // System.currentTimeMillis budget burned before the DataStore /
    // board-generation work behind the condition got a CPU slice,
    // while each pump step here is itself the looper work that lets
    // that work land, with a park so IO/Default producers run.
    private fun await(
        desc: String,
        cond: () -> Boolean,
    ) {
        awaitWithMainIdle(desc, maxSteps = 60_000, condition = cond)
    }

    private fun loadedViewModel(): ArrowsViewModel {
        val vm = tracked(ArrowsViewModel(app))
        await("board loads") { vm.uiState.value.game != null && !vm.uiState.value.generating }
        return vm
    }

    @Test
    fun casualTapsApplyAtOnceAndRunConcurrently() {
        val vm = loadedViewModel()
        val initial = vm.uiState.value
        val game = assertNotNull(initial.game)
        assertTrue(game.puzzle.pieces.isNotEmpty())
        assertEquals(initial.mode, game.mode)
        assertEquals(initial.level, game.level)
        await("achievements load") { vm.achievementsManager != null }
        assertNotNull(vm.achievementsManager)
        assertEquals("arrows_daily", ArrowsViewModel.DAILY_KEY_PREFIX)
        vm.dismissAchievementNotification()

        // Unknown tap and finishing an unknown move are no-ops.
        vm.tapArrow(999_999)
        vm.finishMove(42L)
        assertTrue(
            vm.uiState.value.moves
                .isEmpty(),
        )

        // A clearable arrow leaves the board the moment it is tapped and animates as a move.
        val piece = ArrowsRules.clearableNow(game).first()
        vm.tapArrow(piece.id)
        val afterFirst = vm.uiState.value
        val afterFirstGame = assertNotNull(afterFirst.game)
        assertTrue(piece.id in afterFirstGame.removed, "tap applies at once")
        val firstMove = afterFirst.moves.single()
        assertEquals(piece.id, firstMove.pieceId)
        assertTrue(firstMove.clears)

        // A second arrow can set off while the first is still in the air, judged against the
        // board without the first; tapping the one in flight again does nothing.
        val second = ArrowsRules.clearableNow(afterFirstGame).firstOrNull()
        if (second != null) {
            vm.tapArrow(second.id)
            assertEquals(
                listOf(piece.id, second.id),
                vm.uiState.value.moves
                    .map { it.pieceId },
            )
            assertTrue(second.id in assertNotNull(vm.uiState.value.game).removed)
        }
        val movesBefore = vm.uiState.value.moves
        vm.tapArrow(piece.id)
        assertEquals(movesBefore, vm.uiState.value.moves)

        // Finishing an animation only retires the move; the board keeps the cleared arrows,
        // including once the store has caught up with both writes.
        vm.finishMove(firstMove.id)
        assertTrue(
            vm.uiState.value.moves
                .none { it.id == firstMove.id },
        )
        val expected = assertNotNull(vm.uiState.value.game).removed
        await("store catches up") { blocking { vm.dataStore.removedArrows.first() } == expected }
        Thread.sleep(200)
        assertEquals(expected, assertNotNull(vm.uiState.value.game).removed)

        vm.restartLevel()
        await("restart persisted") { blocking { vm.dataStore.removedArrows.first() }.isEmpty() }
    }

    @Test
    fun blockedTapCostsOneHeartAtOnceAndRestartIsImmediate() {
        val vm = loadedViewModel()
        // Some progress first, so the restart below has something to undo.
        ArrowsRules.clearableNow(assertNotNull(vm.uiState.value.game)).firstOrNull()?.let { vm.tapArrow(it.id) }
        vm.restartLevel()
        val fresh = assertNotNull(vm.uiState.value.game)
        assertTrue(fresh.removed.isEmpty(), "restart applies at once")
        assertTrue(
            vm.uiState.value.moves
                .isEmpty(),
        )
        val blocked = fresh.remaining.firstOrNull { ArrowsRules.isBlocked(fresh, it) }
        if (blocked != null) {
            vm.tapArrow(blocked.id)
            val afterBlock = assertNotNull(vm.uiState.value.game)
            assertEquals(
                false,
                vm.uiState.value.moves
                    .single()
                    .clears,
            )
            assertEquals(2, afterBlock.hearts)
            assertEquals(blocked.id, afterBlock.blockedId)
            assertTrue(blocked.id !in afterBlock.removed)
            vm.tapArrow(blocked.id)
            assertEquals(2, assertNotNull(vm.uiState.value.game).hearts, "double tap costs one heart")
        }
        vm.restartLevel()
        await("restart persisted") { blocking { vm.dataStore.hearts.first() } == 3 }
    }

    @Test
    fun firstBlockedTapEverExplainsTheLostHeartOnce() {
        val vm = loadedViewModel()
        val game = assertNotNull(vm.uiState.value.game)
        val blocked = game.remaining.firstOrNull { ArrowsRules.isBlocked(game, it) } ?: return
        // The store may already be past its first blocked tap if another test got there first.
        val firstEver = !blocking { vm.dataStore.heartHintSeen.first() }
        vm.tapArrow(blocked.id)
        assertEquals(firstEver, vm.uiState.value.showHeartHint)
        await("hint marked seen") { blocking { vm.dataStore.heartHintSeen.first() } }
        // Barrier through the ViewModel's own observable pipeline before
        // the second tap: a round-trip of a store-backed setting proves
        // the ViewModel's collectors have processed DataStore emissions
        // issued after the heart-hint edit above. Without it the second
        // tap can be judged against the ViewModel's cached heartHintSeen
        // from before that edit (its collector had not run yet on a
        // contended box), so the hint would be explained a second time.
        vm.setShowRoutes(false)
        await("routes off before second tap") { !vm.uiState.value.showRoutes }
        vm.setShowRoutes(true)
        await("routes on before second tap") { vm.uiState.value.showRoutes }

        // Restart hides it, and a later blocked tap never explains it again.
        vm.restartLevel()
        assertEquals(false, vm.uiState.value.showHeartHint)
        vm.tapArrow(blocked.id)
        assertEquals(false, vm.uiState.value.showHeartHint)
        vm.restartLevel()
        await("restart persisted") { blocking { vm.dataStore.hearts.first() } == 3 }
    }

    @Test
    fun dismissingTheRedirectorHintSticks() {
        val vm = loadedViewModel()
        vm.dismissRedirectorHint()
        assertTrue(vm.uiState.value.redirectorHintSeen)
        await("persisted") { blocking { vm.dataStore.redirectorHintSeen.first() } }
    }

    @Test
    fun casualRestartWinNextLevelAndSettings() {
        val vm = loadedViewModel()

        // Show-routes setting round-trips through the store into uiState.
        vm.setShowRoutes(false)
        await("showRoutes false") { !vm.uiState.value.showRoutes }
        vm.setShowRoutes(true)
        await("showRoutes true") { vm.uiState.value.showRoutes }

        // Winning the board (via persisted progress for every arrow) records the clear.
        val clearedBefore = blocking { vm.dataStore.boardsCleared.first() }
        val allIds =
            assertNotNull(vm.uiState.value.game)
                .puzzle.pieces
                .map { it.id }
                .toSet()
        blocking { vm.dataStore.saveProgress(allIds, 3, daily = false) }
        await("board won") {
            vm.uiState.value.game
                ?.isWon == true
        }
        await("clear recorded") {
            blocking { vm.dataStore.boardsCleared.first() } > clearedBefore
        }

        // Next level advances in casual mode, exactly once however fast it is tapped twice;
        // restore level 1 for any later class sharing the store.
        val levelBefore = vm.uiState.value.level
        vm.nextLevel()
        vm.nextLevel()
        await("level advances") {
            vm.uiState.value.level == levelBefore + 1 && vm.uiState.value.game != null && !vm.uiState.value.generating
        }
        vm.nextLevel() // a fresh, unsolved board: ignored
        Thread.sleep(500)
        assertEquals(levelBefore + 1, vm.uiState.value.level, "double tap must not skip a level")
        assertEquals(levelBefore + 1, blocking { vm.dataStore.currentLevel.first() })
        blocking { vm.dataStore.saveLevel(1) }
        await("back to level 1") { vm.uiState.value.level == 1 && vm.uiState.value.game != null }
    }

    @Test
    fun relaunchOnWonBoardDoesNotRecountTheClear() {
        // A won board is persisted, but the comment on onCleared's guard admits the guard is only
        // in-memory: after process death the progress collector replays onto an already-won board
        // and counts it again. Each relaunch below must leave the lifetime counter alone.
        val vm = tracked(ArrowsViewModel(app))
        await("board loads") { vm.uiState.value.game != null && !vm.uiState.value.generating }
        val allIds =
            assertNotNull(vm.uiState.value.game)
                .puzzle.pieces
                .map { it.id }
                .toSet()
        blocking { vm.dataStore.saveProgress(allIds, 3, daily = false) }
        await("board won") {
            vm.uiState.value.game
                ?.isWon == true
        }
        // A second ViewModel over the same store is a fresh process for guard purposes: its
        // in-memory clear guard starts empty while the won board is already persisted.
        val first = tracked(ArrowsViewModel(app))
        await("relaunch loads won board") {
            first.uiState.value.game
                ?.isWon == true
        }
        Thread.sleep(2_000)
        val afterFirst = blocking { first.dataStore.boardsCleared.first() }

        val second = tracked(ArrowsViewModel(app))
        await("second relaunch loads won board") {
            second.uiState.value.game
                ?.isWon == true
        }
        Thread.sleep(2_000)
        val afterSecond = blocking { second.dataStore.boardsCleared.first() }

        assertEquals(
            afterFirst,
            afterSecond,
            "reloading an already-won board must not count it again",
        )
        blocking { second.dataStore.resetBoard(daily = false) }
    }

    private fun ensureModeLoaded(
        vm: ArrowsViewModel,
        mode: GameMode,
        desc: String,
    ) {
        if (vm.uiState.value.mode != mode) vm.setGameMode(mode)
        await(desc) {
            vm.uiState.value.game
                ?.mode == mode &&
                !vm.uiState.value.generating
        }
    }

    private fun awaitStaleBoardWindow(vm: ArrowsViewModel): Boolean {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (System.nanoTime() < deadline) {
            val s = vm.uiState.value
            val stale = s.mode == GameMode.DAILY && s.generating && s.game?.mode == GameMode.CASUAL
            val dailyReady = s.mode == GameMode.DAILY && s.game?.mode == GameMode.DAILY && !s.generating
            if (stale || dailyReady) return stale
            Thread.sleep(1)
        }
        return false
    }

    @Test
    fun actionsOnTheStaleBoardWhileTheNewModeLoadsAreIgnored() {
        val vm = loadedViewModel()
        try {
            ensureModeLoaded(vm, GameMode.CASUAL, "casual loads")
            // Some casual progress first, so a stray restart or tap has something to
            // lose on this board and something to transfer to the incoming one.
            vm.restartLevel()
            await("casual board fresh") {
                val g = vm.uiState.value.game
                g != null && g.removed.isEmpty() && g.hearts == 3
            }
            val cleared = ArrowsRules.clearableNow(assertNotNull(vm.uiState.value.game)).first()
            vm.tapArrow(cleared.id)
            val progressed = assertNotNull(vm.uiState.value.game)
            assertEquals(setOf(cleared.id), progressed.removed)
            val blocked =
                assertNotNull(
                    progressed.remaining.firstOrNull { ArrowsRules.isBlocked(progressed, it) },
                )

            vm.setGameMode(GameMode.DAILY)
            // load() flips the mode as soon as the new session starts but keeps the
            // previous board on screen while the daily board generates. Spin until
            // that stale window is visible, then act on the stale board.
            assertTrue(awaitStaleBoardWindow(vm), "the stale casual board was never shown during the daily load")
            vm.restartLevel()
            vm.tapArrow(blocked.id)

            // Neither action touched the stale board...
            val stillStale = assertNotNull(vm.uiState.value.game)
            assertEquals(setOf(cleared.id), stillStale.removed)
            assertEquals(3, stillStale.hearts)
            // ...and neither leaked into the daily board that replaces it: the restart
            // must not wipe its saved progress and the blocked tap must not spend its heart.
            ensureModeLoaded(vm, GameMode.DAILY, "daily loads")
            val daily = assertNotNull(vm.uiState.value.game)
            assertEquals(3, daily.hearts, "a tap on the stale casual board must not spend a daily heart")
            assertTrue(daily.removed.isEmpty(), "a tap on the stale casual board must not clear daily arrows")

            // Back on the casual board, the progress made before the switch is still there:
            // the restart issued against the stale board did not reset this board either.
            ensureModeLoaded(vm, GameMode.CASUAL, "casual reloads")
            val reloaded = assertNotNull(vm.uiState.value.game)
            assertEquals(setOf(cleared.id), reloaded.removed)
            assertEquals(3, reloaded.hearts)
        } finally {
            ensureModeLoaded(vm, GameMode.CASUAL, "back to casual")
            vm.restartLevel()
            await("restart persisted") { blocking { vm.dataStore.hearts.first() } == 3 }
            blocking { vm.dataStore.resetBoard(daily = true) }
        }
    }

    @Test
    fun dailyWinBankedBeforeItsStreakWasRecordedStillRecordsTheDailyOnRelaunch() {
        // The aftermath of a process death mid-clear: the lifetime banking edit committed
        // (so the board can never be counted again), but the coroutine died before the
        // daily store recorded the completion. The won board is still persisted, so the
        // next launch replays it — and that replay is the only chance left to record the
        // daily. Banking must gate the count, not the day's completion.
        val dailyStore = DailyChallengeStore(app, ArrowsViewModel.DAILY_KEY_PREFIX)
        val day = dailyStore.todayEpochDay()
        val (cols, rows) = DAILY_BOARD
        val puzzle =
            assertNotNull(
                ArrowsGenerator.generateSeeded(
                    cols = cols,
                    rows = rows,
                    targetPieces = DAILY_ARROWS,
                    mirrorCount = DAILY_MIRRORS,
                    seed = 1_300_000_000L + day,
                ),
                "no daily board for today",
            )
        val store = ArrowsDataStore(app)
        blocking {
            // Yesterday was the last recorded completion, and today's board sits won
            // with its clear already banked — exactly the interrupted state above.
            dailyStore.recordDayCompleted(day - 1)
            store.setGameMode(GameMode.DAILY)
            store.ensureDailyDay(day)
            store.saveProgress(puzzle.pieces.map { it.id }.toSet(), 3, daily = true)
            store.recordClearedOnce(day)
        }
        val vm = tracked(ArrowsViewModel(app))
        try {
            await("relaunch loads the won daily board") {
                vm.uiState.value.mode == GameMode.DAILY &&
                    vm.uiState.value.game
                        ?.isWon == true
            }
            await("replayed win records the daily completion") { vm.uiState.value.dailyDone }
        } finally {
            vm.setGameMode(GameMode.CASUAL)
            await("back to casual") {
                vm.uiState.value.mode == GameMode.CASUAL && vm.uiState.value.game != null
            }
            blocking { store.resetBoard(daily = true) }
        }
    }

    @Test
    fun dailyFlowAndReminderSettings() {
        runCatching {
            WorkManager.initialize(app, Configuration.Builder().build())
        }
        val vm = tracked(ArrowsViewModel(app))
        await("casual loads first") { vm.uiState.value.game != null && !vm.uiState.value.generating }

        // Keep the WhileSubscribed reminder flows subscribed while we change them.
        val collectors = CoroutineScope(Dispatchers.Unconfined + Job())
        val jobs =
            listOf(
                collectors.launch { vm.reminderEnabled.collect {} },
                collectors.launch { vm.reminderMinutesOfDay.collect {} },
            )
        try {
            vm.setGameMode(GameMode.DAILY)
            await("daily loads") {
                vm.uiState.value.mode == GameMode.DAILY && vm.uiState.value.game != null && !vm.uiState.value.generating
            }
            val dailyGame = assertNotNull(vm.uiState.value.game)
            assertEquals(GameMode.DAILY, dailyGame.mode)
            assertEquals(7, dailyGame.puzzle.cols)
            assertEquals(9, dailyGame.puzzle.rows)

            // Winning the daily board records the daily clear as well.
            val dailyIds =
                dailyGame.puzzle.pieces
                    .map { it.id }
                    .toSet()
            blocking { vm.dataStore.saveProgress(dailyIds, 3, daily = true) }
            await("daily won") {
                vm.uiState.value.game
                    ?.isWon == true
            }
            await("daily marked done") { vm.uiState.value.dailyDone }

            val levelBefore = vm.uiState.value.level
            vm.nextLevel()
            Thread.sleep(200)
            assertEquals(GameMode.DAILY, vm.uiState.value.mode)
            assertEquals(levelBefore, vm.uiState.value.level, "nextLevel must be a no-op in daily")

            vm.setReminderTime(8, 30)
            await("reminder time") { vm.reminderMinutesOfDay.value == 8L * 60 + 30 }
            vm.setReminderEnabled(true)
            await("reminder enabled") { vm.reminderEnabled.value }
            vm.setReminderEnabled(false)
            await("reminder disabled") { !vm.reminderEnabled.value }
            vm.setReminderTime(20, 0)
            await("reminder reset") { vm.reminderMinutesOfDay.value == 20L * 60 }
        } finally {
            jobs.forEach { it.cancel() }
            vm.setGameMode(GameMode.CASUAL)
            await("back to casual") {
                vm.uiState.value.mode == GameMode.CASUAL && vm.uiState.value.game != null
            }
        }
    }
}
