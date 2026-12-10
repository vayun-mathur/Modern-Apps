package com.vayunmathur.games.solitaire.platform

import android.app.Application
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.games.solitaire.data.Card
import com.vayunmathur.games.solitaire.data.CardColorScheme
import com.vayunmathur.games.solitaire.data.FreeCellState
import com.vayunmathur.games.solitaire.data.GameConfig
import com.vayunmathur.games.solitaire.data.GameMode
import com.vayunmathur.games.solitaire.data.GameStats
import com.vayunmathur.games.solitaire.data.InProgressGame
import com.vayunmathur.games.solitaire.data.KlondikeState
import com.vayunmathur.games.solitaire.data.PyramidState
import com.vayunmathur.games.solitaire.data.SolitaireUiState
import com.vayunmathur.games.solitaire.data.SolitaireStatsRepository
import com.vayunmathur.games.solitaire.data.SolitaireSettingsRepository
import com.vayunmathur.games.solitaire.data.SolitaireProgressCodec
import com.vayunmathur.games.solitaire.data.SpiderState
import com.vayunmathur.library.util.AchievementsManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The stack under the finger. [offset] is the leading card's current top-left and [startPos]
 * where it was picked up, both in root coordinates. The carried cards stay in game state at
 * [pileId] from [startIndex] until the drop, and the board hides them there so the only copy
 * on screen is the one the motion layer draws under the finger.
 */
data class DragInfo(
    val cards: List<Card>,
    val sourceId: String,
    val offset: Offset = Offset.Zero,
    val startPos: Offset = Offset.Zero,
    val cardSize: IntSize = IntSize.Zero,
    val pileId: String = "",
    val startIndex: Int = 0,
) {
    /** Where the carried cards live while they are carried. */
    val range: PileRange get() = PileRange(pileId, startIndex, cards)
}

/** ViewModel owning solitaire game, drag, and flight state and variant rules. */
class SolitaireViewModel(application: Application) : AndroidViewModel(application), SolitaireActions {
    internal val uiStateInternal = MutableStateFlow(SolitaireUiState())
    val uiState: StateFlow<SolitaireUiState> = uiStateInternal.asStateFlow()

    internal val dragInfoInternal = MutableStateFlow<DragInfo?>(null)
    override val dragInfo: StateFlow<DragInfo?> = dragInfoInternal.asStateFlow()

    internal val flightsInternal = MutableStateFlow<List<CardFlight>>(emptyList())
    override val flights: StateFlow<List<CardFlight>> = flightsInternal.asStateFlow()

    /** Ids for [flights]; never reused, so a late landing can never touch a newer flight. */
    internal var nextFlightId = 0L

    /** The auto-complete hop the run is waiting on, or null. */
    internal var autoCompleteFlightId: Long? = null

    /** Taps on cards that were still in the air, replayed as their flights land. */
    internal val queuedTaps = ArrayDeque<QueuedTap>()

    /** Card size last laid out, for flights launched without a gesture (auto-complete). */
    internal var lastCardSize: IntSize = IntSize.Zero

    internal val autoCompleteRunningInternal = MutableStateFlow(false)
    override val autoCompleteRunning: StateFlow<Boolean> = autoCompleteRunningInternal.asStateFlow()

    internal val selectedSourceInternal = MutableStateFlow<String?>(null)
    override val selectedSourceId: StateFlow<String?> = selectedSourceInternal.asStateFlow()

    /**
     * Last laid-out root position per card, fed by the boards. Bounded by the 52
     * unique cards; entries from a previous deal are dropped on mode switch and
     * re-registered as piles lay out, so a stale entry never survives a new game.
     */
    internal val cardPositions = mutableMapOf<Card, Offset>()
    override fun registerCardPosition(card: Card, position: Offset, size: IntSize) {
        cardPositions[card] = position
        if (size.width > 0 && size.height > 0) lastCardSize = size
    }

    internal val statsRepository = SolitaireStatsRepository(application)
    internal val settingsRepository = SolitaireSettingsRepository(application)
    override val dropTargets: MutableMap<String, Rect> = mutableMapOf()

    private val _cardColorScheme = MutableStateFlow(settingsRepository.getCardColorScheme())
    val cardColorScheme: StateFlow<CardColorScheme> = _cardColorScheme.asStateFlow()

    fun setCardColorScheme(scheme: CardColorScheme) {
        settingsRepository.setCardColorScheme(scheme)
        _cardColorScheme.value = scheme
    }

    val achievementsManager: AchievementsManager = run {
        val json = application.assets.open("achievements.json")
            .bufferedReader().readText()
        SolitaireAchievementsManager(application, json, statsRepository)
    }

    init {
        achievementsManager.checkExistingAchievements()
        viewModelScope.launch { uiState.collect { scheduleSaveInProgress() } }
    }

    internal var winRecorded = false

    internal val inProgress = InProgressGame(application)
    private var saveJob: Job? = null

