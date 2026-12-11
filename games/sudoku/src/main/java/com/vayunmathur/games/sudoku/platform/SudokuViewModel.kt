package com.vayunmathur.games.sudoku.platform

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.games.sudoku.data.ANSWER_MODE_LIVES
import com.vayunmathur.games.sudoku.data.BoardSize
import com.vayunmathur.games.sudoku.data.Difficulty
import com.vayunmathur.games.sudoku.data.GameConfig
import com.vayunmathur.games.sudoku.data.GameStats
import com.vayunmathur.games.sudoku.data.SavedSudokuGame
import com.vayunmathur.games.sudoku.data.SudokuDataStore
import com.vayunmathur.games.sudoku.data.SudokuGameState
import com.vayunmathur.games.sudoku.data.SudokuSnapshot
import com.vayunmathur.games.sudoku.data.SudokuStatsRepository
import com.vayunmathur.games.sudoku.domain.AnswerMode
import com.vayunmathur.games.sudoku.domain.DigitAttempt
import com.vayunmathur.games.sudoku.domain.SudokuGenerator
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AchievementsManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import java.io.IOException
import kotlin.random.Random

/**
 * Owns the puzzle in progress.
 *
 * The board survives rotation in memory, and is also persisted (debounced, and on
 * pause via [saveInProgress]) to [SudokuDataStore] keyed by variant, so process
 * death restores it on entry through [ensureGame] when the route config matches.
 * Achievements metadata and initial stats are loaded asynchronously off the main
 * thread, and the [AchievementsManager] coroutine scope is torn down in [onCleared].
 */
