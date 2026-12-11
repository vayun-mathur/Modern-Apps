package com.vayunmathur.games.unblockjam.data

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
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException

/** A cell coordinate on the board. */
data class Coord(
    val x: Int,
    val y: Int,
)

/** Board size in cells. */
data class Dimension(
    val width: Int,
    val height: Int,
)

/** A sliding block: its top-left position, size, and whether it is fixed. */
data class Block(
    val position: Coord, // top left
    val dimension: Dimension,
    val fixed: Boolean,
)

/** A named set of levels with an optional colour scheme. */
data class LevelPack(
    val name: String,
    val levels: List<LevelData>,
    val colorScheme: PackColorScheme? = null,
) {
    /** Shipped pack files and the loaded pack registry. */
    companion object {
        private val PACK_FILES =
            listOf(
                "original_pack.json",
                "walls_1_pack.json",
                "walls_2_pack.json",
                "walls_3_pack.json",
                "size_7_pack.json",
                "size_8_pack.json",
                "size_9_pack.json",
            )

        /** The wall packs share one combined completion achievement. */
        val WALL_PACK_INDICES: List<Int> =
            PACK_FILES.indices.filter { PACK_FILES[it].startsWith("walls_") }

        /** So do the larger-board packs. */
        val SIZE_PACK_INDICES: List<Int> =
            PACK_FILES.indices.filter { PACK_FILES[it].startsWith("size_") }

        private const val TAG = "LevelPack"

        private val loadLock = Any()
        private val _packsFlow = MutableStateFlow<List<LevelPack>>(emptyList())

        /** Observable pack list; emits once [init] or [ensureLoaded] completes. */
        val packsFlow: StateFlow<List<LevelPack>> = _packsFlow.asStateFlow()

        @Volatile
        var packs: List<LevelPack> = listOf()
            private set

        fun init(context: Context) {
            if (packs.isNotEmpty()) return
            synchronized(loadLock) {
                if (packs.isNotEmpty()) return
                val appContext = context.applicationContext ?: context
                val loaded =
                    PACK_FILES.mapNotNull { filename ->
                        try {
                            val raw =
                                appContext.assets
                                    .open(filename)
                                    .bufferedReader()
                                    .use { it.readText() }
                            packFromJson(raw).also { pack ->
                                if (pack.levels.isEmpty()) {
                                    Log.error(TAG, "Level pack asset $filename produced no valid levels")
                                }
                            }
                        } catch (e: IOException) {
                            Log.error(TAG, "Failed to read level pack asset $filename", e)
                            null
                        }
                    }
                packs = loaded
                _packsFlow.value = loaded
            }
        }

        /** Loads level packs on [Dispatchers.IO] if not yet loaded, returning the cached list. */
        suspend fun ensureLoaded(context: Context): List<LevelPack> {
            packs.takeIf { it.isNotEmpty() }?.let { return it }
            return withContext(Dispatchers.IO) {
                init(context)
                packs
            }
        }
    }
}

/** One puzzle: board size, exit cell, blocks, and solver optimal move count. */
data class LevelData(
    val id: String,
    val dimension: Dimension,
    val exit: Coord,
    val blocks: List<Block>,
    val optimalMoves: Int,
    val lastMovedBlockIndex: Int? = null,
)

/** Per-pack board colours as ARGB values. */
data class PackColorScheme(
    val primary: Long,
    val secondary: Long,
    val tertiary: Long,
    val background: Long,
    val surface: Long,
    val primaryContainer: Long,
    val secondaryContainer: Long,
    val onPrimary: Long = 0xFFFFFFFF,
    val onSecondary: Long = 0xFFFFFFFF,
    val onTertiary: Long = 0xFFFFFFFF,
    val onBackground: Long = 0xFFFFFFFF,
    val onSurface: Long = 0xFFFFFFFF,
    val error: Long = 0xFFFF0000,
)