    private fun scheduleSaveInProgress() {
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(SAVE_DEBOUNCE_MS)
            writeInProgress()
        }
    }

    /** Flushes the in-progress game now (on pause); a won game clears its slot. */
    fun saveInProgress() {
        saveJob?.cancel()
        writeInProgress()
    }

    private fun writeInProgress() {
        val state = uiStateInternal.value
        val mode = state.gameMode ?: return
        if (SolitaireProgressCodec.isWon(state)) inProgress.clear(mode) else inProgress.save(state)
    }

    /**
     * Entry for the Game route: keeps a matching in-memory game, restores the saved
     * game for [mode], or deals a new one.
     */
    fun ensureMode(mode: GameMode) {
        if (uiStateInternal.value.gameMode == mode) return
        val saved = inProgress.load(mode)
        if (saved == null) {
            selectMode(mode)
        } else {
            winRecorded = false
            clearMotion()
            cardPositions.clear()
            uiStateInternal.value = saved
        }
    }

    fun getStats(mode: GameMode): GameStats = statsRepository.getModeStats(mode)

    fun hasActiveGame(): Boolean = with(uiStateInternal.value) {
        when (gameMode) {
            GameMode.KLONDIKE -> klondike?.isWon == false
            GameMode.SPIDER -> spider?.isWon == false
            GameMode.FREECELL -> freeCell?.isWon == false
            GameMode.PYRAMID -> pyramid?.isWon == false
            null -> false
        }
    }

    fun selectMode(mode: GameMode, config: GameConfig = GameConfig()) {
        winRecorded = false
        inProgress.clear(mode)
        clearMotion()
        cardPositions.clear()
        when (mode) {
            GameMode.KLONDIKE -> newKlondikeGame(config)
            GameMode.SPIDER -> newSpiderGame(config)
            GameMode.FREECELL -> newFreeCellGame()
            GameMode.PYRAMID -> newPyramidGame(config)
        }
    }

    /** The config of the currently active game, for restart / play-again. */
    fun currentConfig(): GameConfig = with(uiStateInternal.value) {
        when (gameMode) {
            GameMode.KLONDIKE -> klondike?.let {
                GameConfig(drawMode = it.drawMode, klondikeDifficulty = it.difficulty)
            }
            GameMode.SPIDER -> spider?.let { GameConfig(spiderSuits = it.suitCount) }
            GameMode.PYRAMID -> pyramid?.let { GameConfig(relaxed = it.relaxed) }
            else -> null
        } ?: GameConfig()
    }

    override fun giveUp() {
        clearMotion()
        val state = uiStateInternal.value
        val mode = state.gameMode ?: return
        if (!SolitaireProgressCodec.isWon(state)) {
            statsRepository.recordGameLost(mode, currentVariant())
        }
        winRecorded = false
        uiStateInternal.value = SolitaireUiState()
        inProgress.clear(mode)
    }

    // --- Klondike ---
    // Public game operations live as extensions in SolitaireKlondikeOps.kt.

    override fun drawFromStock() {
        // Input mid-run stops the run where it is; the board stays playable.
        if (autoCompleteRunningInternal.value) { stopAutoComplete(); return }
        drawFromStockImpl()
    }

    override fun klondikeAutoComplete() = requestAutoCompleteImpl()

    // --- Spider ---
    // Public game operations live as extensions in SolitaireSpiderOps.kt.

    override fun dealSpiderStock() = dealSpiderStockImpl()

    // --- FreeCell ---
    // Public game operations live as extensions in SolitaireFreeCellOps.kt.

    // --- Pyramid ---
    // Public game operations live as extensions in SolitairePyramidOps.kt.

    /**
     * Tap a card in the pyramid or on the waste. If it forms a valid pair with
     * the current selection (both exposed, or an exposed card plus a card it is
     * the sole cover of), both are removed. Kings (value 13) are removed on their
     * own. Otherwise an exposed tap becomes the new selection.
     */
    override fun pyramidTapCard(id: String) = pyramidTapCardImpl(id)

    override fun pyramidDealStock() = pyramidDealStockImpl()

    // --- Shared ---
    // Drag/drop/auto-move bodies live in SolitaireDragOps.kt; these keep the public/interface API.

    // --- Tap to move (auto) ---

    override fun autoMove(sourceId: String) = autoMoveImpl(sourceId)

    override fun requestAutoMove(sourceId: String, startPos: Offset, cardSize: IntSize): Boolean {
        if (autoCompleteRunningInternal.value) { stopAutoComplete(); return false }
        return requestFlightImpl(sourceId, startPos, cardSize)
    }

    override fun landFlight(id: Long) = landFlightImpl(id)

    override fun selectCard(sourceId: String) = selectCardImpl(sourceId)

    override fun moveSelectedCardTo(targetId: String): Boolean = moveSelectedCardToImpl(targetId)

    /**
     * Starts a drag from [sourceId], deriving the carried cards from current state.
     * Returns false (and starts nothing) when that source holds no card.
     */
    override fun startDrag(
        sourceId: String,
        startPos: Offset,
        cardSize: IntSize,
    ): Boolean {
        if (autoCompleteRunningInternal.value) { stopAutoComplete(); return false }
        return startDragImpl(sourceId, startPos, cardSize)
    }

    override fun updateDrag(offset: Offset) = updateDragImpl(offset)

    override fun endDrag(dropOffset: Offset, cardSize: IntSize) =
        endDragImpl(dropOffset, cardSize)

    override fun cancelDrag() = cancelDragImpl()

    override fun undo() {
        clearMotion()
        val state = uiStateInternal.value
        val history = state.history
        if (history.isEmpty()) return
        val prev = history.last()
        val newHistory = history.dropLast(1)
        // The clock is session time, not board position: undoing a move takes
        // back the move (and its move count) but must not turn back the timer,
        // or a player could refund thinking time into a best time. Like
        // usedUndo, the live elapsed seconds are carried over the snapshot.
        when (prev) {
            is KlondikeState -> uiStateInternal.update {
                it.copy(
                    klondike = prev.copy(
                        usedUndo = true,
                        elapsedSeconds = state.klondike?.elapsedSeconds ?: prev.elapsedSeconds,
                    ),
                    history = newHistory,
                )
            }
            is SpiderState -> uiStateInternal.update {
                it.copy(
                    spider = prev.copy(
                        usedUndo = true,
                        elapsedSeconds = state.spider?.elapsedSeconds ?: prev.elapsedSeconds,
                    ),
                    history = newHistory,
                )
            }
            is FreeCellState -> uiStateInternal.update {
                it.copy(
                    freeCell = prev.copy(
                        usedUndo = true,
                        elapsedSeconds = state.freeCell?.elapsedSeconds ?: prev.elapsedSeconds,
                    ),
                    history = newHistory,
                )
            }
            is PyramidState -> uiStateInternal.update {
                it.copy(
                    pyramid = prev.copy(
                        usedUndo = true,
                        elapsedSeconds = state.pyramid?.elapsedSeconds ?: prev.elapsedSeconds,
                    ),
                    history = newHistory,
                )
            }
        }
    }

    override fun restart() {
        val mode = uiStateInternal.value.gameMode ?: return
        selectMode(mode, currentConfig())
    }

    fun incrementTimer() {
        uiStateInternal.update { state ->
            when (state.gameMode) {
                GameMode.KLONDIKE -> state.copy(
                    klondike = state.klondike?.tick(),
                )
                GameMode.SPIDER -> state.copy(
                    spider = state.spider?.tick(),
                )
                GameMode.FREECELL -> state.copy(
                    freeCell = state.freeCell?.tick(),
                )
                GameMode.PYRAMID -> state.copy(
                    pyramid = state.pyramid?.tick(),
                )
                null -> state
            }
        }
    }

    fun dismissAchievementNotification() {
        achievementsManager.dismissNotification()
    }

    internal fun saveHistory() {
        val state = uiStateInternal.value
        val current: Any = when (state.gameMode) {
            GameMode.KLONDIKE -> state.klondike ?: return
            GameMode.SPIDER -> state.spider ?: return
            GameMode.FREECELL -> state.freeCell ?: return
            GameMode.PYRAMID -> state.pyramid ?: return
            null -> return
        }
        uiStateInternal.update { it.copy(history = it.history + current) }
    }

    internal fun onGameWon(mode: GameMode, timeSeconds: Int, usedUndo: Boolean) {
        if (winRecorded) return
        winRecorded = true
        statsRepository.recordGameWon(mode, currentVariant(), timeSeconds)
        achievementsManager.onAchievementUnlocked("first_win")
        when (mode) {
            GameMode.KLONDIKE -> {
                achievementsManager.onAchievementUnlocked("klondike_first")
                if (timeSeconds < SPEED_DEMON_SECONDS) {
                    achievementsManager.onAchievementUnlocked("speed_demon")
                }
            }
            GameMode.SPIDER -> achievementsManager.onAchievementUnlocked("spider_first")
            GameMode.FREECELL -> achievementsManager.onAchievementUnlocked("freecell_first")
            GameMode.PYRAMID -> achievementsManager.onAchievementUnlocked("pyramid_first")
        }
        if (!usedUndo) achievementsManager.onAchievementUnlocked("no_undo")
        val totalWins = statsRepository.getTotalGamesWon()
        achievementsManager.onProgressUpdated("wins_10", totalWins)
        achievementsManager.onProgressUpdated("wins_50", totalWins)
        achievementsManager.onProgressUpdated("win_streak_5", statsRepository.getBestWinStreak())
    }

    /** Constants for SolitaireViewModel. */
    companion object {
        /** Klondike win under three minutes earns the speed achievement. */
        private const val SPEED_DEMON_SECONDS = 180
        private const val SAVE_DEBOUNCE_MS = 300L
    }
}

/** The stats variant key of the active game ("" without one). */
internal fun SolitaireViewModel.currentVariant(): String = with(uiStateInternal.value) {
    when (gameMode) {
        GameMode.KLONDIKE -> klondike?.variant
        GameMode.SPIDER -> spider?.variant
        GameMode.FREECELL -> freeCell?.variant
        GameMode.PYRAMID -> pyramid?.variant
        null -> null
    } ?: ""
}
