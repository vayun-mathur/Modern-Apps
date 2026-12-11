package com.vayunmathur.games.minesweeper.data

import android.content.Context
import androidx.core.content.edit
import com.vayunmathur.library.log.Log
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** A field left in progress: board, clock and tap mode, saved per [GameConfig.variant]. */
data class SavedMinesweeperGame(
    val game: MinesweeperGameState,
    val elapsedSeconds: Int,
    val tapMode: TapMode,
    val placedAnyFlag: Boolean,
)

/**
 * Compact JSON for [SavedMinesweeperGame], following the pipes/unblockjam codec approach:
 * per-cell lists as 0/1 strings, a version tag, and strict validation on decode. A save
 * that does not fit [config] (dimensions, mine count, lengths, mine total) is dropped.
 */
object MinesweeperProgressCodec {
    private const val TAG = "MinesweeperProgressCodec"
    private const val VERSION = 1

    fun encode(saved: SavedMinesweeperGame): String {
        val game = saved.game
        return buildJsonObject {
            put("v", VERSION)
            put("cols", game.cols)
            put("rows", game.rows)
            put("mineCount", game.mineCount)
            put("started", game.started)
            put("explodedAt", game.explodedAt)
            put("elapsed", saved.elapsedSeconds)
            put("tapMode", saved.tapMode.name)
            put("placedFlag", saved.placedAnyFlag)
            put("mines", bits(game.mines))
            put("revealed", bits(game.revealed))
            put("flagged", bits(game.flagged))
        }.toString()
    }

    fun decode(
        json: String,
        config: GameConfig,
    ): SavedMinesweeperGame? =
        try {
            decodeRoot(Json.parseToJsonElement(json).jsonObject, config)
        } catch (e: SerializationException) {
            Log.error(TAG, "Failed to decode saved Minesweeper field", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.error(TAG, "Invalid saved Minesweeper field payload", e)
            null
        } catch (e: NoSuchElementException) {
            Log.error(TAG, "Saved Minesweeper field missing required key", e)
            null
        }

    private fun decodeRoot(
        root: JsonObject,
        config: GameConfig,
    ): SavedMinesweeperGame? {
        if (!matchesConfig(root, config)) return null
        val cols = config.size.cols
        val rows = config.size.rows
        val mineCount = config.difficulty.mineCount(config.size)
        val layers = parseLayers(root, cols * rows) ?: return null
        val started =
            root
                .getValue("started")
                .jsonPrimitive
                .content
                .toBooleanStrict()
        val placedAnyFlag =
            root
                .getValue("placedFlag")
                .jsonPrimitive
                .content
                .toBooleanStrict()
        if (!areLayersConsistent(layers, mineCount, started, placedAnyFlag)) return null

        val elapsed = root.getValue("elapsed").jsonPrimitive.int
        val explodedAt = root.getValue("explodedAt").jsonPrimitive.int
        if (elapsed < 0 || explodedAt != -1) return null

        val game =
            MinesweeperGameState(
                cols = cols,
                rows = rows,
                mineCount = mineCount,
                mines = layers.mines,
                neighbourCounts = neighbourCounts(layers.mines, cols, rows),
                revealed = layers.revealed,
                flagged = layers.flagged,
                outcome = GameOutcome.PLAYING,
                explodedAt = explodedAt,
                started = started,
            )
        if (game.isOver || game.isCleared) return null
        return SavedMinesweeperGame(
            game = game,
            elapsedSeconds = elapsed,
            tapMode = TapMode.valueOf(root.getValue("tapMode").jsonPrimitive.content),
            placedAnyFlag = placedAnyFlag,
        )
    }

    private fun matchesConfig(
        root: JsonObject,
        config: GameConfig,
    ): Boolean {
        if (root["v"]?.jsonPrimitive?.int != VERSION) return false
        val cols = root.getValue("cols").jsonPrimitive.int
        val rows = root.getValue("rows").jsonPrimitive.int
        val mineCount = root.getValue("mineCount").jsonPrimitive.int
        return cols == config.size.cols &&
            rows == config.size.rows &&
            mineCount == config.difficulty.mineCount(config.size)
    }

    private fun parseLayers(
        root: JsonObject,
        cells: Int,
    ): BoardLayers? {
        val mines = bits(root.getValue("mines").jsonPrimitive.content, cells) ?: return null
        val revealed = bits(root.getValue("revealed").jsonPrimitive.content, cells) ?: return null
        val flagged = bits(root.getValue("flagged").jsonPrimitive.content, cells) ?: return null
        return BoardLayers(mines = mines, revealed = revealed, flagged = flagged)
    }

    private fun areLayersConsistent(
        layers: BoardLayers,
        mineCount: Int,
        started: Boolean,
        placedAnyFlag: Boolean,
    ): Boolean {
        val hasAnyBit = layers.mines.any { it } || layers.revealed.any { it } || layers.flagged.any { it }
        val startStateValid =
            if (started) {
                // Laying the mines and opening the tapped cell are one step, and only the
                // opened result is ever saved, so a started field always has a cell open.
                layers.mines.count { it } == mineCount && layers.revealed.any { it }
            } else {
                !hasAnyBit
            }
        if (!startStateValid) return false
        // A flag can only appear through the ViewModel, which records the placement before any save.
        if (!placedAnyFlag && layers.flagged.any { it }) return false
        // Revealed cells cannot also be flagged or mines (finished fields clear their slot).
        return layers.revealed.indices.none { layers.revealed[it] && (layers.flagged[it] || layers.mines[it]) }
    }

    private data class BoardLayers(
        val mines: List<Boolean>,
        val revealed: List<Boolean>,
        val flagged: List<Boolean>,
    )

    private fun bits(values: List<Boolean>): String = values.joinToString("") { if (it) "1" else "0" }

    private fun bits(
        raw: String,
        cells: Int,
    ): List<Boolean>? {
        if (raw.length != cells || raw.any { it != '0' && it != '1' }) return null
        return raw.map { it == '1' }
    }

    private fun neighbourCounts(
        mines: List<Boolean>,
        cols: Int,
        rows: Int,
    ): List<Int> =
        List(cols * rows) { index ->
            // Mirrors FieldGenerator: a mine cell's own count is 0, never read.
            if (mines[index]) 0 else neighbourIndices(cols, rows, index).count { mines[it] }
        }
}

/**
 * Unfinished fields, one encoded string per variant, so process death never loses a
 * game in progress. Own prefs file, following unblockjam's InProgressBoards.
 */
class InProgressField(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val prefs by lazy { appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }

    /** Touches the backing preferences file so initial disk loading can happen off the main thread. */
    fun warmUp() {
        prefs
    }

    fun load(config: GameConfig): SavedMinesweeperGame? {
        val raw =
            try {
                prefs.getString(config.variant, null)
            } catch (e: ClassCastException) {
                Log.error(TAG, "Corrupted in-progress preference type for ${config.variant}; clearing", e)
                clear(config.variant)
                return null
            } ?: return null
        val decoded = MinesweeperProgressCodec.decode(raw, config)
        if (decoded == null) {
            clear(config.variant)
        }
        return decoded
    }

    fun save(
        config: GameConfig,
        saved: SavedMinesweeperGame,
    ) {
        prefs.edit { putString(config.variant, MinesweeperProgressCodec.encode(saved)) }
    }

    fun clear(variant: String) {
        prefs.edit { remove(variant) }
    }

    /** Storage constants for [InProgressField]. */
    companion object {
        private const val TAG = "InProgressField"
        const val PREFS_NAME = "minesweeper_in_progress"
    }
}