class SudokuViewModel
    @JvmOverloads
    constructor(
        application: Application,
        private val compute: CoroutineDispatcher = Dispatchers.Default,
        private val io: CoroutineDispatcher = Dispatchers.IO,
    ) : AndroidViewModel(application),
        SudokuActions {
        private val _uiState = MutableStateFlow(SudokuUiState())
        val uiState: StateFlow<SudokuUiState> = _uiState.asStateFlow()

        private val statsRepository = SudokuStatsRepository(application)
        private val settingsStore = SudokuDataStore(application)

        /**
         * The global default new puzzles are dealt with; the game in progress carries its own copy.
         *
         * Shared while the home screen is up so the switch reflects the stored value. Read once per
         * deal — see [newGame] — rather than observed live, so toggling the switch cannot rewrite a
         * game already in progress.
         */
        val answerMode: StateFlow<Boolean> =
            settingsStore.answerMode
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

        fun setAnswerMode(enabled: Boolean) {
            viewModelScope.launch(io) { settingsStore.setAnswerMode(enabled) }
        }

        /**
         * Whether wrong digits draw in red.
         *
         * Read live by the board rather than once per deal like [answerMode], so flipping the switch
         * repaints the game in progress.
         */
        val highlightMistakes: StateFlow<Boolean> =
            settingsStore.highlightMistakes
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

        fun setHighlightMistakes(enabled: Boolean) {
            viewModelScope.launch(io) { settingsStore.setHighlightMistakes(enabled) }
        }

        private val _sizeStats = MutableStateFlow<Map<BoardSize, GameStats>>(emptyMap())

        /** Per-size stats observed by the home screen without touching disk during composition. */
        val sizeStats: StateFlow<Map<BoardSize, GameStats>> = _sizeStats.asStateFlow()

        private val _elapsedSeconds = MutableStateFlow(0)

        /**
         * Seconds on the clock for the game in progress.
         *
         * Its own flow rather than a field of [SudokuGameState]: the game state feeds the whole grid,
         * so a 1 Hz tick inside it recomposed every cell every second. Only the clock text reads this.
         */
        val elapsedSeconds: StateFlow<Int> = _elapsedSeconds.asStateFlow()

        /** Undo snapshots, oldest first. Cleared whenever a new puzzle is dealt. */
        private val history = ArrayDeque<SudokuSnapshot>()

        /** Set when the player ever tries a digit that disagrees with the solution. */
        private var madeMistake = false

        /**
         * Set once the dealt puzzle's win has been written to stats and achievements.
         *
         * [restart] keeps the same givens and solution, so without this a player could
         * re-enter a solution they already know and farm wins, streaks and progress
         * achievements off one puzzle. The win overlay deals a fresh puzzle through
         * [playAgain] instead, so this only guards restart paths. Cleared only by
         * [newGame]: a fresh deal is a fresh record, a restart is not.
         */
        private var winRecorded = false

        /** Sequence numbers for answer-mode rejections, so repeats of one digit still animate. */
        private var rejectionAttempt = 0L

        private val _achievementsManager = MutableStateFlow<AchievementsManager?>(null)

        /** Loaded off the main thread in [init] and closed in [onCleared]. */
        val achievementsManager: StateFlow<AchievementsManager?> = _achievementsManager.asStateFlow()

        private val achievementsLoaded = CompletableDeferred<Unit>()

        private var saveJob: Job? = null
        private var generateJob: Job? = null
        private var ensureJob: Job? = null

        init {
            viewModelScope.launch {
                val statsSnapshot = withContext(io) { readAllSizeStats(statsRepository) }
                if (isActive) _sizeStats.value = statsSnapshot
                val manager =
                    try {
                        withContext(io) { loadAchievements(application, statsRepository) }
                    } finally {
                        achievementsLoaded.complete(Unit)
                    }
                if (!isActive) {
                    manager?.close()
                    return@launch
                }
                _achievementsManager.value = manager
                if (manager != null) {
                    withContext(io) { manager.checkExistingAchievements() }
                }
            }
            viewModelScope.launch {
                _uiState.collect { state ->
                    if (state.game != null) {
                        saveJob?.cancel()
                        saveJob =
                            viewModelScope.launch {
                                delay(SAVE_DEBOUNCE_MS)
                                writeInProgress()
                            }
                    }
                }
            }
        }

        override fun onCleared() {
            super.onCleared()
            ensureJob?.cancel()
            generateJob?.cancel()
            saveJob?.cancel()
            _achievementsManager.value?.close()
        }

        /** Flushes the in-progress game now (on pause); a finished game clears its slot. */
        fun saveInProgress() {
            saveJob?.cancel()
            viewModelScope.launch { writeInProgress() }
        }

        private suspend fun writeInProgress() {
            val game = _uiState.value.game ?: return
            // Snapshot on the main thread, write off it: a DataStore edit resumed on a
            // paused main looper (process backgrounding, tests) must not wedge the store.
            if (game.isWon || game.isGameOver) {
                val variant = game.variant
                withContext(io) { settingsStore.clearInProgress(variant) }
            } else {
                val saved = SavedSudokuGame(game, history.toList(), _elapsedSeconds.value, madeMistake)
                withContext(io) { settingsStore.saveInProgress(saved) }
            }
        }

        /**
         * Entry for the Game route: keeps a matching in-memory game, restores the saved
         * game for [config], or deals a new one. A saved game is restored only when its
         * size, difficulty and answer mode all match [config].
         */
        fun ensureGame(config: GameConfig) {
            if (_uiState.value.generating) return
            // A live game already in memory wins over whatever the route carries
            // (existing contract); the route config keys only the disk restore.
            if (_uiState.value.game != null) return
            ensureJob?.cancel()
            ensureJob =
                viewModelScope.launch {
                    val saved = withContext(io) { settingsStore.loadInProgress(config) }
                    if (_uiState.value.game != null || _uiState.value.generating) return@launch
                    if (saved == null) {
                        newGame(config)
                    } else {
                        history.clear()
                        history.addAll(saved.history)
                        // The saved flag, not the board: an erased wrong entry and an
                        // answer-mode rejection both leave the entries clean (see
                        // SavedSudokuGame.madeMistake), so re-deriving it here would
                        // hand back a no-mistakes game the player did not play.
                        madeMistake = saved.madeMistake
                        winRecorded = false
                        rejectionAttempt = 0
                        _elapsedSeconds.value = saved.elapsedSeconds
                        _uiState.value =
                            SudokuUiState(
                                game = saved.game,
                                canUndo = saved.history.isNotEmpty(),
                            )
                    }
                }
        }

        fun hasActiveGame(): Boolean = _uiState.value.game?.let { !it.isWon && !it.isGameOver } == true

        fun getStats(config: GameConfig) = statsRepository.getStats(config.size, config.difficulty)

        fun getSizeStats(size: BoardSize) = statsRepository.getSizeStats(size)

        /**
         * Deals a new puzzle for [config], replacing anything in progress.
         *
         * Generation is dispatched to [compute] and the board is blanked first, so the
         * screen shows a spinner instead of freezing while a 9x9 Expert is dug.
         */
        fun newGame(config: GameConfig) {
            ensureJob?.cancel()
            generateJob?.cancel()
            history.clear()
            madeMistake = false
            winRecorded = false
            rejectionAttempt = 0
            _elapsedSeconds.value = 0
            _uiState.value = SudokuUiState(generating = true)
            generateJob =
                viewModelScope.launch {
                    val puzzle =
                        withContext(compute) {
                            SudokuGenerator.generate(config.size, config.difficulty, Random.Default)
                        }
                    val updatedStats =
                        withContext(io) {
                            statsRepository.recordGamePlayed(config.size, config.difficulty)
                            readAllSizeStats(statsRepository)
                        }
                    _sizeStats.value = updatedStats
                    _uiState.value = SudokuUiState(game = SudokuGameState.from(puzzle, config.answerMode))
                }
        }

        /**
         * Moves the cursor to [index].
         *
         * Re-tapping the selected cell keeps it selected. Out-of-bounds indices are ignored.
         */
        override fun selectCell(index: Int) {
            mutate { if (index in -1 until it.size.cellCount) it.copy(selected = index) else it }
        }

        override fun toggleNotesMode() {
            mutate { it.copy(notesMode = !it.notesMode) }
        }

        /**
         * Writes [digit] into the selected cell, as a pencil mark when notes mode is on.
         *
         * What the tap *means* is decided by [AnswerMode.decide] — this only carries it out.
         */
        override fun enterDigit(digit: Int) {
            val game = _uiState.value.game ?: return
            when (val attempt = AnswerMode.decide(game, digit)) {
                is DigitAttempt.Ignore -> return
                is DigitAttempt.Reject -> {
                    madeMistake = true
                    rejectionAttempt++
                    mutate { state -> AnswerMode.applyRejection(state) }
                    _uiState.update { it.copy(rejectedDigit = RejectedDigit(attempt.digit, rejectionAttempt)) }
                    val updated = _uiState.value.game ?: return
                    if (updated.isGameOver) {
                        statsRepository.recordGameLost(updated.size, updated.difficulty)
                        _sizeStats.value = readAllSizeStats(statsRepository)
                    }
                }
                is DigitAttempt.Note -> {
                    pushHistory(game)
                    mutate { it.withNoteToggled(attempt.index, attempt.digit) }
                }
                is DigitAttempt.Erase -> {
                    pushHistory(game)
                    mutate { it.withEntryCleared(attempt.index) }
                }
                is DigitAttempt.Place -> {
                    pushHistory(game)
                    if (attempt.digit != game.solution[attempt.index]) madeMistake = true
                    mutate { it.withDigitPlaced(attempt.index, attempt.digit) }
                    checkWin()
                }
            }
        }

        override fun clearCell() {
            val game = _uiState.value.game ?: return
            val index = game.selected
            if (index !in 0 until game.size.cellCount || game.isGiven(index)) return
            if (game.isWon || game.isGameOver) return
            // Nothing to clear: pushing history here would leave an undo step that visibly
            // does nothing and count a move the player never made.
            if (game.entries[index] == 0 && game.notes[index] == 0) return
            pushHistory(game)
            mutate { it.withEntryCleared(index) }
        }

        /**
         * Fixes one cell, correcting a mistake before filling anything new.
         */
        override fun hint() {
            val game = _uiState.value.game ?: return
            if (game.isWon || game.isGameOver) return
            val index =
                game.wrongIndices().firstOrNull()
                    ?: game.selected.takeIf { it >= 0 && !game.isGiven(it) && game.valueAt(it) == 0 }
                    ?: game.blankIndices().firstOrNull()
                    ?: return

            pushHistory(game)
            mutate { state ->
                state
                    .withDigitPlaced(index, state.solution[index])
                    .copy(selected = index, hintsUsed = state.hintsUsed + 1)
            }
            checkWin()
        }

        /**
         * Steps the board back one move. A no-op once the game has ended.
         */
        override fun undo() {
            val game = _uiState.value.game ?: return
            if (game.isWon || game.isGameOver) return
            val snapshot = history.removeLastOrNull() ?: return
            mutate { it.copy(entries = snapshot.entries, notes = snapshot.notes, usedUndo = true) }
            _uiState.update { it.copy(canUndo = history.isNotEmpty()) }
        }

        /** Clears the player's work but keeps the same puzzle — and, in answer mode, refills lives. */
        override fun restart() {
            val game = _uiState.value.game ?: return
            history.clear()
            madeMistake = false
            rejectionAttempt = 0
            _elapsedSeconds.value = 0
            _uiState.value =
                SudokuUiState(
                    game =
                        game.copy(
                            entries = List(game.size.cellCount) { 0 },
                            notes = List(game.size.cellCount) { 0 },
                            selected = -1,
                            moveCount = 0,
                            hintsUsed = 0,
                            isWon = false,
                            usedUndo = false,
                            livesRemaining = ANSWER_MODE_LIVES,
                        ),
                )
        }

        /**
         * Deals a new puzzle with the settings the current one was dealt with.
         */
        override fun playAgain() {
            val game = _uiState.value.game ?: return
            newGame(GameConfig(game.size, game.difficulty, game.answerMode))
        }

        /** Abandons an unfinished puzzle, which breaks the win streak for that variant. */
        override fun giveUp() {
            ensureJob?.cancel()
            generateJob?.cancel()
            saveJob?.cancel()
            val game = _uiState.value.game
            if (game == null) {
                _uiState.value = SudokuUiState()
                return
            }
            if (!game.isWon && !game.isGameOver) {
                statsRepository.recordGameLost(game.size, game.difficulty)
                _sizeStats.value = readAllSizeStats(statsRepository)
            }
            history.clear()
            _elapsedSeconds.value = 0
            _uiState.value = SudokuUiState()
            viewModelScope.launch(io) { settingsStore.clearInProgress(game.variant) }
        }

        fun incrementTimer() {
            val game = _uiState.value.game ?: return
            if (game.isWon || game.isGameOver) return
            _elapsedSeconds.update { it + 1 }
        }

        fun dismissAchievementNotification() {
            _achievementsManager.value?.dismissNotification()
        }

        /**
         * The one place a win is recorded, so stats and achievements can never disagree about what
         * happened. Every path that can complete the grid ends up here.
         */
        private fun checkWin() {
            val game = _uiState.value.game ?: return
            if (game.isWon || !game.isComplete) return
            mutate { it.copy(isWon = true, selected = -1) }

            // The board still shows its win on a restart replay; only the recording is once-only.
            if (winRecorded) return
            winRecorded = true
            val elapsed = _elapsedSeconds.value
            val mistakeMade = madeMistake
            statsRepository.recordGameWon(game.size, game.difficulty, elapsed)
            _sizeStats.value = readAllSizeStats(statsRepository)
            val manager = _achievementsManager.value
            if (manager != null) {
                reportWinAchievements(manager, statsRepository, game, elapsed, mistakeMade)
            } else {
                viewModelScope.launch {
                    achievementsLoaded.await()
                    val loaded = _achievementsManager.value ?: return@launch
                    reportWinAchievements(loaded, statsRepository, game, elapsed, mistakeMade)
                }
            }
        }

        private fun pushHistory(game: SudokuGameState) {
            history.addLast(SudokuSnapshot(game.entries, game.notes))
            if (history.size > MAX_HISTORY) history.removeFirst()
            _uiState.update { it.copy(canUndo = true) }
        }

        private inline fun mutate(transform: (SudokuGameState) -> SudokuGameState) {
            _uiState.update { state ->
                val game = state.game ?: return@update state
                state.copy(game = transform(game))
            }
        }

        private companion object {
            const val TAG = "SudokuViewModel"

            /**
             * Undo depth. A snapshot is two lists of at most 144 ints, so this is a few hundred KB at
             * worst — bounded mainly so a long session cannot grow without limit.
             */
            const val MAX_HISTORY = 200
            const val SAVE_DEBOUNCE_MS = 300L
        }
    }

