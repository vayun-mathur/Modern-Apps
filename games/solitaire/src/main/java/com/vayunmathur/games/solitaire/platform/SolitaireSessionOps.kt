package com.vayunmathur.games.solitaire.platform

import android.app.Application
import androidx.lifecycle.viewModelScope
import com.vayunmathur.games.solitaire.data.CardColorScheme
import com.vayunmathur.games.solitaire.data.GameConfig
import com.vayunmathur.games.solitaire.data.GameMode
import com.vayunmathur.games.solitaire.data.SolitaireProgressCodec
import com.vayunmathur.games.solitaire.data.SolitaireStatsRepository
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import java.io.IOException

private const val SESSION_TAG = "SolitaireViewModel"
private const val SPEED_DEMON_SECONDS = 180
private const val SAVE_DEBOUNCE_MS = 300L

/** Updates the card suit colour scheme immediately and persists it off the main thread. */
fun SolitaireViewModel.setCardColorScheme(scheme: CardColorScheme) {
    userSetCardColorScheme = true
    cardColorSchemeInternal.value = scheme
    viewModelScope.launch(io) { settingsRepository.setCardColorScheme(scheme) }
}

/** Dismisses the currently visible achievement toast, if any. */
fun SolitaireViewModel.dismissAchievementNotification() {
    achievementsManagerInternal.value?.dismissNotification()
}

/** Returns whether an unfinished game is currently active in memory. */
fun SolitaireViewModel.hasActiveGame(): Boolean =
    with(uiStateInternal.value) {
        when (gameMode) {
            GameMode.KLONDIKE -> klondike?.isWon == false
            GameMode.SPIDER -> spider?.isWon == false
            GameMode.FREECELL -> freeCell?.isWon == false
            GameMode.PYRAMID -> pyramid?.isWon == false
            null -> false
        }
    }

/** The config of the currently active game, for restart / play-again. */
fun SolitaireViewModel.currentConfig(): GameConfig =
    with(uiStateInternal.value) {
        when (gameMode) {
            GameMode.KLONDIKE ->
                klondike?.let {
                    GameConfig(drawMode = it.drawMode, klondikeDifficulty = it.difficulty)
                }
            GameMode.SPIDER -> spider?.let { GameConfig(spiderSuits = it.suitCount) }
            GameMode.PYRAMID -> pyramid?.let { GameConfig(relaxed = it.relaxed) }
            else -> null
        } ?: GameConfig()
    }

/**
 * Entry for the Game route: keeps a matching in-memory game, restores the saved
 * game for [mode], or deals a new one.
 */
fun SolitaireViewModel.ensureMode(mode: GameMode) {
    if (uiStateInternal.value.gameMode == mode) return
    val saved = inProgress.load(mode)
    if (saved == null) {
        selectMode(mode)
    } else {
        winRecorded = false
        clearMotion()
        cardPositions.clear()
        uiStateInternal.value = saved
        resumableModeInternal.value = mode
    }
}

/** Advances the active game's elapsed timer by one second when not won. */
fun SolitaireViewModel.incrementTimer() {
    uiStateInternal.update { state ->
        when (state.gameMode) {
            GameMode.KLONDIKE -> state.copy(klondike = state.klondike?.tick())
            GameMode.SPIDER -> state.copy(spider = state.spider?.tick())
            GameMode.FREECELL -> state.copy(freeCell = state.freeCell?.tick())
            GameMode.PYRAMID -> state.copy(pyramid = state.pyramid?.tick())
            null -> state
        }
    }
}

/** Flushes the in-progress game immediately (on pause/stop/clear); a won game clears its slot. */
fun SolitaireViewModel.saveInProgress() {
    saveJob?.cancel()
    writeInProgress()
}

internal fun SolitaireViewModel.scheduleSaveInProgress() {
    saveJob?.cancel()
    saveJob =
        viewModelScope.launch {
            delay(SAVE_DEBOUNCE_MS)
            val snapshot = uiStateInternal.value
            withContext(io) { persistSnapshot(snapshot) }
        }
}

internal fun SolitaireViewModel.writeInProgress() {
    persistSnapshot(uiStateInternal.value)
}

private fun SolitaireViewModel.persistSnapshot(state: com.vayunmathur.games.solitaire.data.SolitaireUiState) {
    val mode = state.gameMode ?: return
    if (SolitaireProgressCodec.isWon(state)) {
        inProgress.clear(mode)
    } else {
        inProgress.save(state)
    }
}

internal fun SolitaireViewModel.hydrateAsync(application: Application) {
    viewModelScope.launch {
        val (savedScheme, savedMode) =
            withContext(io) {
                SolitaireDealSource.tables(application)
                settingsRepository.getCardColorScheme() to inProgress.lastActiveMode()
            }
        if (!userSetCardColorScheme) {
            cardColorSchemeInternal.value = savedScheme
        }
        if (uiStateInternal.value.gameMode == null && resumableModeInternal.value == null) {
            resumableModeInternal.value = savedMode
        }
        val manager = withContext(io) { loadAchievements(application, statsRepository) }
        if (!isActive) {
            manager?.close()
            return@launch
        }
        achievementsManagerInternal.value = manager
        if (manager != null) {
            withContext(io) { manager.checkExistingAchievements() }
        }
    }
}

private fun loadAchievements(
    application: Application,
    statsRepository: SolitaireStatsRepository,
): SolitaireAchievementsManager? =
    try {
        val json =
            application.assets
                .open("achievements.json")
                .bufferedReader()
                .use { it.readText() }
        SolitaireAchievementsManager(application, json, statsRepository)
    } catch (e: IOException) {
        Log.error(SESSION_TAG, "Failed to read achievements.json", e)
        null
    } catch (e: SerializationException) {
        Log.error(SESSION_TAG, "Failed to parse achievements.json", e)
        null
    }

internal fun SolitaireViewModel.saveHistory() {
    val state = uiStateInternal.value
    val current: Any =
        when (state.gameMode) {
            GameMode.KLONDIKE -> state.klondike ?: return
            GameMode.SPIDER -> state.spider ?: return
            GameMode.FREECELL -> state.freeCell ?: return
            GameMode.PYRAMID -> state.pyramid ?: return
            null -> return
        }
    uiStateInternal.update { it.copy(history = it.history + current) }
}

internal fun SolitaireViewModel.onGameWon(
    mode: GameMode,
    timeSeconds: Int,
    usedUndo: Boolean,
) {
    if (winRecorded) return
    winRecorded = true
    resumableModeInternal.value = null
    statsRepository.recordGameWon(mode, currentVariant(), timeSeconds)
    inProgress.clear(mode)
    val manager = achievementsManagerInternal.value ?: return
    manager.onAchievementUnlocked("first_win")
    when (mode) {
        GameMode.KLONDIKE -> {
            manager.onAchievementUnlocked("klondike_first")
            if (timeSeconds < SPEED_DEMON_SECONDS) {
                manager.onAchievementUnlocked("speed_demon")
            }
        }
        GameMode.SPIDER -> manager.onAchievementUnlocked("spider_first")
        GameMode.FREECELL -> manager.onAchievementUnlocked("freecell_first")
        GameMode.PYRAMID -> manager.onAchievementUnlocked("pyramid_first")
    }
    if (!usedUndo) manager.onAchievementUnlocked("no_undo")
    val totalWins = statsRepository.getTotalGamesWon()
    manager.onProgressUpdated("wins_10", totalWins)
    manager.onProgressUpdated("wins_50", totalWins)
    manager.onProgressUpdated("win_streak_5", statsRepository.getBestWinStreak())
}
