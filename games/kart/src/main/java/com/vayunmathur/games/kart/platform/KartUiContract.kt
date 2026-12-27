package com.vayunmathur.games.kart.platform

import com.vayunmathur.games.kart.data.AiDifficulty
import com.vayunmathur.games.kart.data.GameMode
import com.vayunmathur.games.kart.data.ItemRule
import com.vayunmathur.games.kart.data.KartCup
import com.vayunmathur.games.kart.data.KartProgress
import com.vayunmathur.games.kart.data.KartTrack
import com.vayunmathur.games.kart.data.SpeedClass
import com.vayunmathur.games.kart.domain.TouchDriveState

/**
 * The UI contract between [KartViewModel] and the garage/race screens.
 *
 * Every member has a no-op default, so [Noop] is all previews need.
 */
@Suppress("TooManyFunctions")
interface KartGameActions {
    fun startRace() {}

    fun nextSeriesRace() {}

    fun backToLobby() {}

    fun selectCup(cupIndex: Int) {}

    fun selectTrack(trackIndex: Int) {}

    fun selectSpeedClass(speedClass: SpeedClass) {}

    fun selectGameMode(mode: GameMode) {}

    fun selectArena(arenaIndex: Int) {}

    fun selectAiDifficulty(difficulty: AiDifficulty) {}

    fun selectItemRule(rule: ItemRule) {}

    fun selectVsRaceCount(count: Int) {}

    fun selectDriver(driverId: Int) {}

    fun selectChassis(chassisId: Int) {}

    fun selectTires(tireId: Int) {}

    fun selectGlider(gliderId: Int) {}

    fun setAutoAccelerate(enabled: Boolean) {}

    fun setSmartSteering(enabled: Boolean) {}

    fun setAudioMuted(muted: Boolean) {}

    fun onTouchDrive(state: TouchDriveState) {}

    fun togglePause() {}

    /** Shared constants and helpers for KartGameActions. */
    companion object {
        val Noop: KartGameActions = object : KartGameActions {}
    }
}

/** What the garage screen needs to draw itself. */
data class KartUiState(
    val cup: KartCup? = null,
    val progress: KartProgress = KartProgress(),
    val selectedTrack: KartTrack? = null,
    val speedClass: SpeedClass = SpeedClass.CC_100,
    val activeYuuName: String? = null,
)
