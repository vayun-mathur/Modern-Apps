package com.vayunmathur.games.nonogram.platform

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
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
import com.vayunmathur.games.nonogram.domain.NonogramMoves
import com.vayunmathur.games.nonogram.domain.NonogramStrokes
import com.vayunmathur.games.nonogram.domain.Stroke
import com.vayunmathur.games.nonogram.domain.nonogramDifficultyForLevel
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.DailyChallengeStore
import com.vayunmathur.library.util.DailyStreakReporter
import com.vayunmathur.library.work.DailyPuzzleReminder
import com.vayunmathur.library.work.DailyReminderSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

/**
 * Owns the puzzle on screen and the progress behind it.
 *
 * Casual mode is a single level counter: finishing writes `level + 1` and clears the board in one
 * DataStore edit, so there is no level list and no way back. Daily mode is one puzzle per calendar
 * day, generated from the date, with its own marks stamped with the day they belong to.
 *
 * Generation runs on [Dispatchers.Default]: the generator paints candidates and rejects any the line
 * solver cannot finish, which is fast but not free, and a 15x15 should not stutter the board.
 * Retry attempt count is persisted via [savedStateHandle] so widened searches survive process death.
 */
class NonogramViewModel
    @JvmOverloads
    constructor(
        application: Application,
        private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    ) : AndroidViewModel(application),
        NonogramGameActions,
        SettingsActions {
        val dataStore = NonogramDataStore(application)
        private val dailyStore = DailyChallengeStore(application, DAILY_KEY_PREFIX)
        private val reminderSettings = DailyReminderSettings(application, DAILY_KEY_PREFIX)

        private val _uiState = MutableStateFlow(NonogramUiState())
        val uiState: StateFlow<NonogramUiState> = _uiState.asStateFlow()

        /** Cached per (size, seed) so flipping modes back and forth does not regenerate. */
        private var casualPuzzle: Pair<Int, NonogramPuzzle>? = null
        private var dailyPuzzle: Pair<Long, NonogramPuzzle>? = null

        /**
         * How many generation retries have been asked for. Stored in [savedStateHandle] so a retry
         * survives process death; the attempt count only ever widens the seed search, never changes
         * its start, so a puzzle found on retry N is the same one a fresh process finds on retry N.
         */
        private val generationAttempt =
            MutableStateFlow((savedStateHandle.get<Int>(KEY_GENERATION_ATTEMPT) ?: 0).coerceAtLeast(0))

        val reminderEnabled: StateFlow<Boolean> =
            reminderSettings.enabled
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

        val reminderMinutesOfDay: StateFlow<Long> =
            reminderSettings.minutesOfDay
                .stateIn(
                    viewModelScope,
                    SharingStarted.WhileSubscribed(5_000),
                    DailyPuzzleReminder.DEFAULT_MINUTES_OF_DAY,
                )

        private val _achievementsManager = MutableStateFlow<NonogramAchievementsManager?>(null)
        val achievementsManager: StateFlow<NonogramAchievementsManager?> = _achievementsManager.asStateFlow()
        private val achievementsReady = CompletableDeferred<NonogramAchievementsManager?>()

        init {
            viewModelScope.launch {
                val manager = withContext(Dispatchers.IO) { loadAchievements(application) }
                if (!isActive) {
                    manager?.shutdown()
                    achievementsReady.complete(null)
                    return@launch
                }
                _achievementsManager.value = manager
                achievementsReady.complete(manager)
                manager?.checkExistingAchievements()
            }

            // One collector drives the puzzle on screen: only mode, level, and retry attempts choose
            // which puzzle is loaded. Mark mode and streak update independently so toggling Fill/Cross
            // or completing a daily never tears down observeMarks or flashes `generating = true`.
            viewModelScope.launch {
                combine(
                    dataStore.gameMode,
                    dataStore.currentLevel,
                    generationAttempt,
                ) { mode, level, attempt -> Session(mode, level, attempt) }
                    // distinctUntilChanged is load-bearing, not an optimisation:
                    // the upstream flows are maps over the whole preferences
                    // snapshot, so EVERY store write (each board mark a tap
                    // persists!) re-emits them. Without this, each write made
                    // collectLatest cancel the in-flight load and start it
                    // again — with several ViewModels alive (or repeated writes
                    // in production) the current load could be cancelled
                    // continuously and the board never appeared.
                    .distinctUntilChanged()
                    .collectLatest { session -> load(session) }
            }
            viewModelScope.launch {
                dataStore.markMode.distinctUntilChanged().collect { markMode ->
                    _uiState.update { it.copy(markMode = markMode) }
                }
            }
            viewModelScope.launch {
                dailyStore.currentStreak.distinctUntilChanged().collect { streak ->
                    _uiState.update { it.copy(dailyStreak = streak) }
                }
            }
        }

        override fun onCleared() {
            super.onCleared()
            achievementsReady.complete(null)
            _achievementsManager.value?.shutdown()
        }

        private fun loadAchievements(application: Application): NonogramAchievementsManager? =
            try {
                val json =
                    application.assets
                        .open("achievements.json")
                        .bufferedReader()
                        .use { it.readText() }
                NonogramAchievementsManager(application, json, dataStore, dailyStore)
            } catch (e: IOException) {
                Log.error(TAG, "Failed to read achievements.json", e)
                null
            } catch (e: SerializationException) {
                Log.error(TAG, "Failed to parse achievements.json", e)
                null
            }

        /** The stored inputs that decide which puzzle is on screen. */
        private data class Session(
            val mode: GameMode,
            val level: Int,
            val attempt: Int,
        )

        private suspend fun load(session: Session) {
            val daily = session.mode == GameMode.DAILY
            val day = dailyStore.todayEpochDay()
            if (daily) {
                withContext(Dispatchers.IO) {
                    try {
                        dataStore.ensureDailyDay(day)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IOException) {
                        Log.error(TAG, "Failed to initialize daily board for day $day", e)
                    }
                }
            }

            _uiState.update {
                it.copy(
                    mode = session.mode,
                    level = session.level,
                    generating = true,
                    generationFailed = false,
                )
            }

            val size = if (daily) DAILY_SIZE else sizeForLevel(session.level)
            val seed = if (daily) DAILY_SEED_OFFSET + day else session.level.toLong()

            val puzzle =
                withContext(Dispatchers.Default) {
                    val cached =
                        if (daily) {
                            dailyPuzzle?.takeIf { it.first == day }?.second
                        } else {
                            casualPuzzle?.takeIf { it.first == session.level }?.second
                        }
                    // A retry keeps the same seed but searches more rounds: re-running the base search
                    // would deterministically find the same nothing, while a fresh seed would orphan any
                    // marks already saved against this level.
                    val rounds =
                        (
                            NonogramGenerator.DEFAULT_ROUNDS +
                                session.attempt * NonogramGenerator.RETRY_EXTRA_ROUNDS
                        ).coerceAtMost(MAX_GENERATION_ROUNDS)
                    val difficulty =
                        if (daily) {
                            NonogramDifficulty.STANDARD
                        } else {
                            nonogramDifficultyForLevel(session.level)
                        }
                    cached ?: NonogramGenerator.generateSeeded(
                        size,
                        seed,
                        rounds,
                        difficulty,
                    ) { coroutineContext.isActive }
                }

            if (puzzle == null) {
                _uiState.value = _uiState.value.copy(generating = false, generationFailed = true)
                return
            }
            if (daily) dailyPuzzle = day to puzzle else casualPuzzle = session.level to puzzle

            // Marks are collected separately so a tap redraws without regenerating the puzzle.
            observeMarks(session, puzzle, day)
        }

        /**
         * Streams the stored marks onto [puzzle].
         *
         * This is how a board is *loaded*; after that the ViewModel's own copy is the source of truth and
         * moves are applied to it directly (see [commit]). While any write is still queued, an emission
         * for the board already on screen is a lagging echo of an earlier move and is ignored — applying
         * it would briefly roll the board back, and judging the next tap against it is how two quick
         * cross taps used to both add an X.
         *
         * Daily marks are blanked whenever the stored day is not the day being played, so a stale write
         * from yesterday can never show up on today's board even if the rollover edit was interrupted.
         */
        private suspend fun observeMarks(
            session: Session,
            puzzle: NonogramPuzzle,
            day: Long,
        ) {
            val daily = session.mode == GameMode.DAILY
            boardDay = day

            combine(dataStore.board(daily), dataStore.dailyDay, dailyStore.lastCompletedDayFlow) {
                board,
                storedDay,
                lastCompleted,
                ->
                // Anything stored against a different day is yesterday's work and must not be shown.
                val stale = daily && storedDay != day
                (if (stale) StoredBoard() else board) to (lastCompleted == day)
            }.collectLatest { (board, dailyDone) ->
                // Undo history and any open stroke belong to one board;
                // a different puzzle, level or mode starts afresh.
                if (_uiState.value.game?.isBoardFor(session, puzzle) != true) {
                    undoStack.clear()
                    stroke = null
                    strokeBefore = null
                }
                // Stored marks are trusted only as far as the game could have
                // produced them: a guess fills picture cells and reveals
                // non-picture ones, and both are locked afterwards. A corrupt
                // or backup-restored store holding the opposite (a fill on a
                // blank, a reveal on a picture cell) would soft-lock the
                // board — the win needs every picture cell filled, yet the
                // bad mark can never be removed in game — so drop them here.
                val stored =
                    NonogramGameState(
                        puzzle = puzzle,
                        filled = board.filled.filterTo(mutableSetOf()) { puzzle.solution.getOrNull(it) == true },
                        crossed = board.crossed,
                        revealedBlanks =
                            board.revealed.filterTo(mutableSetOf()) {
                                puzzle.solution.getOrNull(it) ==
                                    false
                            },
                        hearts = board.hearts,
                        mode = session.mode,
                        level = session.level,
                        autoCrossed = board.autoCrossed,
                    )
                // Boards saved before auto-crosses existed (or by any path that did not
                // derive them) gain the crosses their fills already justify on load.
                val derived = NonogramClues.withAutoCrosses(stored)
                var game = derived
                // Compare-and-set, so a move committed while this emission was in flight is never
                // overwritten by the older stored board: the retry sees it, and its pending write.
                _uiState.update { state ->
                    game = state.game?.takeIf { hasPendingWrites && it.isBoardFor(session, puzzle) } ?: derived
                    state.copy(game = game, generating = false, dailyDone = dailyDone, canUndo = canUndo(game))
                }
                // Persist a load-time derivation, so the crosses on screen are the
                // crosses on disk even if no further move is made.
                if (game == derived && derived != stored) persist(derived)
                if (game.isWon) onWin(game, daily, day)
            }
        }

        private fun NonogramGameState.isBoardFor(
            session: Session,
            puzzle: NonogramPuzzle,
        ): Boolean = this.puzzle == puzzle && mode == session.mode && level == session.level

        /** The daily the board on screen belongs to, so a queued write cannot land on the next day's. */
        private var boardDay: Long = Long.MIN_VALUE

        /**
         * Serialises every board write, so snapshots land in the order the moves were made and a level
         * change queued after them is never overtaken.
         */
        private val writeLock = Mutex()

        /** Tickets for queued and finished board writes; equal when nothing is waiting to be persisted. */
        private val requestedWrite = AtomicLong(0)
        private val completedWrite = AtomicLong(0)

        private val hasPendingWrites: Boolean get() = completedWrite.get() != requestedWrite.get()

        /**
         * Shows [next] at once and persists it in the background.
         *
         * The board on screen updates in the same frame as the tap instead of after a DataStore round
         * trip, and every later move is judged against this state. Writes are queued behind [writeLock];
         * one that has been superseded by a newer snapshot before it starts is skipped, so a burst of taps
         * costs one or two disk writes rather than one each.
         */
        private fun commit(next: NonogramGameState) {
            // Every move flows through here, so this is where auto-crosses are
            // re-derived: real cell state (win checks, persistence and the board
            // all see the same crosses), never a drawing-only overlay.
            val derived = NonogramClues.withAutoCrosses(next)
            val previous = _uiState.value.game ?: return
            if (derived == previous) return
            _uiState.update { it.copy(game = derived, canUndo = canUndo(derived)) }
            persist(derived)
            if (derived.isWon) onWin(derived, derived.mode == GameMode.DAILY, boardDay)
        }

        private inline fun runIo(
            description: String,
            crossinline onFailure: () -> Unit = {},
            crossinline block: suspend () -> Unit,
        ) {
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    Log.error(TAG, description, e)
                    onFailure()
                }
            }
        }

        private fun persist(game: NonogramGameState) {
            val ticket = requestedWrite.incrementAndGet()
            val board = StoredBoard(game.filled, game.crossed, game.revealedBlanks, game.hearts, game.autoCrossed)
            val daily = game.mode == GameMode.DAILY
            val day = boardDay
            // Off the main thread: the board is already on screen, so nothing waits for this, and the
            // store's write transform then never needs the main looper.
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    writeLock.withLock {
                        if (ticket == requestedWrite.get()) dataStore.saveBoard(board, daily, game.level, day)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    Log.error(TAG, "Failed to persist board snapshot", e)
                } finally {
                    completedWrite.accumulateAndGet(ticket, ::maxOf)
                }
            }
        }

        /**
         * Tap: places whichever mark [MarkMode] selects.
         *
         * In fill mode a cell that belongs to the picture is filled and one that does not costs a heart. In
         * cross mode a tap only ever writes the player's own note, so it is always free — which is the
         * point of the mode: crossing off a long run of cells should not be a gamble.
         */
        override fun tapCell(index: Int) {
            beginStroke(index, alternate = false)
            endStroke()
        }

        /**
         * Long press: the other mark from whatever the mode is.
         *
         * So a cross-mode player can still fill without switching back, and a fill-mode player can still
         * jot a cross. Crossing is free either way, even on a cell that does belong to the picture: a cross
         * is the player's own working, and being wrong in a note is not a guess the game should punish.
         */
        override fun crossCell(index: Int) {
            beginStroke(index, alternate = true)
            endStroke()
        }

        /** The stroke in progress, if a finger is down on the grid. See [NonogramStrokes]. */
        private var stroke: Stroke? = null

        /** The board as it was when the current stroke began, pushed to [undoStack] if it changed. */
        private var strokeBefore: NonogramGameState? = null

        /**
         * Boards from before each recent stroke, newest last. In memory only, like Arrows' blocked-arrow
         * flash: it is a convenience for the session in hand, not progress worth persisting.
         */
        private val undoStack = ArrayDeque<NonogramGameState>()

        /**
         * Whether Undo would change [game]: an entry only counts while restoring it
         * still takes a mark back. A later reveal settles the cell an entry's note
         * sat on, which can leave the entry with nothing to restore.
         */
        private fun canUndo(game: NonogramGameState): Boolean =
            !game.isOver && undoStack.any { NonogramMoves.undo(game, it) != game }

        override fun beginStroke(
            index: Int,
            alternate: Boolean,
        ) {
            val state = _uiState.value
            val game = state.game ?: return
            val mode =
                when {
                    !alternate -> state.markMode
                    state.markMode == MarkMode.FILL -> MarkMode.CROSS
                    else -> MarkMode.FILL
                }
            val step = NonogramStrokes.begin(game, index, mode)
            stroke = step.stroke
            strokeBefore = game
            commit(step.game)
        }

        override fun extendStroke(index: Int) {
            val current = stroke ?: return
            val game = _uiState.value.game ?: return
            val step = NonogramStrokes.extend(game, current, index)
            stroke = step.stroke
            commit(step.game)
        }

        override fun endStroke() {
            val before = strokeBefore
            val after = _uiState.value.game
            stroke = null
            strokeBefore = null
            // Only strokes undo can still take back are worth a slot. Judging by the
            // raw sets is not enough: a wrong fill on a crossed cell drops that
            // cell's note as it reveals it, so the sets change while undo — which
            // restores neither the heart nor a note on a settled cell — would give
            // nothing back. Asking undo itself keeps the two in agreement.
            if (before == null || after == null) return
            if (NonogramMoves.undo(after, before) == after) return
            undoStack.addLast(before)
            while (undoStack.size > MAX_UNDO) undoStack.removeFirst()
            _uiState.value = _uiState.value.copy(canUndo = canUndo(after))
        }

        override fun undo() {
            val game = _uiState.value.game ?: return
            if (stroke != null || game.isOver) return
            // Skip entries a later reveal has left with nothing to restore (their
            // only mark sat on the cell the reveal settled), so one press always
            // lands on a stroke that still takes something back.
            var next: NonogramGameState? = null
            while (next == null) {
                val before = undoStack.removeLastOrNull() ?: break
                val restored = NonogramMoves.undo(game, before)
                if (restored != game) {
                    next = restored
                }
            }
            if (next == null) {
                _uiState.value = _uiState.value.copy(canUndo = canUndo(game))
            } else {
                commit(next)
            }
        }

        override fun setMarkMode(mode: MarkMode) {
            // In memory first, so a tap straight after switching uses the new mode.
            _uiState.value = _uiState.value.copy(markMode = mode)
            // IO, not Main: a DataStore edit suspended on Main can strand
            // the store's write lock when Main stops being pumped (tests
            // reset it between cases), wedging every later board write.
            runIo("Failed to persist mark mode") { dataStore.setMarkMode(mode) }
        }

        /**
         * Advances from the solved board on screen to the level after it.
         *
         * The target comes from the loaded game's own level, not [NonogramUiState.level]: `load()` raises
         * that counter as soon as the stored level changes, before the next puzzle exists, so a second
         * tap on Next used to read the already-raised number and skip a level. Marking the state as
         * generating straight away disables the button for the rest of the load, and the solved-board
         * guard means a stray tap that lands after the new puzzle appears does nothing.
         */
        override fun nextLevel() {
            val state = _uiState.value
            val game = state.game ?: return
            if (state.mode == GameMode.DAILY || game.mode == GameMode.DAILY) return
            if (state.generating || !game.isWon) return
            val target = game.level + 1
            _uiState.value = state.copy(generating = true)
            // Behind the write lock so the winning move's snapshot lands first.
            runIo(
                description = "Failed to advance to level $target",
                onFailure = { _uiState.update { it.copy(generating = false) } },
            ) {
                writeLock.withLock { dataStore.saveLevel(target) }
            }
        }

        /** Clears every mark and restores the hearts, on screen at once and on disk behind it. */
        override fun restartLevel() {
            val game = _uiState.value.game ?: return
            // A fresh board has nothing to undo; undoing into the pre-restart marks would also hand back
            // a board with full hearts.
            undoStack.clear()
            stroke = null
            strokeBefore = null
            commit(
                game.copy(
                    filled = emptySet(),
                    crossed = emptySet(),
                    revealedBlanks = emptySet(),
                    autoCrossed = emptySet(),
                    hearts = STARTING_HEARTS,
                ),
            )
        }

        /**
         * Retries generation after [NonogramUiState.generationFailed].
         *
         * Clearing marks cannot help here — no marks flow feeds the load, so `restartLevel` leaves the
         * failed screen stuck — and only a bump of [generationAttempt] re-runs the search.
         */
        override fun retryGeneration() {
            val next = generationAttempt.value + 1
            savedStateHandle[KEY_GENERATION_ATTEMPT] = next
            generationAttempt.value = next
        }

        override fun setGameMode(mode: GameMode) {
            runIo("Failed to persist game mode") { dataStore.setGameMode(mode) }
        }

        override fun setReminderEnabled(enabled: Boolean) {
            // On IO like every other store write in this file: the write must
            // not depend on the main looper being pumped to land.
            runIo("Failed to persist daily reminder toggle") {
                reminderSettings.setEnabled(enabled)
                rescheduleReminder(enabled, reminderMinutesOfDay.value)
            }
        }

        override fun setReminderTime(
            hour: Int,
            minute: Int,
        ) {
            runIo("Failed to persist daily reminder time") {
                val minutes = (hour * 60 + minute).toLong()
                reminderSettings.setMinutesOfDay(minutes)
                rescheduleReminder(reminderEnabled.value, minutes)
            }
        }

        private fun rescheduleReminder(
            enabled: Boolean,
            minutesOfDay: Long,
        ) {
            try {
                DailyPuzzleReminder.update(
                    context = getApplication(),
                    keyPrefix = DAILY_KEY_PREFIX,
                    notificationId = REMINDER_NOTIFICATION_ID,
                    enabled = enabled,
                    hour = (minutesOfDay / 60).toInt(),
                    minute = (minutesOfDay % 60).toInt(),
                )
            } catch (e: IllegalStateException) {
                Log.error(TAG, "Failed to update daily reminder schedule", e)
            }
        }

        fun dismissAchievementNotification() {
            _achievementsManager.value?.dismissNotification()
        }

        /**
         * The one place a completed puzzle is recorded.
         *
         * Reached from the marks collector, so it can fire more than once for the same win as unrelated
         * flows re-emit. Everything it touches is idempotent for a given day: [DailyChallengeStore] treats
         * a repeat of the same day as a no-op, and unlocking an already-unlocked achievement does nothing.
         * The lifetime counter is banked under the win key in the store, so even a relaunch replaying an
         * already-recorded win cannot count it twice; [recordedWin] is just the in-memory fast path.
         */
        private fun onWin(
            game: NonogramGameState,
            daily: Boolean,
            day: Long,
        ) {
            // Daily wins are keyed by day and casual wins by negated level, which cannot collide.
            val key = if (daily) day else -game.level.toLong()
            if (recordedWin == key) return
            recordedWin = key

            // On IO like persist()/nextLevel(): banking the win is a store
            // write, and a launch queued on the main looper that never gets
            // pumped (or is cancelled with the screen) would lose it — the
            // win would show on screen but never be counted.
            runIo(
                description = "Failed to record completed puzzle",
                onFailure = { if (recordedWin == key) recordedWin = null },
            ) {
                val total = dataStore.recordCompletedOnce(key)
                val manager = achievementsReady.await()
                manager?.onAchievementUnlocked("first_puzzle")
                if (game.size >= BIG_PICTURE_SIZE) manager?.onAchievementUnlocked("big_picture")
                if (game.hearts == STARTING_HEARTS) manager?.onAchievementUnlocked("no_mistakes")
                manager?.onProgressUpdated("puzzles_10", total)
                manager?.onProgressUpdated("puzzles_50", total)

                if (daily) {
                    manager?.onAchievementUnlocked("first_daily")
                    val streak = dailyStore.recordDayCompleted(day)
                    DailyStreakReporter.report(getApplication(), "nonogram", streak, day)
                    manager?.onProgressUpdated("daily_streak_7", streak.current.toInt())
                    manager?.onProgressUpdated("daily_streak_30", streak.current.toInt())
                }
            }
        }

        /** Which win has already been banked, so a re-emitted flow cannot double-count it. */
        @Volatile
        private var recordedWin: Long? = null

        /** Constants for [NonogramViewModel], including daily-challenge keys and seed offsets. */
        companion object {
            private const val TAG = "NonogramViewModel"
            internal const val KEY_GENERATION_ATTEMPT = "nonogram_generation_attempt"

            /** Namespace shared by the daily-challenge store and its reminder. */
            const val DAILY_KEY_PREFIX = "nonogram_daily"

            private const val REMINDER_NOTIFICATION_ID = 5104

            /**
             * Keeps date-derived daily seeds away from the level-number seeds casual mode uses, and away
             * from the offsets the other games picked (500M pipes, 700M wordmaker, 900M unblockjam).
             */
            private const val DAILY_SEED_OFFSET = 1_100_000_000L

            /** Matches the "15x15" wording of the `big_picture` description. */
            private const val BIG_PICTURE_SIZE = 15

            /**
             * Caps the widening retry search: eight attempts of [NonogramGenerator.RETRY_EXTRA_ROUNDS].
             * Each round is 60 solver checks over at most a 15x15 grid, so this bounds one retry at a
             * few seconds on [Dispatchers.Default] with the spinner showing, instead of growing a
             * longer search on every tap of Try again.
             */
            private const val MAX_GENERATION_ROUNDS = 64

            /** Strokes kept for undo. Plenty for "oops", bounded so a long session cannot grow it. */
            private const val MAX_UNDO = 100
        }
    }
