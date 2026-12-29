package com.vayunmathur.games.kart.platform

import com.vayunmathur.games.kart.data.GameMode
import com.vayunmathur.games.kart.data.KartItem
import com.vayunmathur.games.kart.data.KartTrack
import com.vayunmathur.games.kart.domain.KartMinimapMath
import com.vayunmathur.games.kart.domain.LapTracker
import com.vayunmathur.games.kart.domain.PlaceholderRace

private const val MAX_DRIFT_TIER = 3
private const val MAX_BALLOONS = 3
private const val META_IDX_ADVANCE = 3
private const val META_IDX_TROPHY = 4
private const val META_IDX_STARS = 5
private const val META_IDX_TOTAL_MS = 6
private const val META_IDX_BEST_MS = 7
private const val META_IDX_NEW_RECORD = 8

/**
 * One native standings + telemetry row emitted by `kart_engine::engine::standings_json`.
 */
internal data class NativeStanding(
    val player: String,
    val lap: Int,
    val progress: Float,
    val place: Int,
    val seat: Int = -1,
    val human: Boolean = false,
    val finished: Boolean = false,
    val speedKmh: Int = 0,
    val item: KartItem = KartItem.NONE,
    val secondaryItem: KartItem = KartItem.NONE,
    val itemCharges: Int = 0,
    val driftCharge: Float = 0f,
    val driftTier: Int = 0,
    val boost: Boolean = false,
    val star: Boolean = false,
    val wrongWay: Boolean = false,
    val coins: Int = 0,
    val balloons: Int = 3,
    val battleScore: Int = 0,
    val battleTimeLeftMs: Long = 0L,
    val gliding: Boolean = false,
    val inMagZone: Boolean = false,
    val drafting: Boolean = false,
    val bullet: Boolean = false,
    val phantom: Boolean = false,
    val shrunk: Boolean = false,
    val mirrored: Boolean = false,
    val lookBack: Boolean = false,
    val placementHidden: Boolean = false,
    val sfxEvents: Int = 0,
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

@Suppress("CyclomaticComplexMethod")
private fun parseStandingRow(row: String): NativeStanding? {
    val obj = row.trim().removeSuffix("}").removePrefix("{")
    val player = extractField(obj, "player")?.takeIf { it.isNotBlank() } ?: return null
    val lap = extractField(obj, "lap")?.toIntOrNull()?.takeIf { it >= 0 } ?: return null
    val progress =
        extractField(obj, "progress")?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
            ?: return null
    val place = extractField(obj, "place")?.toIntOrNull()?.takeIf { it >= 1 } ?: return null
    return NativeStanding(
        player = player,
        lap = lap,
        progress = progress,
        place = place,
        seat = extractField(obj, "seat")?.toIntOrNull() ?: -1,
        human = extractField(obj, "human")?.let { it == "true" } ?: !player.startsWith("ai-"),
        finished = extractField(obj, "finished") == "true",
        speedKmh = extractField(obj, "speed")?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
        item = KartItem.fromWire(extractField(obj, "item")),
        secondaryItem = KartItem.fromWire(extractField(obj, "secondary_item")),
        itemCharges = extractField(obj, "charges")?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
        driftCharge =
            extractField(obj, "drift_charge")?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f,
        driftTier = extractField(obj, "drift_tier")?.toIntOrNull()?.coerceIn(0, MAX_DRIFT_TIER) ?: 0,
        boost = extractField(obj, "boost") == "true",
        star = extractField(obj, "star") == "true",
        wrongWay = extractField(obj, "wrong_way") == "true",
        coins = extractField(obj, "coins")?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
        balloons = extractField(obj, "balloons")?.toIntOrNull()?.coerceIn(0, MAX_BALLOONS) ?: MAX_BALLOONS,
        battleScore = extractField(obj, "battle_score")?.toIntOrNull() ?: 0,
        battleTimeLeftMs = extractField(obj, "battle_ms")?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
        gliding = extractField(obj, "gliding") == "true",
        inMagZone = extractField(obj, "mag") == "true",
        drafting = extractField(obj, "draft") == "true",
        bullet = extractField(obj, "bullet") == "true",
        phantom = extractField(obj, "phantom") == "true",
        shrunk = extractField(obj, "shrunk") == "true",
        mirrored = extractField(obj, "mirrored") == "true",
        lookBack = extractField(obj, "look_back") == "true",
        placementHidden = extractField(obj, "placement_hidden") == "true",
        sfxEvents = extractField(obj, "sfx")?.toIntOrNull() ?: 0,
        mx = extractField(obj, "mx")?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f),
        mz = extractField(obj, "mz")?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f),
    )
}

