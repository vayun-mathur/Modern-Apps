package com.vayunmathur.games.sudoku.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.IOException

private const val DATASTORE_TAG = "SudokuDataStore"
private const val CODEC_TAG = "SudokuProgressCodec"

private val Context.dataStore by preferencesDataStore(
    name = "settings",
    corruptionHandler =
        ReplaceFileCorruptionHandler { ex ->
            Log.error(DATASTORE_TAG, "Sudoku preferences corrupted; resetting to defaults", ex)
            emptyPreferences()
        },
)

/** A sudoku game left in progress: board, undo snapshots and clock, saved per variant. */
data class SavedSudokuGame(
    val game: SudokuGameState,
    val history: List<SudokuSnapshot>,
    val elapsedSeconds: Int,
    /**
     * Whether the player has ever entered or been refused a wrong digit in this game.
     *
     * Saved explicitly rather than re-derived from the board on restore: an erased,
     * undone or hint-corrected wrong entry leaves no trace in [SudokuGameState.entries],
     * and an answer-mode rejection never lands there at all, so the board alone cannot
     * say whether the `no_mistakes` achievement is still earnable.
     */
    val madeMistake: Boolean = false,
)

private data class DecodedBoards(
    val givens: List<Int>,
    val solution: List<Int>,
    val entries: List<Int>,
    val notes: List<Int>,
)

private data class DecodedCounters(
    val selected: Int,
    val elapsed: Int,
    val moveCount: Int,
    val hintsUsed: Int,
)

/**
 * Compact JSON for [SavedSudokuGame], following the pipes/unblockjam codec approach:
 * flat int arrays for every board list, a version tag, and strict validation on decode.
 * A save that does not fit [GameConfig] (size, difficulty or answer mode changed, a list
 * of the wrong length, a digit out of range, a solution that is not a legal completed
 * grid, a given contradicting the solution, a board already complete) decodes to null
 * and the game starts fresh.
 */
object SudokuProgressCodec {
    private const val VERSION = 1

    fun encode(saved: SavedSudokuGame): String {
        val game = saved.game
        return buildJsonObject {
            put("v", VERSION)
            put("size", game.size.name)
            put("difficulty", game.difficulty.name)
            put("answerMode", game.answerMode)
            put("elapsed", saved.elapsedSeconds)
            put("givens", ints(game.givens))
            put("solution", ints(game.solution))
            put("entries", ints(game.entries))
            put("notes", ints(game.notes))
            put("selected", game.selected)
            put("notesMode", game.notesMode)
            put("moveCount", game.moveCount)
            put("hintsUsed", game.hintsUsed)
            put("usedUndo", game.usedUndo)
            put("madeMistake", saved.madeMistake)
            put("lives", game.livesRemaining)
            put(
                "h",
                JsonArray(
                    saved.history.map { snap ->
                        buildJsonObject {
                            put("e", ints(snap.entries))
                            put("n", ints(snap.notes))
                        }
                    },
                ),
            )
        }.toString()
    }

