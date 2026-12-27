package com.vayunmathur.games.kart.platform

import com.vayunmathur.games.kart.data.KartItem
import com.vayunmathur.sdk.controller.LobbyState

/**
 * Live local-player and minimap telemetry surfaced alongside standings in [RacePhase.Racing].
 * All fields have safe defaults so legacy previews and unit tests stay concise.
 */
data class KartHudTelemetry(
    val speedKmh: Int = 0,
    val heldItem: KartItem = KartItem.NONE,
    val driftCharge: Float = 0f,
    val driftTier: Int = 0,
    val isBoosting: Boolean = false,
    val isStarActive: Boolean = false,
    val wrongWay: Boolean = false,
    val elapsedRaceMs: Long = 0L,
    val trackId: Int = 0,
    val localPlayerId: String? = null,
    /** Seat id to normalized `[0..1, 0..1]` minimap coordinates. */
    val kartPositions: Map<String, Pair<Float, Float>> = emptyMap(),
)

/** Where a race stands. The garage is [Lobby]; [Results] banks progress on entry. */
sealed interface RacePhase {
    /** Seats filling up. [lobby] mirrors `ControllerHost.lobby`. */
    data class Lobby(
        val lobby: LobbyState,
    ) : RacePhase

    /** 3-2-1-GO, in seconds remaining. Controls are ignored. */
    data class Countdown(
        val secondsLeft: Int,
    ) : RacePhase

    /**
     * Live race. [order] is player ids (humans then AI) by progress descending; [lapProgress]
     * maps each id to 0..1 through its current lap; [playerLap] is this device's completed laps.
     */
    data class Racing(
        val order: List<String>,
        val lapProgress: Map<String, Float>,
        val playerLap: Int,
        val totalLaps: Int,
        val lastLapMs: Long? = null,
        val bestLapMs: Long? = null,
        /** Seat id to join display name, snapshotted at race start. AI seats are absent. */
        val names: Map<String, String> = emptyMap(),
        /** Live speedometer, drift, item, timer, wrong-way, and minimap telemetry. */
        val telemetry: KartHudTelemetry = KartHudTelemetry(),
    ) : RacePhase

    /** Across the line. [winner] may be an AI id; [order] is the final standing. */
    data class Results(
        val winner: String,
        val order: List<String>,
        /** Seat id to join display name, snapshotted at race start. AI seats are absent. */
        val names: Map<String, String> = emptyMap(),
    ) : RacePhase
}
