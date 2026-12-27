package com.vayunmathur.games.kart.domain

import com.vayunmathur.games.kart.data.ARENAS
import com.vayunmathur.games.kart.data.CUPS
import com.vayunmathur.games.kart.data.CupRecord
import com.vayunmathur.games.kart.data.CupTrophy
import com.vayunmathur.games.kart.data.KartCup
import com.vayunmathur.games.kart.data.KartTrack
import com.vayunmathur.games.kart.data.TRACKS

/**
 * Pure garage, course selection, Grand Prix scoring, trophy/star, and Rocket Start rules.
 */
object KartRules {
    /** Official 8-racer Grand Prix points table (`1st..8th`). */
    val GRAND_PRIX_POINTS: List<Int> = listOf(15, 12, 10, 9, 8, 7, 6, 5)

    const val ROCKET_NONE = 0
    const val ROCKET_PERFECT = 1
    const val ROCKET_STALL = 2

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

    /** Lookup a circuit by its global id (`0..15`), wrapping safely. */
    fun trackById(trackId: Int): KartTrack = TRACKS[trackId.mod(TRACKS.size)]

    /** Lookup a Battle Arena by index (`0..1`), wrapping safely. */
    fun arenaAt(arenaIndex: Int): KartTrack = ARENAS[arenaIndex.mod(ARENAS.size)]

    /** Lookup any course (circuits `0..15` or battle arenas `16..17`). */
    fun courseById(courseId: Int): KartTrack =
        if (courseId >= TRACKS.size) {
            ARENAS[(courseId - TRACKS.size).mod(ARENAS.size)]
        } else {
            trackById(courseId)
        }

    /** Whether [cupIndex] names a real cup rather than a pointer past the end. */
    fun isUnlocked(
        cupIndex: Int,
        cupsCleared: Int,
    ): Boolean = cupIndex <= cupsCleared

    /** The next cup after [cupIndex], or null once the last cup is cleared. */
    fun nextCup(cupIndex: Int): Int? = if (cupIndex + 1 < CUPS.size) cupIndex + 1 else null

    /** Whether [winner] is a win for the local seat: 1st place in the final standings. */
    fun isPlayerWin(
        winner: String?,
        localPlayerId: String?,
    ): Boolean = winner != null && localPlayerId != null && winner == localPlayerId

    /** Grand Prix points awarded for 1-based finishing [place]. */
    fun pointsForPlace(place: Int): Int = if (place in 1..GRAND_PRIX_POINTS.size) GRAND_PRIX_POINTS[place - 1] else 0

    /** Compute per-driver points map from an ordered finishing list. */
    fun scoreRaceOrder(order: List<String>): Map<String, Int> =
        order.mapIndexed { idx, id -> id to pointsForPlace(idx + 1) }.toMap()

    /** Merge one race's points into cumulative series totals. */
    fun accumulatePoints(
        previous: Map<String, Int>,
        racePoints: Map<String, Int>,
    ): Map<String, Int> {
        val merged = previous.toMutableMap()
        for ((id, pts) in racePoints) {
            merged[id] = (merged[id] ?: 0) + pts
        }
        return merged
    }

    /** Order drivers by cumulative points descending, tie-breaking by latest race order. */
    fun rankByPoints(
        cumulative: Map<String, Int>,
        latestOrder: List<String>,
    ): List<String> {
        val tieRank = latestOrder.withIndex().associate { (i, id) -> id to i }
        return cumulative.keys.sortedWith(
            compareByDescending<String> { cumulative[it] ?: 0 }.thenBy { tieRank[it] ?: Int.MAX_VALUE },
        )
    }

    /**
     * Evaluate Grand Prix trophy & 1-3 star rating at the end of a 4-race Cup.
     */
    fun evaluateCupAward(
        playerRank: Int,
        playerPoints: Int,
        raceCount: Int = 4,
    ): CupRecord {
        val maxPoints = (raceCount.coerceAtLeast(1) * GRAND_PRIX_POINTS.first()).toFloat()
        val ratio = playerPoints / maxPoints
        return when (playerRank) {
            1 -> {
                val stars =
                    when {
                        playerPoints >= maxPoints.toInt() -> 3
                        ratio >= 0.90f -> 2
                        ratio >= 0.80f -> 1
                        else -> 0
                    }
                CupRecord(trophy = CupTrophy.GOLD, stars = stars)
            }
            2 -> CupRecord(trophy = CupTrophy.SILVER, stars = 0)
            3 -> CupRecord(trophy = CupTrophy.BRONZE, stars = 0)
            else -> CupRecord(trophy = CupTrophy.NONE, stars = 0)
        }
    }

    /** Rocket Start evaluation at countdown end. */
    fun evaluateRocketStart(
        gasDuringThree: Boolean,
        gasDuringTwo: Boolean,
    ): Int =
        when {
            gasDuringThree -> ROCKET_STALL
            gasDuringTwo -> ROCKET_PERFECT
            else -> ROCKET_NONE
        }
}