internal fun packFromJson(json: String): LevelPack {
    val jsonObject =
        try {
            Json.parseToJsonElement(json) as? JsonObject
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } ?: return LevelPack(name = "", levels = emptyList())

    val colors = (jsonObject["colors"] as? JsonObject)?.let(::parsePackColorScheme)
    val name = jsonObject["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
    val levels =
        (jsonObject["levels"] as? JsonArray)
            ?.mapNotNull { (it as? JsonObject)?.let(::fromJson) }
            .orEmpty()
    return LevelPack(name, levels, colors)
}

private fun parsePackColorScheme(colorsObj: JsonObject): PackColorScheme {
    fun parseColor(
        key: String,
        default: Long,
    ): Long =
        colorsObj[key]
            ?.jsonPrimitive
            ?.contentOrNull
            ?.removePrefix("0x")
            ?.removePrefix("#")
            ?.toLongOrNull(HEX_RADIX) ?: default

    return PackColorScheme(
        primary = parseColor("primary", DEFAULT_PRIMARY),
        secondary = parseColor("secondary", DEFAULT_SECONDARY),
        tertiary = parseColor("tertiary", DEFAULT_TERTIARY),
        background = parseColor("background", DEFAULT_BACKGROUND),
        surface = parseColor("surface", DEFAULT_SURFACE),
        primaryContainer = parseColor("primaryContainer", DEFAULT_PRIMARY_CONTAINER),
        secondaryContainer = parseColor("secondaryContainer", DEFAULT_SECONDARY_CONTAINER),
        onPrimary = parseColor("onPrimary", DEFAULT_ON_COLOR),
        onSecondary = parseColor("onSecondary", DEFAULT_ON_COLOR),
        onTertiary = parseColor("onTertiary", DEFAULT_ON_COLOR),
        onBackground = parseColor("onBackground", DEFAULT_ON_COLOR),
        onSurface = parseColor("onSurface", DEFAULT_ON_COLOR),
        error = parseColor("error", DEFAULT_ERROR),
    )
}

private fun fromJson(json: JsonObject): LevelData? {
    val id = json["id"]?.jsonPrimitive?.contentOrNull ?: return null
    val dimension = parseDimension(json) ?: return null
    val exit = parseExit(json["e"] as? JsonObject, dimension.height) ?: return null
    val blocks = parseBlocks(json["b"] as? JsonArray, dimension.height) ?: return null
    val optimalMoves = json["c"]?.jsonPrimitive?.intOrNull ?: return null
    return LevelData(id, dimension, exit, blocks, optimalMoves)
}

private fun parseDimension(json: JsonObject): Dimension? {
    val width = json["w"]?.jsonPrimitive?.intOrNull ?: return null
    val height = json["h"]?.jsonPrimitive?.intOrNull ?: return null
    return Dimension(width, height)
}

private fun parseBlocks(
    blocksArray: JsonArray?,
    boardHeight: Int,
): List<Block>? {
    if (blocksArray == null) return null
    return blocksArray.map { parseBlock(it, boardHeight) ?: return null }
}

private fun parseExit(
    exitObj: JsonObject?,
    boardHeight: Int,
): Coord? {
    if (exitObj == null) return null
    val x = exitObj["x"]?.jsonPrimitive?.intOrNull ?: return null
    val y = exitObj["y"]?.jsonPrimitive?.intOrNull ?: return null
    return Coord(x, boardHeight - y - 1)
}

private fun parseBlock(
    element: JsonElement,
    boardHeight: Int,
): Block? {
    val block = element as? JsonObject ?: return null
    val blockDim = parseDimension(block) ?: return null
    val x = block["x"]?.jsonPrimitive?.intOrNull ?: 0
    val y = block["y"]?.jsonPrimitive?.intOrNull ?: 0
    val fixed = block["fixed"]?.jsonPrimitive?.booleanOrNull ?: false
    return Block(Coord(x, boardHeight - y - blockDim.height), blockDim, fixed)
}

private const val HEX_RADIX = 16
private const val DEFAULT_PRIMARY = 0xFF3D3021L
private const val DEFAULT_SECONDARY = 0xFF4A3B2AL
private const val DEFAULT_TERTIARY = 0xFF8B7E6AL
private const val DEFAULT_BACKGROUND = 0xFF4A3B2AL
private const val DEFAULT_SURFACE = 0xFF3D3021L
private const val DEFAULT_PRIMARY_CONTAINER = 0xFFFFA500L
private const val DEFAULT_SECONDARY_CONTAINER = 0xFF6F5E55L
private const val DEFAULT_ON_COLOR = 0xFFFFFFFFL
private const val DEFAULT_ERROR = 0xFFFF0000L
