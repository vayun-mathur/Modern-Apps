package com.vayunmathur.games.pipes.data

import android.content.Context
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import java.io.IOException

private const val TAG = "LevelPack"

/** Immutable value describing cell pos; carries row, col. */
data class CellPos(
    val row: Int,
    val col: Int,
)

/** Immutable value describing render pos; carries x, y. */
data class RenderPos(
    val x: Float,
    val y: Float,
)

/** Immutable value describing endpoint pair; carries colorIndex, cells. */
data class EndpointPair(
    val colorIndex: Int,
    val cells: List<CellPos>,
)

/** Immutable value describing level data. */
data class LevelData(
    val id: String,
    val rows: Int,
    val cols: Int,
    val cells: Set<CellPos>,
    val adjacency: Map<CellPos, List<CellPos>>,
    val renderPositions: Map<CellPos, RenderPos>?,
    val endpoints: List<EndpointPair>,
    val bridges: Set<CellPos>,
    val optimalMoves: Int,
    val portals: Map<CellPos, CellPos> = emptyMap(),
    val grid: String = "square",
)

/** Immutable value describing level pack. */
data class LevelPack(
    val name: String,
    val shape: String,
    val levels: List<LevelData>,
) {
    /** Shared constants and helpers for LevelPack. */
    companion object {
        private val PACK_FILES =
            listOf(
                "packs/5x5.json",
                "packs/6x6.json",
                "packs/7x7.json",
                "packs/8x8.json",
                "packs/9x9.json",
                "packs/10x10.json",
                "packs/11x11.json",
                "packs/12x12.json",
                "packs/13x13.json",
                "packs/14x14.json",
                "packs/tower.json",
                "packs/hourglass.json",
                "packs/blob.json",
                "packs/inkblot.json",
                "packs/walls.json",
                "packs/blockers.json",
                "packs/bridges.json",
                "packs/hexes.json",
                "packs/portals.json",
                "packs/triplets.json",
                "packs/wrap.json",
            )

        private val loadLock = Any()
        private val _packsFlow = MutableStateFlow<List<LevelPack>>(emptyList())

        /** Observable pack list; starts empty until [ensureLoaded] or [init] finishes. */
        val packsFlow: StateFlow<List<LevelPack>> = _packsFlow.asStateFlow()

        /** Snapshot of loaded packs. */
        val packs: List<LevelPack>
            get() = _packsFlow.value

        /** Loads every bundled pack on [Dispatchers.IO] if not already loaded. */
        suspend fun ensureLoaded(context: Context): List<LevelPack> {
            val existing = _packsFlow.value
            if (existing.isNotEmpty()) return existing
            val appContext = context.applicationContext ?: context
            return withContext(Dispatchers.IO) {
                synchronized(loadLock) {
                    val current = _packsFlow.value
                    if (current.isNotEmpty()) {
                        current
                    } else {
                        loadAllPacks(appContext).also { _packsFlow.value = it }
                    }
                }
            }
        }

        /** Synchronously loads every bundled pack (used by unit tests and offline tools). */
        fun init(context: Context) {
            val appContext = context.applicationContext ?: context
            synchronized(loadLock) {
                _packsFlow.value = loadAllPacks(appContext)
            }
        }

        private fun loadAllPacks(context: Context): List<LevelPack> =
            PACK_FILES.mapNotNull { filename ->
                try {
                    val raw =
                        context.assets
                            .open(filename)
                            .bufferedReader()
                            .use { it.readText() }
                    parsePackJson(raw).also { parsed ->
                        if (parsed == null) {
                            Log.error(TAG, "Skipping malformed level pack asset: $filename")
                        }
                    }
                } catch (e: IOException) {
                    Log.error(TAG, "Failed to read level pack asset: $filename", e)
                    null
                }
            }
    }
}

private fun rectangularCells(
    rows: Int,
    cols: Int,
): Set<CellPos> =
    buildSet {
        for (r in 0 until rows) for (c in 0 until cols) add(CellPos(r, c))
    }

internal fun computeAdjacency(cells: Set<CellPos>): Map<CellPos, List<CellPos>> {
    val dirs = listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)
    return cells.associateWith { cell ->
        dirs.mapNotNull { (dr, dc) ->
            val neighbor = CellPos(cell.row + dr, cell.col + dc)
            if (neighbor in cells) neighbor else null
        }
    }
}

/**
 * Six-neighbour adjacency for odd-r offset hex grids (same [CellPos] coords as squares).
 * Even rows use W/E + NW/NE/SW/SE shifted left, odd rows shifted right. Filters to [cells].
 */
