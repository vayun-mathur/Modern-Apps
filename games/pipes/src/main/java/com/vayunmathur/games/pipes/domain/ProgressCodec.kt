package com.vayunmathur.games.pipes.domain

import com.vayunmathur.games.pipes.data.CellPos
import com.vayunmathur.games.pipes.data.LevelData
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

/** A level in progress: the board, plus the undo history whose length is the move count. */
data class SavedProgress(
    val state: BoardState,
    val history: List<BoardState>,
)

/**
 * Compact JSON for [SavedProgress]. A board stores each line as a flat `[r, c, r, c, ...]`
 * array plus the owners of bridge cells; every other owner is implied by the lines.
 */
object ProgressCodec {
    private const val VERSION = 1

    fun encode(progress: SavedProgress): String =
        buildJsonObject {
            put("v", VERSION)
            put("s", encodeState(progress.state))
            put("h", JsonArray(progress.history.map { encodeState(it) }))
        }.toString()

    /**
     * Decodes [json] for [level], or null when it is unreadable or does not fit the level
     * (a cell off the board, a broken or self-crossing line, an unknown colour, a line
     * touching another colour's dot, a line cornering on a bridge, two lines sharing
     * a cell outside a bridge).
     * A level whose layout changed under a saved game then simply starts fresh.
     */
    fun decode(
        json: String,
        level: LevelData,
    ): SavedProgress? =
        runCatching {
            val root = Json.parseToJsonElement(json).jsonObject
            if (root["v"]?.jsonPrimitive?.int != VERSION) return null
            val state = decodeState(root.getValue("s").jsonObject, level) ?: return null
            val history = root.getValue("h").jsonArray.map { decodeState(it.jsonObject, level) ?: return null }
            SavedProgress(state, history)
        }.getOrNull()

    private fun encodeState(state: BoardState): JsonObject =
        buildJsonObject {
            put(
                "p",
                buildJsonObject {
                    for ((color, path) in state.paths.entries.sortedBy { it.key }) {
                        put(
                            color.toString(),
                            buildJsonArray {
                                for (c in path) {
                                    add(c.row)
                                    add(c.col)
                                }
                            },
                        )
                    }
                },
            )
            val pathCells =
                state.paths.values
                    .flatten()
                    .groupingBy { it }
                    .eachCount()
            put(
                "o",
                buildJsonObject {
                    for ((cell, owner) in state.cellOwner) {
                        if ((pathCells[cell] ?: 0) > 1) put("${cell.row},${cell.col}", owner)
                    }
                },
            )
        }

    private fun decodeState(
        obj: JsonObject,
        level: LevelData,
    ): BoardState? {
        val colors = level.endpoints.map { it.colorIndex }.toSet()
        val paths = decodePaths(obj.getValue("p").jsonObject) ?: return null
        val allPathsValid = paths.all { (color, path) -> isValidSavedPath(level, color, path, colors) }
        if (!allPathsValid || !hasValidCoverage(level, paths)) return null
        val bridgeOwners = decodeBridgeOwners(obj["o"]?.jsonObject) ?: return null
        return BoardState(paths, BoardEdits.owners(level, paths, bridgeOwners))
    }

    private fun decodePaths(pathsObj: JsonObject): Map<Int, List<CellPos>>? {
        val out = LinkedHashMap<Int, List<CellPos>>(pathsObj.size)
        for ((key, value) in pathsObj) {
            val color = key.toIntOrNull() ?: return null
            val coords = value.jsonArray.map { it.jsonPrimitive.int }
            if (coords.size % 2 != 0) return null
            out[color] = coords.chunked(2) { (r, c) -> CellPos(r, c) }
        }
        return out
    }

    private fun isValidSavedPath(
        level: LevelData,
        color: Int,
        path: List<CellPos>,
        colors: Set<Int>,
    ): Boolean {
        if (color !in colors || path.size < 2 || path.any { it !in level.cells }) return false
        if (path.toSet().size != path.size) return false
        if (path.zipWithNext().any { (a, b) -> b !in level.adjacency[a].orEmpty() }) return false
        val foreignDots =
            level.endpoints
                .filter { it.colorIndex != color }
                .flatMap { it.cells }
                .toSet()
        if (path.any { it in foreignDots }) return false
        // Every step must be one live play could have drawn. Adjacency alone lets a
        // line corner on a bridge, which StrokeRules forbids (a pipe runs straight
        // through a crossing): restored unchecked, such a line can join its dots
        // and fill the board, so the save reads as solved while undrawable.
        return (1 until path.size).all { i ->
            StrokeRules.isValidStep(level, color, path.subList(0, i), path[i])
        }
    }

    // BoardState's invariant is one line per cell outside a bridge (two at a bridge,
    // the under-pipe owning it). BoardStatus.isSolved trusts that invariant — it only
    // counts owners and checks each pair is joined — so lines that share a cell would
    // restore as a board that reads as solved while its pipes overlap.
    private fun hasValidCoverage(
        level: LevelData,
        paths: Map<Int, List<CellPos>>,
    ): Boolean {
        val coverCounts =
            paths.values
                .flatten()
                .groupingBy { it }
                .eachCount()
        return coverCounts.none { (cell, count) -> count > 1 && (cell !in level.bridges || count > 2) }
    }

    private fun decodeBridgeOwners(ownersObj: JsonObject?): Map<CellPos, Int>? {
        if (ownersObj == null) return emptyMap()
        val out = LinkedHashMap<CellPos, Int>(ownersObj.size)
        for ((key, value) in ownersObj) {
            val parts = key.split(",")
            if (parts.size != 2) return null
            val row = parts[0].toIntOrNull() ?: return null
            val col = parts[1].toIntOrNull() ?: return null
            out[CellPos(row, col)] = value.jsonPrimitive.int
        }
        return out
    }
}