@Suppress("LongParameterList")
internal fun buildNativeTelemetry(
    ordered: List<NativeStanding>,
    localSeat: String,
    activeTrack: KartTrack,
    elapsedMs: Long,
    gameMode: GameMode = GameMode.GRAND_PRIX,
    seriesRaceIndex: Int = 0,
    seriesRaceCount: Int = 4,
): KartHudTelemetry {
    val localRow = ordered.firstOrNull { it.player == localSeat }
    val mirrored = localRow?.mirrored == true
    val positions =
        ordered.associate { row ->
            val pos =
                if (row.mx != null && row.mz != null) {
                    row.mx to row.mz
                } else {
                    KartMinimapMath.pointAtProgress(activeTrack, row.progress, mirrored = mirrored)
                }
            row.player to pos
        }
    return KartHudTelemetry(
        speedKmh = localRow?.speedKmh ?: 0,
        heldItem = localRow?.item ?: KartItem.NONE,
        secondaryItem = localRow?.secondaryItem ?: KartItem.NONE,
        itemCharges = localRow?.itemCharges ?: 0,
        driftCharge = localRow?.driftCharge ?: 0f,
        driftTier = localRow?.driftTier ?: 0,
        isBoosting = localRow?.boost == true,
        isStarActive = localRow?.star == true,
        wrongWay = localRow?.wrongWay == true,
        coins = localRow?.coins ?: 0,
        balloons = localRow?.balloons ?: 3,
        battleScore = localRow?.battleScore ?: 0,
        battleTimeLeftMs = localRow?.battleTimeLeftMs ?: 0L,
        isGliding = localRow?.gliding == true,
        inMagZone = localRow?.inMagZone == true,
        isDrafting = localRow?.drafting == true,
        isBulletActive = localRow?.bullet == true,
        isPhantomActive = localRow?.phantom == true,
        isShrunk = localRow?.shrunk == true,
        isMirrored = mirrored,
        lookBack = localRow?.lookBack == true,
        placementHidden = localRow?.placementHidden == true,
        gameMode = gameMode,
        seriesRaceIndex = seriesRaceIndex,
        seriesRaceCount = seriesRaceCount,
        elapsedRaceMs = elapsedMs.coerceAtLeast(0L),
        trackId = activeTrack.id,
        localPlayerId = localSeat,
        kartPositions = positions,
    )
}

internal fun buildNativeHumanQuads(
    ordered: List<NativeStanding>,
    seats: List<String>,
    names: Map<String, String>,
    totalLaps: Int,
): List<PlayerQuadTelemetry> {
    val byPlayer = ordered.associateBy { it.player }
    return seats.take(com.vayunmathur.games.kart.domain.GamepadMapper.MAX_TV_SLOTS).mapIndexedNotNull { idx, id ->
        val row = byPlayer[id] ?: return@mapIndexedNotNull null
        PlayerQuadTelemetry(
            slotIndex = idx,
            playerId = id,
            displayName = names[id].orEmpty().ifBlank { "P${idx + 1}" },
            place = row.place,
            lap = row.lap,
            totalLaps = totalLaps,
            coins = row.coins,
            heldItem = row.item,
            secondaryItem = row.secondaryItem,
            itemCharges = row.itemCharges,
            driftTier = row.driftTier,
            speedKmh = row.speedKmh,
            wrongWay = row.wrongWay,
            finished = row.finished || row.lap >= totalLaps,
            placementHidden = row.placementHidden && !(row.finished || row.lap >= totalLaps),
            balloons = row.balloons,
            battleScore = row.battleScore,
        )
    }
}

