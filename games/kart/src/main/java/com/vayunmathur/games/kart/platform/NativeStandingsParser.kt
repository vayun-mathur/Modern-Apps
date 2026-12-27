package com.vayunmathur.games.kart.platform

import com.vayunmathur.games.kart.data.KartItem

/**
 * One native standings + telemetry row emitted by `kart_engine::engine::standings_json`.
 *
 * Parsed by hand without kotlinx.serialization so malformed or truncated frames never crash
 * the race loop. Optional telemetry fields default cleanly for backward compatibility.
 */
internal data class NativeStanding(
    val player: String,
    val lap: Int,
    val progress: Float,
    val place: Int,
    val speedKmh: Int = 0,
    val item: KartItem = KartItem.NONE,
    val driftCharge: Float = 0f,
    val driftTier: Int = 0,
    val boost: Boolean = false,
    val star: Boolean = false,
    val wrongWay: Boolean = false,
    val mx: Float? = null,
    val mz: Float? = null,
)

internal fun parseNativeStandings(json: String): List<NativeStanding> {
    val text = json.trim()
    if (!text.startsWith("[") || !text.endsWith("]")) return emptyList()
    val rows = text.removePrefix("[").removeSuffix("]").split("},")
    if (rows.size == 1 && rows[0].isBlank()) return emptyList()
    return rows.mapNotNull(::parseStandingRow)
}

private fun parseStandingRow(row: String): NativeStanding? {
    val obj = row.trim().removeSuffix("}").removePrefix("{")
    val player = extractField(obj, "player")?.takeIf { it.isNotBlank() } ?: return null
    val lap = extractField(obj, "lap")?.toIntOrNull()?.takeIf { it >= 0 } ?: return null
    val progress =
        extractField(obj, "progress")
            ?.toFloatOrNull()
            ?.takeIf { it.isFinite() }
            ?.coerceIn(0f, 1f)
            ?: return null
    val place = extractField(obj, "place")?.toIntOrNull()?.takeIf { it >= 1 } ?: return null
    val speedKmh = extractField(obj, "speed")?.toIntOrNull()?.coerceAtLeast(0) ?: 0
    val item = KartItem.fromWire(extractField(obj, "item"))
    val driftCharge =
        extractField(obj, "drift_charge")
            ?.toFloatOrNull()
            ?.takeIf { it.isFinite() }
            ?.coerceIn(0f, 1f)
            ?: 0f
    val driftTier = extractField(obj, "drift_tier")?.toIntOrNull()?.coerceIn(0, 2) ?: 0
    val boost = extractField(obj, "boost") == "true"
    val star = extractField(obj, "star") == "true"
    val wrongWay = extractField(obj, "wrong_way") == "true"
    val mx = extractField(obj, "mx")?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
    val mz = extractField(obj, "mz")?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
    return NativeStanding(
        player = player,
        lap = lap,
        progress = progress,
        place = place,
        speedKmh = speedKmh,
        item = item,
        driftCharge = driftCharge,
        driftTier = driftTier,
        boost = boost,
        star = star,
        wrongWay = wrongWay,
        mx = mx,
        mz = mz,
    )
}

internal fun buildNativeTelemetry(
    ordered: List<NativeStanding>,
    localSeat: String,
    activeTrack: com.vayunmathur.games.kart.data.KartTrack,
    elapsedMs: Long,
): KartHudTelemetry {
    val localRow = ordered.firstOrNull { it.player == localSeat }
    val positions =
        ordered.associate { row ->
            val pos =
                if (row.mx != null && row.mz != null) {
                    row.mx to row.mz
                } else {
                    com.vayunmathur.games.kart.domain.KartMinimapMath
                        .pointAtProgress(activeTrack, row.progress)
                }
            row.player to pos
        }
    return KartHudTelemetry(
        speedKmh = localRow?.speedKmh ?: 0,
        heldItem = localRow?.item ?: KartItem.NONE,
        driftCharge = localRow?.driftCharge ?: 0f,
        driftTier = localRow?.driftTier ?: 0,
        isBoosting = localRow?.boost == true,
        isStarActive = localRow?.star == true,
        wrongWay = localRow?.wrongWay == true,
        elapsedRaceMs = elapsedMs.coerceAtLeast(0L),
        trackId = activeTrack.id,
        localPlayerId = localSeat,
        kartPositions = positions,
    )
}

