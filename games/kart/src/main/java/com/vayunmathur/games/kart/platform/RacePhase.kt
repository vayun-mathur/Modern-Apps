package com.vayunmathur.games.kart.platform

import com.vayunmathur.games.kart.data.CupTrophy
import com.vayunmathur.games.kart.data.GameMode
import com.vayunmathur.games.kart.data.KartItem
import com.vayunmathur.sdk.controller.LobbyState

/**
 * Live local-player and minimap telemetry surfaced alongside standings in [RacePhase.Racing].
 * All fields carry safe defaults so existing previews and unit tests stay concise.
 */
data class KartHudTelemetry(
    val speedKmh: Int = 0,
    val heldItem: KartItem = KartItem.NONE,
    val secondaryItem: KartItem = KartItem.NONE,
    val itemCharges: Int = 0,
    val driftCharge: Float = 0f,
    val driftTier: Int = 0,
    val isBoosting: Boolean = false,
    val isStarActive: Boolean = false,
    val wrongWay: Boolean = false,
    val coins: Int = 0,
    val balloons: Int = 3,
    val battleScore: Int = 0,
    val battleTimeLeftMs: Long = 0L,
    val isGliding: Boolean = false,
    val inMagZone: Boolean = false,
    val isDrafting: Boolean = false,
    val isBulletActive: Boolean = false,
    val isPhantomActive: Boolean = false,
    val isShrunk: Boolean = false,
    val isMirrored: Boolean = false,
    val lookBack: Boolean = false,
    val placementHidden: Boolean = false,
    val gameMode: GameMode = GameMode.GRAND_PRIX,
    val seriesRaceIndex: Int = 0,
    val seriesRaceCount: Int = 4,
    val elapsedRaceMs: Long = 0L,
    val trackId: Int = 0,
    val localPlayerId: String? = null,
    /** Seat id to normalized `[0..1, 0..1]` minimap coordinates. */
    val kartPositions: Map<String, Pair<Float, Float>> = emptyMap(),
)

/** Per-quadrant HUD telemetry for one human split-screen player (`P1`–`P4`). */
data class PlayerQuadTelemetry(
    val slotIndex: Int,
    val playerId: String,
    val displayName: String,
    val place: Int,
    val lap: Int,
    val totalLaps: Int,
    val coins: Int = 0,
    val heldItem: KartItem = KartItem.NONE,
    val secondaryItem: KartItem = KartItem.NONE,
    val itemCharges: Int = 0,
    val driftTier: Int = 0,
    val speedKmh: Int = 0,
    val wrongWay: Boolean = false,
    val finished: Boolean = false,
    val placementHidden: Boolean = false,
    val balloons: Int = 3,
    val battleScore: Int = 0,
)

/** Where a race stands. The garage is [Lobby]; [Results] banks progress on entry. */
sealed interface RacePhase {
    /** Seats filling up. [lobby] mirrors `ControllerHost.lobby`. */
    data class Lobby(
        val lobby: LobbyState,
    ) : RacePhase

    /** 3-2-1-GO, in seconds remaining. Holding gas during `2` triggers a Rocket Start. */
    data class Countdown(
        val secondsLeft: Int,
        val rocketChargeReady: Boolean = false,
    ) : RacePhase

    /** Live race or timed battle round. */
    data class Racing(
        val order: List<String>,
        val lapProgress: Map<String, Float>,
        val playerLap: Int,
        val totalLaps: Int,
        val lastLapMs: Long? = null,
        val bestLapMs: Long? = null,
        /** Seat id to join display name, snapshotted at race start. AI seats are absent. */
        val names: Map<String, String> = emptyMap(),
        /** Live speedometer, double items, coins, drift, mode, and minimap telemetry. */
        val telemetry: KartHudTelemetry = KartHudTelemetry(),
        /** Per-player telemetry for P1–P4 split-screen quadrant HUD overlays. */
        val humanPlayers: List<PlayerQuadTelemetry> = emptyList(),
        /** True while the race is paused via hardware Start or phone Pause. */
        val isPaused: Boolean = false,
    ) : RacePhase

    /** Across the line (or battle timer expired). Supports Grand Prix / VS / Time Trials / Battle. */
    data class Results(
        val winner: String,
        val order: List<String>,
        val names: Map<String, String> = emptyMap(),
        val gameMode: GameMode = GameMode.GRAND_PRIX,
        val racePoints: Map<String, Int> = emptyMap(),
        val cumulativePoints: Map<String, Int> = emptyMap(),
        val seriesRaceIndex: Int = 0,
        val seriesRaceCount: Int = 1,
        val canAdvanceSeries: Boolean = false,
        val awardedTrophy: CupTrophy = CupTrophy.NONE,
        val awardedStars: Int = 0,
        val totalRaceMs: Long? = null,
        val bestLapMs: Long? = null,
        val isNewRecord: Boolean = false,
        val battleScores: Map<String, Int> = emptyMap(),
    ) : RacePhase
}