@Suppress("LongParameterList")
internal fun buildPlaceholderRacingPhase(
    race: PlaceholderRace,
    order: List<String>,
    lap: Int,
    totalLaps: Int,
    lapState: LapTracker.State,
    names: Map<String, String>,
    localSeat: String,
    activeTrack: KartTrack,
    elapsedMs: Long,
    seriesRaceIndex: Int = 0,
    seriesRaceCount: Int = 4,
    seats: List<String> = listOf(localSeat),
    isPaused: Boolean = false,
): RacePhase.Racing {
    val progressMap = order.associateWith { race.lapProgress(it) }
    val mirrored = race.speedClass.isMirrored
    val positions =
        order.associateWith { id ->
            KartMinimapMath.pointAtProgress(activeTrack, progressMap[id] ?: 0f, mirrored = mirrored)
        }
    return RacePhase.Racing(
        order = order,
        lapProgress = progressMap,
        playerLap = lap,
        totalLaps = totalLaps,
        lastLapMs = lapState.times.lastLapMs,
        bestLapMs = lapState.times.bestLapMs,
        names = names,
        telemetry =
            KartHudTelemetry(
                speedKmh = race.speedKmh(localSeat),
                heldItem = race.heldItem(localSeat),
                secondaryItem = race.secondaryItem(localSeat),
                itemCharges = race.itemCharges(localSeat),
                driftCharge = race.driftCharge(localSeat),
                driftTier = race.driftTier(localSeat),
                isBoosting = race.isBoosting(localSeat),
                isStarActive = race.isStarActive(localSeat),
                coins = race.coins(localSeat),
                balloons = race.balloons(localSeat),
                battleScore = race.battleScore(localSeat),
                battleTimeLeftMs = (race.battleTimeLeftS * 1_000f).toLong().coerceAtLeast(0L),
                isBulletActive = race.isBulletActive(localSeat),
                isMirrored = mirrored,
                placementHidden = race.isPlacementHidden(localSeat),
                gameMode = race.gameMode,
                seriesRaceIndex = seriesRaceIndex,
                seriesRaceCount = seriesRaceCount,
                elapsedRaceMs = elapsedMs.coerceAtLeast(0L),
                trackId = activeTrack.id,
                localPlayerId = localSeat,
                kartPositions = positions,
            ),
        humanPlayers = buildPlaceholderHumanQuads(race, order, seats, names, totalLaps),
        isPaused = isPaused,
    )
}

private fun buildPlaceholderHumanQuads(
    race: PlaceholderRace,
    order: List<String>,
    seats: List<String>,
    names: Map<String, String>,
    totalLaps: Int,
): List<PlayerQuadTelemetry> =
    seats.take(com.vayunmathur.games.kart.domain.GamepadMapper.MAX_TV_SLOTS).mapIndexed { idx, id ->
        val rank = (order.indexOf(id).takeIf { it >= 0 } ?: idx) + 1
        PlayerQuadTelemetry(
            slotIndex = idx,
            playerId = id,
            displayName = names[id].orEmpty().ifBlank { "P${idx + 1}" },
            place = rank,
            lap = race.lapOf(id),
            totalLaps = totalLaps,
            coins = race.coins(id),
            heldItem = race.heldItem(id),
            secondaryItem = race.secondaryItem(id),
            itemCharges = race.itemCharges(id),
            driftTier = race.driftTier(id),
            speedKmh = race.speedKmh(id),
            wrongWay = false,
            finished = race.lapOf(id) >= totalLaps || race.finished,
            placementHidden = race.isPlacementHidden(id),
            balloons = race.balloons(id),
            battleScore = race.battleScore(id),
        )
    }

internal object KartSavedResults {
    private const val KEY_RESULTS_WINNER = "kart_results_winner"
    private const val KEY_RESULTS_ORDER = "kart_results_order"
    private const val KEY_RESULTS_NAME_KEYS = "kart_results_name_keys"
    private const val KEY_RESULTS_NAME_VALUES = "kart_results_name_values"
    private const val KEY_RESULTS_META = "kart_results_meta"
    private const val KEY_RESULTS_POINTS = "kart_results_points"