    fun decode(
        json: String,
        config: GameConfig,
    ): SavedSudokuGame? =
        try {
            decodeOrNull(json, config)
        } catch (e: SerializationException) {
            Log.error(CODEC_TAG, "Dropping malformed saved sudoku JSON", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.error(CODEC_TAG, "Dropping invalid saved sudoku payload", e)
            null
        } catch (e: NoSuchElementException) {
            Log.error(CODEC_TAG, "Dropping incomplete saved sudoku payload", e)
            null
        }

    private fun decodeOrNull(
        json: String,
        config: GameConfig,
    ): SavedSudokuGame? {
        val root = Json.parseToJsonElement(json).jsonObject
        if (!matchesConfig(root, config)) return null
        val size = config.size
        val boards = decodeBoards(root, size) ?: return null
        val counters = decodeCounters(root, size) ?: return null
        val history = decodeHistory(root, size) ?: return null
        val game =
            SudokuGameState(
                size = size,
                difficulty = config.difficulty,
                givens = boards.givens,
                solution = boards.solution,
                entries = boards.entries,
                notes = boards.notes,
                selected = counters.selected,
                notesMode = root.booleanField("notesMode"),
                moveCount = counters.moveCount,
                hintsUsed = counters.hintsUsed,
                isWon = false,
                usedUndo = root.booleanField("usedUndo"),
                answerMode = config.answerMode,
                livesRemaining = root.getValue("lives").jsonPrimitive.int,
            )
        if (!isRestorable(game, history)) return null
        // Saves written before the flag existed carry no trace of an erased mistake;
        // the best they can offer is a wrong entry still on the board.
        val madeMistake =
            root["madeMistake"]
                ?.jsonPrimitive
                ?.content
                ?.toBooleanStrict()
                ?: boards.entries.indices.any {
                    boards.entries[it] != 0 && boards.entries[it] != boards.solution[it]
                }
        return SavedSudokuGame(game, history, counters.elapsed, madeMistake)
    }

    private fun decodeCounters(
        root: JsonObject,
        size: BoardSize,
    ): DecodedCounters? {
        val selected = root.getValue("selected").jsonPrimitive.int
        val elapsed = root.getValue("elapsed").jsonPrimitive.int
        val moveCount = root.getValue("moveCount").jsonPrimitive.int
        val hintsUsed = root.getValue("hintsUsed").jsonPrimitive.int
        val valid =
            selected in -1 until size.cellCount &&
                elapsed >= 0 &&
                moveCount >= 0
        return if (valid && hintsUsed >= 0) DecodedCounters(selected, elapsed, moveCount, hintsUsed) else null
    }

    private fun matchesConfig(
        root: JsonObject,
        config: GameConfig,
    ): Boolean {
        if (root["v"]?.jsonPrimitive?.int != VERSION) return false
        val size = BoardSize.valueOf(root.getValue("size").jsonPrimitive.content)
        val difficulty = Difficulty.valueOf(root.getValue("difficulty").jsonPrimitive.content)
        val answerMode = root.booleanField("answerMode")
        return size == config.size && difficulty == config.difficulty && answerMode == config.answerMode
    }

    private fun decodeBoards(
        root: JsonObject,
        size: BoardSize,
    ): DecodedBoards? {
        val cells = size.cellCount
        val givens = ints(root, "givens", cells) ?: return null
        val solution = ints(root, "solution", cells) ?: return null
        val entries = ints(root, "entries", cells) ?: return null
        val notes = ints(root, "notes", cells) ?: return null
        val decoded = DecodedBoards(givens, solution, entries, notes)
        return decoded.takeIf { isValidBoards(size, it) }
    }

    private fun isValidBoards(
        size: BoardSize,
        boards: DecodedBoards,
    ): Boolean {
        val maxMask = (1 shl size.side) - 1
        val rangesOk =
            boards.givens.all { it in 0..size.side } &&
                boards.solution.all { it in 1..size.side } &&
                boards.entries.all { it in 0..size.side } &&
                boards.notes.all { it in 0..maxMask }
        if (!rangesOk) return false
        // The solution must be a legal completed grid and every given must agree with it.
        if (!isLegalSolution(size, boards.solution)) return false
        return boards.givens.indices.none {
            boards.givens[it] != 0 && boards.givens[it] != boards.solution[it]
        }
    }

    private fun decodeHistory(
        root: JsonObject,
        size: BoardSize,
    ): List<SudokuSnapshot>? {
        val cells = size.cellCount
        val maxMask = (1 shl size.side) - 1
        return root.getValue("h").jsonArray.map { element ->
            val obj = element.jsonObject
            val e = obj.getValue("e").jsonArray.map { it.jsonPrimitive.int }
            val n = obj.getValue("n").jsonArray.map { it.jsonPrimitive.int }
            if (e.size != cells || n.size != cells) return null
            if (e.any { it !in 0..size.side } || n.any { it !in 0..maxMask }) return null
            SudokuSnapshot(e, n)
        }
    }

    private fun isRestorable(
        game: SudokuGameState,
        history: List<SudokuSnapshot>,
    ): Boolean {
        // A finished board is not an in-progress game. Completion sets isWon the
        // moment the last digit lands and the writer clears the slot instead of saving.
        if (game.isComplete || game.isGameOver || game.livesRemaining !in 0..ANSWER_MODE_LIVES) {
            return false
        }
        // In answer mode a wrong digit is rejected and never placed, so every
        // entry a legitimate writer saves — on the board or in an undo snapshot —
        // agrees with the solution.
        if (game.answerMode && hasWrongAnswerModeEntry(game, history)) {
            return false
        }
        return true
    }

    private fun hasWrongAnswerModeEntry(
        game: SudokuGameState,
        history: List<SudokuSnapshot>,
    ): Boolean {
        fun wrongEntry(board: List<Int>): Boolean =
            board.indices.any {
                game.givens[it] == 0 && board[it] != 0 && board[it] != game.solution[it]
            }
        return wrongEntry(game.entries) || history.any { wrongEntry(it.entries) }
    }

    /**
     * Whether [solution] is a completed grid in which every row, column and box
     * holds each digit of `1..side` exactly once. Digits are already known to be
     * in range, so a unit is a permutation exactly when its set has [BoardSize.side]
     * members. Together with the givens-agree check above, this also proves the
     * givens themselves legal: a given is either blank or copied from here.
     */
    private fun isLegalSolution(
        size: BoardSize,
        solution: List<Int>,
    ): Boolean {
        val side = size.side

        fun unitIsPermutation(indices: List<Int>): Boolean = indices.mapTo(mutableSetOf()) { solution[it] }.size == side
        for (unit in 0 until side) {
            if (!unitIsPermutation((0 until side).map { unit * side + it })) return false
            if (!unitIsPermutation((0 until side).map { it * side + unit })) return false
            if (!unitIsPermutation((0 until size.cellCount).filter { size.boxOf(it) == unit })) {
                return false
            }
        }
        return true
    }

    private fun JsonObject.booleanField(key: String): Boolean = getValue(key).jsonPrimitive.content.toBooleanStrict()

    private fun ints(values: List<Int>): JsonArray = buildJsonArray { for (v in values) add(v) }

    private fun ints(
        root: JsonObject,
        key: String,
        size: Int,
    ): List<Int>? {
        val list = root.getValue(key).jsonArray.map { it.jsonPrimitive.int }
        return list.takeIf { it.size == size }
    }
}

/**
 * Remembers preferences and the in-progress game (one per [GameConfig.variant]).
 *
 * Recovers from DataStore corruption via [ReplaceFileCorruptionHandler] and guards
 * read/write [IOException]s with documented defaults (`answerMode = false`,
 * `highlightMistakes = true`, no saved game).
 */
class SudokuDataStore(
    private val context: Context,
) {
    private val safeData: Flow<Preferences> =
        context.dataStore.data.catch { e ->
            if (e is IOException) {
                Log.error(DATASTORE_TAG, "Failed to read Sudoku preferences; using defaults", e)
                emit(emptyPreferences())
            } else {
                throw e
            }
        }

    /** Off until the player opts in. */
    val answerMode: Flow<Boolean> = safeData.map { it[ANSWER_MODE_KEY] ?: false }

    suspend fun setAnswerMode(enabled: Boolean) {
        safeEdit("setAnswerMode") { it[ANSWER_MODE_KEY] = enabled }
    }

    /** On until the player opts out: wrong digits draw in red as they play. */
    val highlightMistakes: Flow<Boolean> = safeData.map { it[HIGHLIGHT_MISTAKES_KEY] ?: true }

    suspend fun setHighlightMistakes(enabled: Boolean) {
        safeEdit("setHighlightMistakes") { it[HIGHLIGHT_MISTAKES_KEY] = enabled }
    }

    /** The saved game for [config]'s variant, or null if none fits [config]. */
    suspend fun loadInProgress(config: GameConfig): SavedSudokuGame? {
        val raw = safeData.first()[inProgressKey(config.variant)] ?: return null
        return SudokuProgressCodec.decode(raw, config)
    }

    suspend fun saveInProgress(saved: SavedSudokuGame) {
        safeEdit("saveInProgress") {
            it[inProgressKey(saved.game.variant)] = SudokuProgressCodec.encode(saved)
        }
    }

    suspend fun clearInProgress(variant: String) {
        safeEdit("clearInProgress") { it.remove(inProgressKey(variant)) }
    }

    private suspend fun safeEdit(
        action: String,
        transform: suspend (MutablePreferences) -> Unit,
    ) {
        try {
            context.dataStore.edit(transform)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.error(DATASTORE_TAG, "Sudoku preferences write failed ($action)", e)
        }
    }

    private companion object {
        val ANSWER_MODE_KEY = booleanPreferencesKey("answer_mode")
        val HIGHLIGHT_MISTAKES_KEY = booleanPreferencesKey("highlight_mistakes")

        fun inProgressKey(variant: String) = stringPreferencesKey("in_progress_$variant")
    }
}
