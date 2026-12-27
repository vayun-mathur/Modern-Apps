package com.vayunmathur.games.kart.platform

import android.os.SystemClock
import com.vayunmathur.games.kart.data.GameMode
import com.vayunmathur.games.kart.data.KartProgress
import com.vayunmathur.games.kart.data.KartTrack
import com.vayunmathur.games.kart.domain.GameInputLoop
import com.vayunmathur.games.kart.domain.KartRules
import com.vayunmathur.games.kart.domain.LapTracker
import com.vayunmathur.games.kart.domain.PlaceholderRace
import com.vayunmathur.games.kart.domain.RumbleDecider
import com.vayunmathur.games.kart.util.KartNative
import com.vayunmathur.sdk.controller.ControllerInput
import com.vayunmathur.sdk.controller.RumbleFeedback
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal data class RaceFinishOutcome(
    val winner: String,
    val order: List<String>,
    val bestLapMs: Long?,
    val totalRaceMs: Long,
    val names: Map<String, String>,
    val battleScores: Map<String, Int>,
    val recordedGhost: String,
)

private class LoopCounters(
    val startMs: Long,
    var prevOrder: List<String> = emptyList(),
    var prevLap: Int = 0,
    var prevDriftTier: Int = 0,
    var lapState: LapTracker.State = LapTracker.State(lastIncrementMs = startMs),
    val lastBuzzMs: MutableMap<String, Long> = mutableMapOf(),
)

/**
 * Owns the active race/battle tick loops (both native Rust and software PlaceholderRace),
 * input forwarding, SFX dispatch, and remote-controller rumble cues.
 */