internal fun computeHexAdjacency(cells: Set<CellPos>): Map<CellPos, List<CellPos>> =
    cells.associateWith { cell ->
        val even = cell.row % 2 == 0
        val dirs =
            if (even) {
                listOf(-1 to -1, -1 to 0, 0 to -1, 0 to 1, 1 to -1, 1 to 0)
            } else {
                listOf(-1 to 0, -1 to 1, 0 to -1, 0 to 1, 1 to 0, 1 to 1)
            }
        dirs.mapNotNull { (dr, dc) ->
            val neighbor = CellPos(cell.row + dr, cell.col + dc)
            if (neighbor in cells) neighbor else null
        }
    }

/**
 * Staggered pixel centers for odd-r hex grids: x = col + 0.5 * (row parity), y = row * 0.866.
 * Consumed via [LevelData.renderPositions]; keeps logic in [CellPos] while drawing honeycomb.
 */
internal fun hexRenderPositions(cells: Set<CellPos>): Map<CellPos, RenderPos> =
    cells.associateWith { cell ->
        val x = cell.col + 0.5f * (cell.row and 1)
        val y = cell.row * 0.8660254f
        RenderPos(x, y)
    }

/** True when a level needs the custom-topology path (solver exemption, hex art, portal rings). */
fun LevelData.isCustomTopology(): Boolean {
    if (bridges.isNotEmpty() || portals.isNotEmpty()) return true
    if (renderPositions != null) return true
    if (endpoints.any { it.cells.size != 2 }) return true
    val square = computeAdjacency(cells)
    if (adjacency.keys != square.keys) return true
    for ((cell, neighbors) in adjacency) {
        if (neighbors.toSet() != (square[cell]?.toSet() ?: emptySet<CellPos>())) return true
    }
    return false
}

/** Non-throwing JSON decoder for a single [LevelPack]; returns `null` when malformed. */
internal fun parsePackJson(json: String): LevelPack? =
    try {
        val obj = Json.parseToJsonElement(json) as? JsonObject ?: return null
        val name = (obj["name"] as? JsonPrimitive)?.contentOrNull ?: return null
        val shape = (obj["shape"] as? JsonPrimitive)?.contentOrNull ?: return null
        val levelsArray = obj["levels"] as? JsonArray ?: return null
        val levels =
            levelsArray.mapNotNull { element ->
                (element as? JsonObject)?.let(::levelFromJson)
            }
        LevelPack(name, shape, levels)
    } catch (e: SerializationException) {
        Log.error(TAG, "Failed to decode level pack JSON", e)
        null
    } catch (e: IllegalArgumentException) {
        Log.error(TAG, "Invalid level pack JSON structure", e)
        null
    }

private fun packFromJson(json: String): LevelPack? = parsePackJson(json)

private fun levelFromJson(json: JsonObject): LevelData? {
    val id = (json["id"] as? JsonPrimitive)?.contentOrNull ?: return null
    val rows = (json["rows"] as? JsonPrimitive)?.intOrNull ?: return null
    val cols = (json["cols"] as? JsonPrimitive)?.intOrNull ?: return null
    val optimalMoves = (json["optimalMoves"] as? JsonPrimitive)?.intOrNull ?: return null
    val endpoints = endpointsFromJson(json) ?: return null
    // "grid": "hex" derives odd-r six-neighbour adjacency + staggered centers, so hex packs only
    // declare cells + endpoints. Anything else is square with an optional explicit adjacency.
    val grid = (json["grid"] as? JsonPrimitive)?.contentOrNull ?: "square"
    val cells = cellsFromJson(json, rows, cols)
    val adjacency = adjacencyFromJson(json, cells, grid)
    // Portals as paired cells: "portals": [[[r,c],[r,c]], ...]. Each pair is bidirectional.
    // Transit is a normal adjacency step: the links are unioned into the adjacency below, and
    // isValidStep accepts them like any other edge.
    val portals = pairsFromJson(json, "portals").toMap()
    // Extra long-range edges (wrap/torus): "extraEdges": [[[r,c],[r,c]], ...], bidirectional.
    val extraEdges = pairsFromJson(json, "extraEdges")
    val fullAdjacency = mergedAdjacency(adjacency, cells, portals, extraEdges)
    val renderPositions = renderPositionsFromJson(json, cells, grid)
    val bridges =
        (json["bridges"] as? JsonArray)
            ?.mapNotNull(::cellFromElement)
            ?.toSet()
            ?: emptySet()
    return LevelData(
        id,
        rows,
        cols,
        cells,
        fullAdjacency,
        renderPositions,
        endpoints,
        bridges,
        optimalMoves,
        portals,
        grid,
    )
}