    fun save(
        handle: androidx.lifecycle.SavedStateHandle,
        results: RacePhase.Results,
    ) {
        handle[KEY_RESULTS_WINNER] = results.winner
        handle[KEY_RESULTS_ORDER] = ArrayList(results.order)
        handle[KEY_RESULTS_NAME_KEYS] = ArrayList(results.names.keys)
        handle[KEY_RESULTS_NAME_VALUES] = ArrayList(results.names.values)
        handle[KEY_RESULTS_META] =
            listOf(
                results.gameMode.id.toString(),
                results.seriesRaceIndex.toString(),
                results.seriesRaceCount.toString(),
                results.canAdvanceSeries.toString(),
                results.awardedTrophy.rank.toString(),
                results.awardedStars.toString(),
                (results.totalRaceMs ?: -1L).toString(),
                (results.bestLapMs ?: -1L).toString(),
                results.isNewRecord.toString(),
            ).joinToString(",")
        handle[KEY_RESULTS_POINTS] =
            listOf(
                encodeIntMap(results.racePoints),
                encodeIntMap(results.cumulativePoints),
                encodeIntMap(results.battleScores),
            ).joinToString("|")
    }

    fun clear(handle: androidx.lifecycle.SavedStateHandle) {
        handle.remove<String>(KEY_RESULTS_WINNER)
        handle.remove<ArrayList<String>>(KEY_RESULTS_ORDER)
        handle.remove<ArrayList<String>>(KEY_RESULTS_NAME_KEYS)
        handle.remove<ArrayList<String>>(KEY_RESULTS_NAME_VALUES)
        handle.remove<String>(KEY_RESULTS_META)
        handle.remove<String>(KEY_RESULTS_POINTS)
    }

    fun restore(handle: androidx.lifecycle.SavedStateHandle): RacePhase.Results? {
        val winner = handle.get<String>(KEY_RESULTS_WINNER)?.takeIf { it.isNotBlank() } ?: return null
        val order = handle.get<ArrayList<String>>(KEY_RESULTS_ORDER)?.takeIf { it.isNotEmpty() } ?: return null
        val keys = handle.get<ArrayList<String>>(KEY_RESULTS_NAME_KEYS).orEmpty()
        val values = handle.get<ArrayList<String>>(KEY_RESULTS_NAME_VALUES).orEmpty()
        val meta = handle.get<String>(KEY_RESULTS_META)?.split(",").orEmpty()
        val pts = handle.get<String>(KEY_RESULTS_POINTS)?.split("|").orEmpty()
        val totalMs = meta.getOrNull(META_IDX_TOTAL_MS)?.toLongOrNull()?.takeIf { it >= 0L }
        val bestMs = meta.getOrNull(META_IDX_BEST_MS)?.toLongOrNull()?.takeIf { it >= 0L }
        return RacePhase.Results(
            winner = winner,
            order = order,
            names = keys.zip(values).toMap(),
            gameMode = GameMode.fromId(meta.getOrNull(0)?.toIntOrNull() ?: 0),
            racePoints = decodeIntMap(pts.getOrNull(0).orEmpty()),
            cumulativePoints = decodeIntMap(pts.getOrNull(1).orEmpty()),
            seriesRaceIndex = meta.getOrNull(1)?.toIntOrNull() ?: 0,
            seriesRaceCount = meta.getOrNull(2)?.toIntOrNull() ?: 1,
            canAdvanceSeries = meta.getOrNull(META_IDX_ADVANCE) == "true",
            awardedTrophy =
                com.vayunmathur.games.kart.data.CupTrophy
                    .fromRank(meta.getOrNull(META_IDX_TROPHY)?.toIntOrNull() ?: 0),
            awardedStars = meta.getOrNull(META_IDX_STARS)?.toIntOrNull() ?: 0,
            totalRaceMs = totalMs,
            bestLapMs = bestMs,
            isNewRecord = meta.getOrNull(META_IDX_NEW_RECORD) == "true",
            battleScores = decodeIntMap(pts.getOrNull(2).orEmpty()),
        )
    }

    private fun encodeIntMap(map: Map<String, Int>): String = map.entries.joinToString(";") { (k, v) -> "$k=$v" }

    private fun decodeIntMap(raw: String): Map<String, Int> =
        buildMap {
            if (raw.isBlank()) return@buildMap
            raw.split(";").forEach { entry ->
                val parts = entry.split("=")
                if (parts.size == 2) {
                    parts[1].toIntOrNull()?.let { put(parts[0], it) }
                }
            }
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