private fun loadAchievements(
    application: Application,
    statsRepository: SudokuStatsRepository,
): SudokuAchievementsManager? =
    try {
        val json =
            application.assets
                .open("achievements.json")
                .bufferedReader()
                .use { it.readText() }
        SudokuAchievementsManager(application, json, statsRepository)
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        Log.error("SudokuViewModel", "Failed to read achievements.json", e)
        null
    } catch (e: SerializationException) {
        Log.error("SudokuViewModel", "Failed to parse achievements.json", e)
        null
    }

private fun readAllSizeStats(statsRepository: SudokuStatsRepository): Map<BoardSize, GameStats> =
    BoardSize.entries.associateWith { statsRepository.getSizeStats(it) }

private fun reportWinAchievements(
    manager: AchievementsManager,
    statsRepository: SudokuStatsRepository,
    game: SudokuGameState,
    elapsed: Int,
    madeMistake: Boolean,
) {
    manager.onAchievementUnlocked("first_win")
    if (game.size == BoardSize.NINE) {
        manager.onAchievementUnlocked("win_nine")
        if (game.hintsUsed == 0) manager.onAchievementUnlocked("no_hints")
        if (elapsed < SudokuAchievementsManager.SPEED_SECONDS) {
            manager.onAchievementUnlocked("speed_nine")
        }
    }
    if (game.difficulty == Difficulty.EXPERT) {
        manager.onAchievementUnlocked("win_expert")
    }
    if (!madeMistake) manager.onAchievementUnlocked("no_mistakes")
    if (BoardSize.entries.all { statsRepository.getSizeStats(it).gamesWon > 0 }) {
        manager.onAchievementUnlocked("every_size")
    }
    val totalWins = statsRepository.getTotalGamesWon()
    manager.onProgressUpdated("wins_10", totalWins)
    manager.onProgressUpdated("wins_50", totalWins)
    manager.onProgressUpdated("win_streak_5", statsRepository.getBestWinStreak())
}