private fun cellFromElement(element: JsonElement): CellPos? {
    val arr = element as? JsonArray ?: return null
    if (arr.size < 2) return null
    val row = (arr[0] as? JsonPrimitive)?.intOrNull ?: return null
    val col = (arr[1] as? JsonPrimitive)?.intOrNull ?: return null
    return CellPos(row, col)
}

private fun cellFromKey(key: String): CellPos? {
    val parts = key.split(",")
    if (parts.size != 2) return null
    val row = parts[0].toIntOrNull() ?: return null
    val col = parts[1].toIntOrNull() ?: return null
    return CellPos(row, col)
}

/** Declared cells, or the full rows x cols rectangle when omitted. */
private fun cellsFromJson(
    json: JsonObject,
    rows: Int,
    cols: Int,
): Set<CellPos> =
    (json["cells"] as? JsonArray)
        ?.mapNotNull(::cellFromElement)
        ?.toSet()
        ?: rectangularCells(rows, cols)

/** Declared adjacency, or the grid-derived adjacency when omitted. */
private fun adjacencyFromJson(
    json: JsonObject,
    cells: Set<CellPos>,
    grid: String,
): Map<CellPos, List<CellPos>> =
    (json["adjacency"] as? JsonObject)
        ?.entries
        ?.mapNotNull { (key, value) ->
            val cell = cellFromKey(key) ?: return@mapNotNull null
            val neighbors = (value as? JsonArray)?.mapNotNull(::cellFromElement) ?: return@mapNotNull null
            cell to neighbors
        }?.toMap()
        ?: if (grid == "hex") computeHexAdjacency(cells) else computeAdjacency(cells)

/** Bidirectional cell pairs declared under [key] ("portals" / "extraEdges"). */
private fun pairsFromJson(
    json: JsonObject,
    key: String,
): List<Pair<CellPos, CellPos>> =
    (json[key] as? JsonArray)?.flatMap { pair ->
        val ends = (pair as? JsonArray)?.mapNotNull(::cellFromElement).orEmpty()
        if (ends.size == 2) listOf(ends[0] to ends[1], ends[1] to ends[0]) else emptyList()
    } ?: emptyList()

/** Base adjacency unioned with portals and extra edges. */
private fun mergedAdjacency(
    adjacency: Map<CellPos, List<CellPos>>,
    cells: Set<CellPos>,
    portals: Map<CellPos, CellPos>,
    extraEdges: List<Pair<CellPos, CellPos>>,
): Map<CellPos, List<CellPos>> {
    if (portals.isEmpty() && extraEdges.isEmpty()) return adjacency
    val merged = adjacency.mapValues { (_, neighbors) -> neighbors.toMutableSet() }.toMutableMap()
    for ((a, b) in portals) {
        merged.getOrPut(a) { mutableSetOf() }.add(b)
    }
    for ((a, b) in extraEdges) {
        merged.getOrPut(a) { mutableSetOf() }.add(b)
    }
    for (cell in cells) merged.putIfAbsent(cell, mutableSetOf())
    return merged.mapValues { (_, neighbors) -> neighbors.toList() }
}

/** Declared render positions, or hex-derived ones for hex grids. */
private fun renderPositionsFromJson(
    json: JsonObject,
    cells: Set<CellPos>,
    grid: String,
): Map<CellPos, RenderPos>? =
    (json["renderPositions"] as? JsonObject)
        ?.entries
        ?.mapNotNull { (key, value) ->
            val cell = cellFromKey(key) ?: return@mapNotNull null
            val posObj = value as? JsonObject ?: return@mapNotNull null
            val x = (posObj["x"] as? JsonPrimitive)?.floatOrNull ?: return@mapNotNull null
            val y = (posObj["y"] as? JsonPrimitive)?.floatOrNull ?: return@mapNotNull null
            cell to RenderPos(x, y)
        }?.toMap()
        ?: if (grid == "hex") hexRenderPositions(cells) else null

/** Endpoint pairs, colour defaulting to declaration order. */
private fun endpointsFromJson(json: JsonObject): List<EndpointPair>? {
    val array = json["endpoints"] as? JsonArray ?: return null
    return array.mapIndexed { index, endpoint ->
        val epObj = endpoint as? JsonObject ?: return null
        val colorIndex = (epObj["color"] as? JsonPrimitive)?.intOrNull ?: index
        val cellsArray = epObj["cells"] as? JsonArray ?: return null
        val epCells = cellsArray.mapNotNull(::cellFromElement)
        if (epCells.size != cellsArray.size) return null
        EndpointPair(colorIndex, epCells)
    }
}