@Suppress("LongParameterList")
internal class KartRaceSession(
    private val scope: CoroutineScope,
    private val exceptionHandler: CoroutineExceptionHandler,
    private val audio: KartAudio,
    private val latestInputs: () -> Map<String, ControllerInput>,
    private val localSeatsProvider: () -> Set<String>,
    private val rumble: (String, RumbleFeedback) -> Unit,
    private val onPhase: (RacePhase) -> Unit,
    private val onFinished: (RaceFinishOutcome) -> Unit,
) {
    private var tickJob: Job? = null
    private var placeholderRace: PlaceholderRace? = null

    fun cancel() {
        tickJob?.cancel()
        tickJob = null
        placeholderRace = null
    }

    fun startNative(
        seat: String,
        seats: List<String>,
        names: Map<String, String>,
        progress: KartProgress,
        activeTrack: KartTrack,
        seriesIndex: Int,
        seriesCount: Int,
        rocketTier: Int,
    ) {
        val ghostData =
            if (progress.gameMode == GameMode.TIME_TRIALS) progress.timeTrialRecord(activeTrack.id).ghostData else ""
        KartNative.loadGhost(ghostData)
        KartNative.configureRaceEx(
            trackId = activeTrack.id,
            speedClass = progress.speedClass,
            mode = progress.gameMode,
            aiDifficulty = progress.aiDifficulty,
            itemRule = progress.itemRule,
            autoAccel = progress.autoAccelerate,
            smartSteer = progress.smartSteering,
            build = progress.build,
        )
        KartNative.startRace(seats)
        if (rocketTier != KartRules.ROCKET_NONE) KartNative.triggerRocketStart(0, rocketTier)
        val itemLatch = mutableMapOf<String, Boolean>()
        val backLatch = mutableMapOf<String, Boolean>()
        val localSeats = localSeatsProvider()
        val counters = LoopCounters(SystemClock.uptimeMillis())
        tickJob?.cancel()
        tickJob =
            scope.launch(exceptionHandler) {
                while (isActive) {
                    delay(TICK_MS)
                    applyNativeInputs(seats, itemLatch, backLatch)
                    val done =
                        stepNativeTick(
                            seat = seat,
                            names = names,
                            progress = progress,
                            activeTrack = activeTrack,
                            seriesIndex = seriesIndex,
                            seriesCount = seriesCount,
                            localSeats = localSeats,
                            counters = counters,
                        )
                    if (done) return@launch
                }
            }
    }

    private fun stepNativeTick(
        seat: String,
        names: Map<String, String>,
        progress: KartProgress,
        activeTrack: KartTrack,
        seriesIndex: Int,
        seriesCount: Int,
        localSeats: Set<String>,
        counters: LoopCounters,
    ): Boolean {
        val standings = parseNativeStandings(KartNative.getStandingsJson())
        if (standings.isEmpty()) return false
        val ordered = standings.sortedBy { it.place }
        val order = ordered.map { it.player }
        val nowMs = SystemClock.uptimeMillis()
        val localRow = ordered.firstOrNull { it.player == seat }
        val lap = localRow?.lap ?: 0
        if (lap > counters.prevLap && lap == RACE_LAPS - 1 && !progress.gameMode.isBattle) audio.playFinalLap()
        counters.lapState = LapTracker.onLapTick(counters.prevLap, lap, nowMs, counters.lapState)
        counters.prevLap = lap
        dispatchNativeAudio(localRow, counters, nowMs)
        val done =
            if (progress.gameMode.isBattle) {
                (localRow?.battleTimeLeftMs ?: 1L) <= 0L
            } else {
                standings.any { it.lap >= RACE_LAPS }
            }
        if (done) {
            val ghost = if (progress.gameMode == GameMode.TIME_TRIALS) KartNative.getGhostData() else ""
            onFinished(
                RaceFinishOutcome(
                    winner = ordered.firstOrNull()?.player ?: seat,
                    order = order,
                    bestLapMs = counters.lapState.times.bestLapMs,
                    totalRaceMs = (nowMs - counters.startMs).coerceAtLeast(1L),
                    names = names,
                    battleScores = ordered.associate { it.player to it.battleScore },
                    recordedGhost = ghost,
                ),
            )
            return true
        }
        buzzPlaceLosers(counters.prevOrder, order, localSeats, counters.lastBuzzMs)
        counters.prevOrder = order
        onPhase(
            RacePhase.Racing(
                order = order,
                lapProgress = ordered.associate { it.player to it.progress },
                playerLap = lap,
                totalLaps = RACE_LAPS,
                lastLapMs = counters.lapState.times.lastLapMs,
                bestLapMs = counters.lapState.times.bestLapMs,
                names = names,
                telemetry =
                    buildNativeTelemetry(
                        ordered = ordered,
                        localSeat = seat,
                        activeTrack = activeTrack,
                        elapsedMs = nowMs - counters.startMs,
                        gameMode = progress.gameMode,
                        seriesRaceIndex = seriesIndex,
                        seriesRaceCount = seriesCount,
                    ),
            ),
        )
        return false
    }

    private fun dispatchNativeAudio(
        localRow: NativeStanding?,
        counters: LoopCounters,
        nowMs: Long,
    ) {
        val driftTier = localRow?.driftTier ?: 0
        if (driftTier > counters.prevDriftTier) audio.playDriftSpark(driftTier)
        counters.prevDriftTier = driftTier
        audio.dispatchSfxFlags(localRow?.sfxEvents ?: 0)
        audio.pulseEngineRpm(localRow?.speedKmh ?: 0, nowMs)
    }

    fun startPlaceholder(
        seat: String,
        seats: List<String>,
        names: Map<String, String>,
        progress: KartProgress,
        activeTrack: KartTrack,
        seriesIndex: Int,
        seriesCount: Int,
        rocketTier: Int,
    ) {
        val newRace =
            PlaceholderRace(
                playerIds = seats,
                aiCount = (MAX_GRID_SIZE - seats.size).coerceAtLeast(0),
                speedClass = progress.speedClass,
                trackId = activeTrack.id,
                gameMode = progress.gameMode,
                aiDifficulty = progress.aiDifficulty,
                itemRule = progress.itemRule,
                autoAccelerate = progress.autoAccelerate,
            )
        newRace.applyRocketStart(seat, rocketTier)
        placeholderRace = newRace
        val localSeats = localSeatsProvider()
        val counters = LoopCounters(SystemClock.uptimeMillis())
        tickJob?.cancel()
        tickJob =
            scope.launch(exceptionHandler) {
                var lastMs = counters.startMs
                while (isActive) {
                    delay(TICK_MS)
                    val nowMs = SystemClock.uptimeMillis()
                    val dt = ((nowMs - lastMs).coerceAtMost(MAX_TICK_DT_MS)) / 1_000f
                    lastMs = nowMs
                    applyPlaceholderInputs(newRace, seats)
                    newRace.tick(dt)
                    val done =
                        stepPlaceholderTick(
                            newRace = newRace,
                            seat = seat,
                            names = names,
                            progress = progress,
                            activeTrack = activeTrack,
                            seriesIndex = seriesIndex,
                            seriesCount = seriesCount,
                            localSeats = localSeats,
                            counters = counters,
                            nowMs = nowMs,
                        )
                    if (done) return@launch
                }
            }
    }

    private fun stepPlaceholderTick(
        newRace: PlaceholderRace,
        seat: String,
        names: Map<String, String>,
        progress: KartProgress,
        activeTrack: KartTrack,
        seriesIndex: Int,
        seriesCount: Int,
        localSeats: Set<String>,
        counters: LoopCounters,
        nowMs: Long,
    ): Boolean {
        val lap = newRace.lapOf(seat)
        if (lap > counters.prevLap && lap == RACE_LAPS - 1 && !progress.gameMode.isBattle) audio.playFinalLap()
        counters.lapState = LapTracker.onLapTick(counters.prevLap, lap, nowMs, counters.lapState)
        counters.prevLap = lap
        val order = newRace.leaderboard()
        if (newRace.finished) {
            onFinished(
                RaceFinishOutcome(
                    winner = newRace.winner() ?: order.firstOrNull() ?: seat,
                    order = order,
                    bestLapMs = counters.lapState.times.bestLapMs,
                    totalRaceMs = (nowMs - counters.startMs).coerceAtLeast(1L),
                    names = names,
                    battleScores = order.associateWith { newRace.battleScore(it) },
                    recordedGhost = "",
                ),
            )
            return true
        }
        buzzPlaceLosers(counters.prevOrder, order, localSeats, counters.lastBuzzMs)
        counters.prevOrder = order
        onPhase(
            buildPlaceholderRacingPhase(
                race = newRace,
                order = order,
                lap = lap,
                totalLaps = RACE_LAPS,
                lapState = counters.lapState,
                names = names,
                localSeat = seat,
                activeTrack = activeTrack,
                elapsedMs = nowMs - counters.startMs,
                seriesRaceIndex = seriesIndex,
                seriesRaceCount = seriesCount,
            ),
        )
        return false
    }

    private fun applyNativeInputs(
        seats: List<String>,
        itemLatch: MutableMap<String, Boolean>,
        backLatch: MutableMap<String, Boolean>,
    ) {
        val latest = latestInputs()
        seats.forEachIndexed { index, id ->
            val sample = latest[id] ?: return@forEachIndexed
            val control = GameInputLoop.normalize(sample)
            KartNative.onDriveInput(index, control.throttle, control.steering, control.brake)
            KartNative.setDrift(index, control.drift)
            val fire = control.itemUse && itemLatch[id] != true
            itemLatch[id] = control.itemUse
            if (fire) KartNative.useItem(index)
            val fireBack = control.itemBack && backLatch[id] != true
            backLatch[id] = control.itemBack
            KartNative.setExtraInput(index, fireBack, control.itemHold, control.lookBack, control.trick)
        }
    }

    private fun applyPlaceholderInputs(
        targetRace: PlaceholderRace,
        seats: List<String>,
    ) {
        val latest = latestInputs()
        seats.forEachIndexed { index, id ->
            val sample = latest[id] ?: return@forEachIndexed
            val control = GameInputLoop.normalize(sample)
            targetRace.setControl(id, control)
            KartNative.onDriveInput(index, control.throttle, control.steering, control.brake)
            KartNative.setDrift(index, control.drift)
            if (control.itemUse) {
                targetRace.useItem(id)
                KartNative.useItem(index)
            }
        }
    }

    private fun buzzPlaceLosers(
        prevOrder: List<String>,
        order: List<String>,
        localSeats: Set<String>,
        lastBuzzMs: MutableMap<String, Long>,
    ) {
        val nowMs = SystemClock.uptimeMillis()
        val buzz =
            RumbleDecider.decide(
                prevOrder = prevOrder,
                newOrder = order,
                localPlayerIds = localSeats,
                lastBuzzMs = lastBuzzMs,
                nowMs = nowMs,
            )
        for (id in buzz) {
            rumble(id, RumbleFeedback(durationMs = RUMBLE_HIT_MS, highFreq = 1f))
            lastBuzzMs[id] = nowMs
        }
    }

    companion object {
        const val RACE_LAPS = 3
        private const val MAX_GRID_SIZE = 8
        private const val TICK_MS = 50L
        private const val MAX_TICK_DT_MS = 250L
        private const val RUMBLE_HIT_MS = 180
    }
}
