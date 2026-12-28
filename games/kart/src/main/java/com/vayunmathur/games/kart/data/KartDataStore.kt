package com.vayunmathur.games.kart.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private const val TAG = "KartDataStore"

private val Context.dataStore by preferencesDataStore(
    name = "settings",
    corruptionHandler =
        ReplaceFileCorruptionHandler { ex ->
            Log.error(TAG, "Kart settings DataStore corrupted; resetting to defaults", ex)
            emptyPreferences()
        },
)

/**
 * Sole preferences owner for `:games:kart` (`settings`).
 *
 * Persists selected cup, track, speed class, mode, arena, VS rules, vehicle build,
 * driving assists, audio mute, Cup trophies/stars per `(cup, speedClass)`, Time Trials
 * personal bests + ghosts per track, and lifetime counters.
 */
@Suppress("TooManyFunctions")
class KartDataStore(
    private val context: Context,
) {
    private val safeData: Flow<Preferences> =
        context.dataStore.data.catch { error ->
            if (error is CancellationException) throw error
            if (error is IOException) {
                Log.error(TAG, "Could not read Kart settings DataStore; falling back to defaults", error)
                emit(emptyPreferences())
            } else {
                throw error
            }
        }

    val currentCup: Flow<Int> = safeData.map { (it[CUP_KEY] ?: DEFAULT_CUP).coerceAtLeast(0) }
    val selectedTrack: Flow<Int> = safeData.map { (it[TRACK_KEY] ?: DEFAULT_TRACK).coerceIn(0, MAX_TRACK_INDEX) }
    val speedClass: Flow<SpeedClass> = safeData.map { SpeedClass.fromId(it[SPEED_CLASS_KEY] ?: SpeedClass.CC_100.id) }
    val racesWon: Flow<Int> = safeData.map { (it[RACES_WON_KEY] ?: DEFAULT_RACES_WON).coerceAtLeast(0) }
    val bestLapMs: Flow<Long> = safeData.map { (it[BEST_LAP_KEY] ?: DEFAULT_BEST_LAP_MS).coerceAtLeast(0L) }

    /** Full reactive progress snapshot including mode, build, assists, trophies, and Time Trials. */
    val progress: Flow<KartProgress> = safeData.map(::decodeProgress)

    suspend fun saveCup(cup: Int) = safeEdit("current cup") { it[CUP_KEY] = cup.coerceAtLeast(0) }

    suspend fun saveSelectedTrack(trackIndex: Int) =
        safeEdit("selected track") { it[TRACK_KEY] = trackIndex.coerceIn(0, MAX_TRACK_INDEX) }

    suspend fun saveSpeedClass(speedClass: SpeedClass) = safeEdit("speed class") { it[SPEED_CLASS_KEY] = speedClass.id }

    suspend fun saveGameMode(mode: GameMode) = safeEdit("game mode") { it[GAME_MODE_KEY] = mode.id }

    suspend fun saveSelectedArena(arenaIndex: Int) =
        safeEdit("selected arena") { it[ARENA_KEY] = arenaIndex.coerceIn(0, ARENAS.lastIndex) }

    suspend fun saveAiDifficulty(difficulty: AiDifficulty) =
        safeEdit("ai difficulty") { it[AI_DIFFICULTY_KEY] = difficulty.id }

    suspend fun saveItemRule(rule: ItemRule) = safeEdit("item rule") { it[ITEM_RULE_KEY] = rule.id }

    suspend fun saveVsRaceCount(count: Int) =
        safeEdit("vs race count") { it[VS_RACE_COUNT_KEY] = count.coerceIn(1, MAX_VS_RACES) }

    suspend fun saveBuild(build: KartBuild) =
        safeEdit("kart build") { prefs ->
            prefs[DRIVER_KEY] =
                if (build.driverId == YUU_DRIVER_ID) YUU_DRIVER_ID else build.driverId.mod(DRIVERS.size)
            prefs[DRIVER_SCHEMA_KEY] = CURRENT_DRIVER_SCHEMA
            prefs[CHASSIS_KEY] = build.chassisId.mod(CHASSIS.size)
            prefs[TIRE_KEY] = build.tireId.mod(TIRES.size)
            prefs[GLIDER_KEY] = build.gliderId.mod(GLIDERS.size)
        }

    suspend fun saveAutoAccelerate(enabled: Boolean) = safeEdit("auto accelerate") { it[AUTO_ACCEL_KEY] = enabled }

    suspend fun saveSmartSteering(enabled: Boolean) = safeEdit("smart steering") { it[SMART_STEER_KEY] = enabled }

    suspend fun saveAudioMuted(muted: Boolean) = safeEdit("audio muted") { it[AUDIO_MUTED_KEY] = muted }

    /** Persist the highest earned trophy & star rating for `(cupId, speedClass)`. */
    suspend fun recordCupTrophy(
        cupId: Int,
        speedClass: SpeedClass,
        trophy: CupTrophy,
        stars: Int,
    ) = safeEdit("cup trophy") { prefs ->
        val key = "$cupId:${speedClass.id}"
        val existing = decodeCupRecords(prefs[CUP_RECORDS_KEY].orEmpty()).toMutableMap()
        val prev = existing[key] ?: CupRecord()
        val bestTrophy = if (trophy.rank > prev.trophy.rank) trophy else prev.trophy
        val bestStars = maxOf(stars.coerceIn(0, MAX_STARS), prev.stars)
        existing[key] = CupRecord(trophy = bestTrophy, stars = bestStars)
        prefs[CUP_RECORDS_KEY] = encodeCupRecords(existing)
    }

    /** Persist personal-best Time Trial total time, best lap, and ghost keyframes for [trackId]. */
    suspend fun recordTimeTrial(
        trackId: Int,
        totalMs: Long,
        bestLapMs: Long?,
        ghostData: String,
    ) = safeEdit("time trial") { prefs ->
        if (totalMs <= 0L) return@safeEdit
        val totalKey = longPreferencesKey("tt_total_$trackId")
        val lapKey = longPreferencesKey("tt_lap_$trackId")
        val ghostKey = stringPreferencesKey("tt_ghost_$trackId")
        val prevTotal = (prefs[totalKey] ?: 0L).coerceAtLeast(0L)
        if (prevTotal == 0L || totalMs < prevTotal) {
            prefs[totalKey] = totalMs
            if (ghostData.isNotBlank()) prefs[ghostKey] = ghostData
        }
        if (bestLapMs != null && bestLapMs > 0L) {
            val prevLap = (prefs[lapKey] ?: 0L).coerceAtLeast(0L)
            if (prevLap == 0L || bestLapMs < prevLap) prefs[lapKey] = bestLapMs
        }
    }

    /** Bank one finished native race: +1 win when [won], and better [bestLapMs]. */
    suspend fun recordRaceResult(
        won: Boolean,
        bestLapMs: Long?,
    ) = safeEdit("race result") { prefs ->
        if (won) {
            val currentWins = (prefs[RACES_WON_KEY] ?: DEFAULT_RACES_WON).coerceAtLeast(0)
            prefs[RACES_WON_KEY] = currentWins + 1
        }
        if (bestLapMs != null && bestLapMs > 0L) {
            val stored = (prefs[BEST_LAP_KEY] ?: DEFAULT_BEST_LAP_MS).coerceAtLeast(0L)
            if (stored == 0L || bestLapMs < stored) {
                prefs[BEST_LAP_KEY] = bestLapMs
            }
        }
    }

    private suspend fun safeEdit(
        label: String,
        block: (MutablePreferences) -> Unit,
    ) {
        try {
            context.dataStore.edit { block(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.error(TAG, "Could not persist $label", e)
        }
    }

    private fun decodeProgress(prefs: Preferences): KartProgress =
        KartProgress(
            currentCup = (prefs[CUP_KEY] ?: DEFAULT_CUP).coerceAtLeast(0),
            racesWon = (prefs[RACES_WON_KEY] ?: DEFAULT_RACES_WON).coerceAtLeast(0),
            bestLapMs = (prefs[BEST_LAP_KEY] ?: DEFAULT_BEST_LAP_MS).coerceAtLeast(0L),
            selectedTrack = (prefs[TRACK_KEY] ?: DEFAULT_TRACK).coerceIn(0, MAX_TRACK_INDEX),
            speedClass = SpeedClass.fromId(prefs[SPEED_CLASS_KEY] ?: SpeedClass.CC_100.id),
            gameMode = GameMode.fromId(prefs[GAME_MODE_KEY] ?: GameMode.GRAND_PRIX.id),
            selectedArena = (prefs[ARENA_KEY] ?: 0).coerceIn(0, ARENAS.lastIndex),
            aiDifficulty = AiDifficulty.fromId(prefs[AI_DIFFICULTY_KEY] ?: AiDifficulty.NORMAL.id),
            itemRule = ItemRule.fromId(prefs[ITEM_RULE_KEY] ?: ItemRule.NORMAL.id),
            vsRaceCount = (prefs[VS_RACE_COUNT_KEY] ?: DEFAULT_VS_RACES).coerceIn(1, MAX_VS_RACES),
            build = decodeBuild(prefs),
            autoAccelerate = prefs[AUTO_ACCEL_KEY] ?: false,
            smartSteering = prefs[SMART_STEER_KEY] ?: false,
            audioMuted = prefs[AUDIO_MUTED_KEY] ?: false,
            cupRecords = decodeCupRecords(prefs[CUP_RECORDS_KEY].orEmpty()),
            timeTrials = decodeTimeTrials(prefs),
        )

    private fun decodeBuild(prefs: Preferences): KartBuild {
        val rawDriver = prefs[DRIVER_KEY]
        val schema = prefs[DRIVER_SCHEMA_KEY] ?: LEGACY_DRIVER_SCHEMA
        val driverId =
            when {
                rawDriver == null -> DEFAULT_DRIVER
                schema < CURRENT_DRIVER_SCHEMA && rawDriver == LEGACY_YUU_DRIVER_ID -> YUU_DRIVER_ID
                rawDriver == YUU_DRIVER_ID -> YUU_DRIVER_ID
                else -> rawDriver.mod(DRIVERS.size)
            }
        return KartBuild(
            driverId = driverId,
            chassisId = (prefs[CHASSIS_KEY] ?: 0).mod(CHASSIS.size),
            tireId = (prefs[TIRE_KEY] ?: 0).mod(TIRES.size),
            gliderId = (prefs[GLIDER_KEY] ?: 0).mod(GLIDERS.size),
        )
    }

    private fun decodeTimeTrials(prefs: Preferences): Map<Int, TimeTrialRecord> =
        buildMap {
            for (track in TRACKS) {
                val tot = (prefs[longPreferencesKey("tt_total_${track.id}")] ?: 0L).coerceAtLeast(0L)
                val lap = (prefs[longPreferencesKey("tt_lap_${track.id}")] ?: 0L).coerceAtLeast(0L)
                val ghost = prefs[stringPreferencesKey("tt_ghost_${track.id}")].orEmpty()
                if (tot > 0L || lap > 0L || ghost.isNotEmpty()) {
                    put(track.id, TimeTrialRecord(bestTotalMs = tot, bestLapMs = lap, ghostData = ghost))
                }
            }
        }

    private companion object {
        const val DEFAULT_CUP = 0
        const val DEFAULT_TRACK = 0
        const val MAX_TRACK_INDEX = 3
        const val DEFAULT_RACES_WON = 0
        const val DEFAULT_BEST_LAP_MS = 0L
        const val DEFAULT_DRIVER = 0
        const val LEGACY_DRIVER_SCHEMA = 1
        const val CURRENT_DRIVER_SCHEMA = 2
        const val LEGACY_YUU_DRIVER_ID = 8
        const val DEFAULT_VS_RACES = 4
        const val MAX_VS_RACES = 4
        const val MAX_STARS = 3

        val CUP_KEY = intPreferencesKey("current_cup")
        val TRACK_KEY = intPreferencesKey("selected_track")
        val SPEED_CLASS_KEY = intPreferencesKey("speed_class")
        val RACES_WON_KEY = intPreferencesKey("races_won")
        val BEST_LAP_KEY = longPreferencesKey("best_lap_ms")
        val GAME_MODE_KEY = intPreferencesKey("game_mode")
        val ARENA_KEY = intPreferencesKey("selected_arena")
        val AI_DIFFICULTY_KEY = intPreferencesKey("ai_difficulty")
        val ITEM_RULE_KEY = intPreferencesKey("item_rule")
        val VS_RACE_COUNT_KEY = intPreferencesKey("vs_race_count")
        val DRIVER_KEY = intPreferencesKey("build_driver")
        val DRIVER_SCHEMA_KEY = intPreferencesKey("build_driver_schema")
        val CHASSIS_KEY = intPreferencesKey("build_chassis")
        val TIRE_KEY = intPreferencesKey("build_tire")
        val GLIDER_KEY = intPreferencesKey("build_glider")
        val AUTO_ACCEL_KEY = booleanPreferencesKey("auto_accel")
        val SMART_STEER_KEY = booleanPreferencesKey("smart_steer")
        val AUDIO_MUTED_KEY = booleanPreferencesKey("audio_muted")
        val CUP_RECORDS_KEY = stringPreferencesKey("cup_records")

        fun decodeCupRecords(raw: String): Map<String, CupRecord> =
            buildMap {
                if (raw.isBlank()) return@buildMap
                raw.split(";").forEach { entry ->
                    val parts = entry.split("=")
                    if (parts.size != 2) return@forEach
                    val vals = parts[1].split(",")
                    if (vals.size != 2) return@forEach
                    val trophy = CupTrophy.fromRank(vals[0].toIntOrNull() ?: 0)
                    val stars = (vals[1].toIntOrNull() ?: 0).coerceIn(0, MAX_STARS)
                    put(parts[0], CupRecord(trophy = trophy, stars = stars))
                }
            }

        fun encodeCupRecords(records: Map<String, CupRecord>): String =
            records.entries.joinToString(";") { (k, v) -> "$k=${v.trophy.rank},${v.stars}" }
    }
}