internal fun buildPlaceholderRacingPhase(
    race: com.vayunmathur.games.kart.domain.PlaceholderRace,
    order: List<String>,
    lap: Int,
    totalLaps: Int,
    lapState: com.vayunmathur.games.kart.domain.LapTracker.State,
    names: Map<String, String>,
    localSeat: String,
    activeTrack: com.vayunmathur.games.kart.data.KartTrack,
    elapsedMs: Long,
): RacePhase.Racing {
    val progressMap = order.associateWith { race.lapProgress(it) }
    return RacePhase.Racing(
        order = order,
        lapProgress = progressMap,
        playerLap = lap,
        totalLaps = totalLaps,
        lastLapMs = lapState.times.lastLapMs,
        bestLapMs = lapState.times.bestLapMs,
        names = names,
        telemetry = buildPlaceholderTelemetry(race, order, progressMap, localSeat, activeTrack, elapsedMs),
    )
}

internal fun buildPlaceholderTelemetry(
    race: com.vayunmathur.games.kart.domain.PlaceholderRace,
    order: List<String>,
    progressMap: Map<String, Float>,
    localSeat: String,
    activeTrack: com.vayunmathur.games.kart.data.KartTrack,
    elapsedMs: Long,
): KartHudTelemetry {
    val positions =
        order.associateWith { id ->
            com.vayunmathur.games.kart.domain.KartMinimapMath
                .pointAtProgress(activeTrack, progressMap[id] ?: 0f)
        }
    return KartHudTelemetry(
        speedKmh = race.speedKmh(localSeat),
        heldItem = race.heldItem(localSeat),
        driftCharge = race.driftCharge(localSeat),
        driftTier = race.driftTier(localSeat),
        isBoosting = race.isBoosting(localSeat),
        isStarActive = race.isStarActive(localSeat),
        elapsedRaceMs = elapsedMs.coerceAtLeast(0L),
        trackId = activeTrack.id,
        localPlayerId = localSeat,
        kartPositions = positions,
    )
}

internal object KartSavedResults {
    private const val KEY_RESULTS_WINNER = "kart_results_winner"
    private const val KEY_RESULTS_ORDER = "kart_results_order"
    private const val KEY_RESULTS_NAME_KEYS = "kart_results_name_keys"
    private const val KEY_RESULTS_NAME_VALUES = "kart_results_name_values"

    fun save(
        handle: androidx.lifecycle.SavedStateHandle,
        results: RacePhase.Results,
    ) {
        handle[KEY_RESULTS_WINNER] = results.winner
        handle[KEY_RESULTS_ORDER] = ArrayList(results.order)
        handle[KEY_RESULTS_NAME_KEYS] = ArrayList(results.names.keys)
        handle[KEY_RESULTS_NAME_VALUES] = ArrayList(results.names.values)
    }

    fun clear(handle: androidx.lifecycle.SavedStateHandle) {
        handle.remove<String>(KEY_RESULTS_WINNER)
        handle.remove<ArrayList<String>>(KEY_RESULTS_ORDER)
        handle.remove<ArrayList<String>>(KEY_RESULTS_NAME_KEYS)
        handle.remove<ArrayList<String>>(KEY_RESULTS_NAME_VALUES)
    }

    fun restore(handle: androidx.lifecycle.SavedStateHandle): RacePhase.Results? {
        val winner = handle.get<String>(KEY_RESULTS_WINNER)?.takeIf { it.isNotBlank() } ?: return null
        val order = handle.get<ArrayList<String>>(KEY_RESULTS_ORDER)?.takeIf { it.isNotEmpty() } ?: return null
        val keys = handle.get<ArrayList<String>>(KEY_RESULTS_NAME_KEYS).orEmpty()
        val values = handle.get<ArrayList<String>>(KEY_RESULTS_NAME_VALUES).orEmpty()
        return RacePhase.Results(winner = winner, order = order, names = keys.zip(values).toMap())
    }
}

private fun extractField(
    obj: String,
    name: String,
): String? {
    val key = "\"$name\":"
    val at = obj.indexOf(key)
    if (at < 0) return null
    val rest = obj.substring(at + key.length).trim()
    return if (rest.startsWith("\"")) {
        rest.removePrefix("\"").substringBefore("\"")
    } else {
        rest.substringBefore(",").trim()
    }
}
