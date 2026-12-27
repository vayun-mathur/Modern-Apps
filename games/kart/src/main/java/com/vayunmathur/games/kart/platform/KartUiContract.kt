package com.vayunmathur.games.kart.platform

import com.vayunmathur.games.kart.data.KartCup
import com.vayunmathur.games.kart.data.KartProgress
import com.vayunmathur.games.kart.data.KartTrack
import com.vayunmathur.games.kart.data.SpeedClass
import com.vayunmathur.games.kart.domain.TouchDriveState

/**
 * The UI contract between [KartViewModel] and the garage/race screens.
 *
 * Every member has a no-op default, so `Noop` is the whole implementation a preview needs.
 */
interface KartGameActions {
    /** Starts the lobby countdown; the tick loop banks the cup clear when the race finishes. */
    fun startRace() {}

    /** Back to the lobby from the results screen. */
    fun backToLobby() {}

    /** Select a grand-prix cup (`0..2`) in the Lobby. */
    fun selectCup(cupIndex: Int) {}

    /** Select a circuit (`0..3`) within the active cup in the Lobby. */
    fun selectTrack(trackIndex: Int) {}

    /** Select engine speed class (`50cc` / `100cc` / `150cc`) in the Lobby. */
    fun selectSpeedClass(speedClass: SpeedClass) {}

    /**
     * The held on-screen touch controls changed. Reported on every press and
     * release while racing; the race loop reads the latest sample.
     */
    fun onTouchDrive(state: TouchDriveState) {}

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
)