private fun SudokuGameState.withDigitPlaced(
    index: Int,
    digit: Int,
): SudokuGameState =
    copy(
        entries = entries.replacing(index, digit),
        notes = notesAfterPlacement(index, digit),
        moveCount = moveCount + 1,
    )

private fun SudokuGameState.withNoteToggled(
    index: Int,
    digit: Int,
): SudokuGameState {
    val bit = 1 shl (digit - 1)
    return copy(
        notes = notes.replacing(index, notes[index] xor bit),
        entries = entries.replacing(index, 0),
        moveCount = moveCount + 1,
    )
}

private fun SudokuGameState.withEntryCleared(index: Int): SudokuGameState =
    copy(
        entries = entries.replacing(index, 0),
        notes = notes.replacing(index, 0),
        moveCount = moveCount + 1,
    )

/**
 * The note masks after [digit] is written at [index]: the cell's own marks go, and the
 * digit stops being a candidate in every cell that shares its row, column or box.
 */
private fun SudokuGameState.notesAfterPlacement(
    index: Int,
    digit: Int,
): List<Int> {
    val clear = (1 shl (digit - 1)).inv()
    val row = index / size.side
    val col = index % size.side
    val box = size.boxOf(index)
    return notes.mapIndexed { other, mask ->
        when {
            other == index -> 0
            other / size.side == row ||
                other % size.side == col ||
                size.boxOf(other) == box -> mask and clear
            else -> mask
        }
    }
}

/** [this] with [index] replaced by [value]. */
private fun List<Int>.replacing(
    index: Int,
    value: Int,
): List<Int> = toMutableList().also { it[index] = value }
