package com.vayunmathur.games.kart.domain

import com.vayunmathur.games.kart.data.CUPS
import com.vayunmathur.games.kart.data.KartCup
import com.vayunmathur.games.kart.data.KartTrack
import com.vayunmathur.games.kart.data.TRACKS

/**
 * Pure garage & circuit selection rules on progress counters.
 */
object KartRules {
    /** The cup on screen for [cupIndex], wrapping past the end of the list. */
    fun cupAt(cupIndex: Int): KartCup = CUPS[cupIndex.mod(CUPS.size)]

    /** The track at [trackIndex] inside [cupIndex], wrapping safely. */
    fun trackAt(
        cupIndex: Int,
        trackIndex: Int,
    ): KartTrack {
        val cup = cupAt(cupIndex)
        return cup.tracks[trackIndex.mod(cup.tracks.size)]
    }

    /** Lookup a track by its global id (`0..11`), wrapping safely. */
    fun trackById(trackId: Int): KartTrack = TRACKS[trackId.mod(TRACKS.size)]

    /** Whether [cupIndex] names a real cup rather than a pointer past the end. */
    fun isUnlocked(
        cupIndex: Int,
        cupsCleared: Int,
    ): Boolean = cupIndex <= cupsCleared

    /** The next cup after [cupIndex], or null once the last cup is cleared. */
    fun nextCup(cupIndex: Int): Int? = if (cupIndex + 1 < CUPS.size) cupIndex + 1 else null

    /**
     * Whether [winner] is a win for the local seat: 1st place in the final standings.
     */
    fun isPlayerWin(
        winner: String?,
        localPlayerId: String?,
    ): Boolean = winner != null && localPlayerId != null && winner == localPlayerId
}
